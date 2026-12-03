use std::{
    collections::HashSet,
    fs,
    future::Future,
    io,
    path::{Path, PathBuf},
    time::{Duration, Instant},
};

use btleplug::{
    api::{
        Central, CentralEvent, CentralState, CharPropFlags, Characteristic, Manager as _,
        Peripheral as _, RetrievePeripheralsOptions, ScanFilter, ValueNotification, WriteType,
    },
    platform::{Adapter, Manager, Peripheral},
};
use futures_util::{FutureExt, StreamExt, stream::BoxStream};
use tokio::time;
use tokio_util::sync::CancellationToken;
use uuid::Uuid;

use crate::{
    protocol::{self, EVENT_MODE, Touch},
    worker::{Reporter, Update, combine},
};

const SERVICE: Uuid = Uuid::from_u128(0x6e40fff0_b5a3_f393_e0a9_e50e24dcca9e);
const WRITE: Uuid = Uuid::from_u128(0x6e400002_b5a3_f393_e0a9_e50e24dcca9e);
const NOTIFY: Uuid = Uuid::from_u128(0x6e400003_b5a3_f393_e0a9_e50e24dcca9e);
const OP_TIMEOUT: Duration = Duration::from_secs(8);
pub const LAST_RING: &str = "ring-uuid.txt";

#[derive(Clone, Copy)]
pub enum AddressMatch {
    Full(Uuid),
}

impl AddressMatch {
    pub fn parse(input: &str) -> Option<Self> {
        Uuid::parse_str(input.trim()).ok().map(Self::Full)
    }

    pub fn matches(self, address: Uuid) -> bool {
        matches!(self, Self::Full(id) if id == address)
    }
}

pub fn address_label(address: Uuid) -> String {
    address.to_string().to_uppercase()
}

#[derive(Debug, Clone, PartialEq)]
pub struct Device {
    pub address: Uuid,
    pub name: String,
    pub connectable: bool,
    command_service: bool,
}

impl Device {
    pub fn label(&self) -> &str {
        if self.name.is_empty() {
            "未命名设备"
        } else {
            &self.name
        }
    }

    fn ring_name(&self) -> bool {
        let name = self.name.to_ascii_lowercase();
        name.contains("leaptic")
            || name.contains("oudmon")
            || name.contains("戒指")
            || name
                .split(|c: char| !c.is_ascii_alphabetic())
                .any(|word| matches!(word, "ring" | "smartring"))
    }

    pub fn rank(&self, known: Option<AddressMatch>) -> u8 {
        if known.is_some_and(|id| id.matches(self.address)) {
            4
        } else if self.command_service {
            3
        } else if self.ring_name() {
            1
        } else {
            0
        }
    }

    pub fn reasons(&self, known: Option<AddressMatch>) -> String {
        let mut reasons = Vec::new();
        if known.is_some_and(|id| id.matches(self.address)) {
            reasons.push("Mac 设备 UUID 匹配");
        }
        if self.command_service {
            reasons.push("Leaptic 命令服务");
        }
        if self.ring_name() {
            reasons.push("名称疑似戒指");
        }
        reasons.join(" · ")
    }
}

async fn operation<T>(
    label: &str,
    stop: &CancellationToken,
    work: impl Future<Output = btleplug::Result<T>>,
) -> Result<T, String> {
    tokio::select! {
        biased;
        () = stop.cancelled() => Err("已取消蓝牙操作".into()),
        result = time::timeout(OP_TIMEOUT, work) => result
            .map_err(|_| format!("{label}超时"))?
            .map_err(|e| format!("{label}失败：{e}")),
    }
}

async fn adapter(stop: &CancellationToken) -> Result<Adapter, String> {
    let manager = operation("初始化蓝牙", stop, Manager::new()).await?;
    let adapter = operation("打开 Mac 蓝牙适配器", stop, manager.adapters())
        .await?
        .into_iter()
        .next()
        .ok_or("未找到 Mac 蓝牙适配器。")?;
    if operation("读取蓝牙状态", stop, adapter.adapter_state()).await? != CentralState::PoweredOn
    {
        return Err("蓝牙不可用，请打开 Mac 蓝牙，并在「系统设置 → 隐私与安全性 → 蓝牙」允许 xLeaptic 使用蓝牙。".into());
    }
    Ok(adapter)
}

pub async fn scan(
    report: &Reporter,
    stop: &CancellationToken,
) -> Result<Option<Vec<Device>>, String> {
    let result = async {
        let adapter = adapter(stop).await?;
        operation("开始扫描", stop, adapter.start_scan(ScanFilter::default())).await?;
        tokio::select! {
            () = stop.cancelled() => (),
            () = time::sleep(Duration::from_secs(6)) => (),
        }
        operation("停止扫描", &CancellationToken::new(), adapter.stop_scan()).await?;
        if stop.is_cancelled() {
            return Ok(None);
        }
        if operation("读取蓝牙状态", stop, adapter.adapter_state()).await?
            != CentralState::PoweredOn
        {
            return Err("扫描中断，请检查 Mac 蓝牙开关和权限。".into());
        }
        // Already-connected peripherals may no longer advertise. CoreBluetooth
        // identifies service matches and adds these handles to the same adapter.
        let options = RetrievePeripheralsOptions {
            identifiers: None,
            services: Some(vec![SERVICE]),
        };
        let mut connected = HashSet::new();
        match operation(
            "查找 Mac 已连接的戒指",
            stop,
            adapter.retrieve_peripherals(options),
        )
        .await
        {
            Ok(peripherals) => connected.extend(peripherals.into_iter().map(|p| p.id())),
            Err(e) if !stop.is_cancelled() => report.update(Update::Detail(e)),
            Err(_) => return Ok(None),
        }
        let mut devices = Vec::new();
        for p in operation("读取扫描结果", stop, adapter.peripherals()).await? {
            let address = p
                .id()
                .to_string()
                .parse()
                .map_err(|e| format!("无法解析 CoreBluetooth 设备 UUID：{e}"))?;
            if let Some(props) = operation("读取设备广播", stop, p.properties()).await? {
                devices.push(Device {
                    address,
                    name: props
                        .advertisement_name
                        .filter(|s| !s.is_empty())
                        .or(props.local_name)
                        .unwrap_or_default(),
                    command_service: connected.contains(&p.id())
                        || props.services.contains(&SERVICE)
                        || props.service_data.contains_key(&SERVICE),
                    // btleplug does not expose CBAdvertisementDataIsConnectable. Allow a user-selected connection attempt.
                    connectable: true,
                });
            }
        }
        Ok(Some(devices))
    }
    .await;
    if stop.is_cancelled() {
        Ok(None)
    } else {
        result
    }
}

pub async fn connect(
    selected: Device,
    data: &Path,
    report: &Reporter,
    stop: &CancellationToken,
    handoff: &CancellationToken,
) -> Result<(), String> {
    // Each worker owns a separate Tokio runtime and CBCentralManager. Reacquire this
    // Mac's CBPeripheral by identifier on the manager that will own the connection.
    let open = async {
        let adapter = adapter(stop).await?;
        let id = selected.address.into();
        let options = RetrievePeripheralsOptions {
            identifiers: Some(vec![id]),
            services: None,
        };
        let device = operation(
            "查找选中的戒指",
            stop,
            adapter.retrieve_peripherals(options),
        )
        .await?
        .into_iter()
        .next()
        .ok_or("Mac 已找不到这枚戒指，请重新扫描。")?;
        Ok::<_, String>((adapter, device))
    }
    .await;
    let (adapter, device) = match open {
        Err(_) if stop.is_cancelled() => return Ok(()),
        result => result?,
    };
    let events = match operation("订阅蓝牙连接状态", stop, adapter.events()).await {
        Err(_) if stop.is_cancelled() => return Ok(()),
        result => result?,
    };
    let mut link = None;
    let result = async {
        operation("连接戒指", stop, device.connect()).await?;
        operation("读取戒指服务", stop, device.discover_services()).await?;
        let link = link.insert(
            Link::subscribe(
                device.clone(),
                data.join(format!("mode-{}.bin", selected.address)),
                stop,
            )
            .await?,
        );
        let mode = link.enable(stop).await?;
        if !operation("检查戒指连接", stop, device.is_connected()).await? {
            return Err("戒指已断开，请重新连接。".into());
        }
        if let Err(e) = fs::create_dir_all(data)
            .and_then(|()| fs::write(data.join(LAST_RING), address_label(selected.address)))
        {
            report.update(Update::Detail(format!("无法保存戒指 UUID：{e}")));
        }
        report.update(Update::Ready(format!(
            "已连接 {}，触控模式 {mode} 已验证",
            selected.label()
        )));
        link.gestures(events, report, stop).await
    }
    .await;
    let result = if stop.is_cancelled() { Ok(()) } else { result };
    let restored = match link {
        Some(mut link) => link.restore().await,
        None => Ok(()),
    };
    // Cancel even an unfinished connect request; CoreBluetooth keeps it pending
    // until explicitly cancelled, even if our Rust future has timed out.
    let disconnected = operation(
        "断开戒指连接",
        &CancellationToken::new(),
        device.disconnect(),
    )
    .await;
    let released = if disconnected.is_ok() && handoff.is_cancelled() {
        // The disconnect callback is per app. A paired HID driver or another app
        // can keep the same peripheral connected to macOS.
        let remaining = time::timeout(Duration::from_secs(6), async {
            loop {
                let options = RetrievePeripheralsOptions {
                    identifiers: None,
                    services: Some(vec![SERVICE]),
                };
                let connected = adapter
                    .retrieve_peripherals(options)
                    .await
                    .map_err(|e| format!("无法确认 macOS 是否已断开戒指：{e}"))?;
                if !connected.iter().any(|p| p.id() == device.id()) {
                    return Ok(());
                }
                time::sleep(Duration::from_millis(400)).await;
            }
        })
        .await;
        remaining.unwrap_or_else(|_| {
            Err(
                "本应用已释放戒指，macOS 还没有确认断开。请检查其他使用戒指的应用或系统蓝牙连接。"
                    .into(),
            )
        })
    } else {
        disconnected
    };
    combine(combine(result, restored), released)
}

struct Link {
    device: Peripheral,
    tx: Characteristic,
    write_type: WriteType,
    incoming: BoxStream<'static, ValueNotification>,
    mode_path: PathBuf,
    original: Option<u8>,
}

impl Link {
    async fn subscribe(
        device: Peripheral,
        mode_path: PathBuf,
        stop: &CancellationToken,
    ) -> Result<Self, String> {
        let service = device
            .services()
            .into_iter()
            .find(|s| s.uuid == SERVICE)
            .ok_or("所选设备没有 Leaptic 命令服务。")?;
        let tx = service
            .characteristics
            .iter()
            .find(|c| c.uuid == WRITE)
            .cloned()
            .ok_or("所选设备缺少戒指写入通道。")?;
        let rx = service
            .characteristics
            .iter()
            .find(|c| {
                c.uuid == NOTIFY
                    && c.properties
                        .intersects(CharPropFlags::NOTIFY | CharPropFlags::INDICATE)
            })
            .ok_or("所选设备缺少戒指通知通道。")?;
        let write_type = if tx.properties.contains(CharPropFlags::WRITE) {
            WriteType::WithResponse
        } else if tx
            .properties
            .contains(CharPropFlags::WRITE_WITHOUT_RESPONSE)
        {
            WriteType::WithoutResponse
        } else {
            return Err("戒指命令通道不支持写入。".into());
        };
        let incoming = operation("订阅戒指数据", stop, device.notifications()).await?;
        operation("启用戒指通知", stop, device.subscribe(rx)).await?;
        Ok(Self {
            device,
            tx,
            write_type,
            incoming,
            mode_path,
            original: None,
        })
    }

    async fn write(&self, frame: [u8; 16], stop: &CancellationToken) -> Result<(), String> {
        operation(
            "写入戒指命令",
            stop,
            self.device.write(&self.tx, &frame, self.write_type),
        )
        .await
    }

    async fn read_mode(&mut self, stop: &CancellationToken) -> Result<u8, String> {
        while let Some(Some(_)) = self.incoming.next().now_or_never() {}
        self.write(protocol::read_mode(), stop).await?;
        let read = async {
            while let Some(n) = self.incoming.next().await {
                if n.service_uuid == SERVICE && n.uuid == NOTIFY {
                    if let Some(mode) = protocol::mode_reply(&n.value) {
                        return mode
                            .map_err(|code| format!("戒指拒绝触控模式命令（0x{code:02X}）"));
                    }
                }
            }
            Err("戒指通知已停止。".into())
        };
        tokio::select! {
            () = stop.cancelled() => Err("已取消读取触控模式".into()),
            result = time::timeout(Duration::from_secs(4), read) =>
                result.map_err(|_| "戒指没有回复触控模式。".to_string())?,
        }
    }

    async fn set_mode(&mut self, mode: u8, stop: &CancellationToken) -> Result<(), String> {
        self.write(protocol::write_mode(mode), stop).await?;
        let actual = self.read_mode(stop).await?;
        if actual != mode {
            return Err(format!("戒指回读触控模式为 {actual}，预期为 {mode}。"));
        }
        Ok(())
    }

    async fn enable(&mut self, stop: &CancellationToken) -> Result<u8, String> {
        let current = self.read_mode(stop).await?;
        let saved = match fs::read(&self.mode_path) {
            Ok(bytes) if bytes.len() == 1 => Some(bytes[0]),
            Ok(_) => return Err("保存的戒指触控模式记录无效。".into()),
            Err(e) if e.kind() == io::ErrorKind::NotFound => None,
            Err(e) => return Err(format!("读取触控模式记录失败：{e}")),
        };
        if current == EVENT_MODE || current == 0 {
            self.original = saved;
        }
        if current != EVENT_MODE {
            if self.original.is_none() {
                let tmp = self.mode_path.with_extension("tmp");
                fs::create_dir_all(self.mode_path.parent().expect("mode record directory"))
                    .and_then(|()| fs::write(&tmp, [current]))
                    .and_then(|()| fs::rename(tmp, &self.mode_path))
                    .map_err(|e| format!("保存戒指原有触控模式失败：{e}"))?;
                self.original = Some(current);
            }
            if current != 0 {
                self.write(protocol::write_mode(0), stop).await?;
            }
            self.set_mode(EVENT_MODE, stop).await?;
        }
        Ok(EVENT_MODE)
    }

    async fn restore(&mut self) -> Result<(), String> {
        let Some(original) = self.original else {
            return Ok(());
        };
        let cleanup = CancellationToken::new();
        let restore = async {
            let current = self.read_mode(&cleanup).await?;
            if current != original && (current == EVENT_MODE || current == 0) {
                self.set_mode(original, &cleanup).await?;
            }
            fs::remove_file(&self.mode_path).map_err(|e| format!("清理模式记录失败：{e}"))
        };
        time::timeout(Duration::from_secs(10), restore)
            .await
            .unwrap_or_else(|_| Err("恢复触控模式超时".into()))
            .map_err(|e| format!("无法确认已恢复戒指原有触控模式（{e}），请重新连接戒指后再断开。"))
    }

    async fn gestures(
        &mut self,
        mut events: BoxStream<'static, CentralEvent>,
        report: &Reporter,
        stop: &CancellationToken,
    ) -> Result<(), String> {
        let id = self.device.id();
        let mut touch = Touch::default();
        loop {
            let timer = async {
                match touch.deadline() {
                    Some(t) => time::sleep_until(t.into()).await,
                    None => std::future::pending().await,
                }
            };
            tokio::select! {
                biased;
                () = stop.cancelled() => return Ok(()),
                event = events.next() => match event {
                    Some(CentralEvent::DeviceDisconnected(p) | CentralEvent::DeviceServicesModified(p)) if p == id =>
                        return Err("戒指连接或服务已改变，请重新连接。".into()),
                    Some(CentralEvent::StateUpdate(state)) if state != CentralState::PoweredOn =>
                        return Err("Mac 蓝牙已关闭或不可用。".into()),
                    None => return Err("蓝牙状态订阅已停止。".into()),
                    _ => (),
                },
                n = self.incoming.next() => {
                    let n = n.ok_or("戒指通知已停止。")?;
                    if n.service_uuid == SERVICE && n.uuid == NOTIFY {
                        if let Some(button) = protocol::button_event(&n.value) {
                            for gesture in touch.accept(button, Instant::now()).into_iter().flatten() {
                                report.gesture(1, gesture)?;
                            }
                        }
                    }
                }
                () = timer => {
                    if let Some(gesture) = touch.flush() { report.gesture(1, gesture)?; }
                }
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn mac_identity_uses_the_complete_corebluetooth_uuid() {
        let id = Uuid::from_u128(0x8dee27a1_c01b_4129_8975_a59a130c5903);
        assert!(AddressMatch::parse(&address_label(id)).unwrap().matches(id));
        assert!(AddressMatch::parse("59:03").is_none());
        let device = Device {
            address: id,
            name: "LEAPTIC Ring".into(),
            connectable: true,
            command_service: false,
        };
        assert!(device.rank(None) > 0);
        assert!(device.rank(AddressMatch::parse(&address_label(id))) > device.rank(None));
    }
}
