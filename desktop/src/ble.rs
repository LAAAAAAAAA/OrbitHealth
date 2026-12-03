use std::{
    collections::BTreeMap,
    fs, io,
    path::{Path, PathBuf},
    sync::{Arc, Mutex},
    time::{Duration, Instant},
};

use tokio::{
    sync::{mpsc, oneshot},
    time,
};
use tokio_util::sync::CancellationToken;
use windows::{
    Devices::{
        Bluetooth::{
            Advertisement::{
                BluetoothLEAdvertisementReceivedEventArgs, BluetoothLEAdvertisementWatcher,
                BluetoothLEAdvertisementWatcherStatus,
                BluetoothLEAdvertisementWatcherStoppedEventArgs, BluetoothLEScanningMode,
            },
            BluetoothAdapter, BluetoothAddressType, BluetoothCacheMode, BluetoothConnectionStatus,
            BluetoothError, BluetoothLEDevice,
            GenericAttributeProfile::{
                GattCharacteristic, GattCharacteristicProperties as Properties,
                GattClientCharacteristicConfigurationDescriptorValue as Descriptor,
                GattCommunicationStatus, GattDeviceService, GattValueChangedEventArgs,
                GattWriteOption,
            },
        },
        Enumeration::DeviceInformation,
    },
    Foundation::{IPropertyValue, TypedEventHandler},
    Storage::Streams::{DataReader, DataWriter},
    core::{GUID, HSTRING, IInspectable, Interface, Ref, RuntimeType},
};
use windows_collections::IIterable;
use windows_future::IAsyncOperation;

use crate::{
    protocol::{self, EVENT_MODE, Touch},
    worker::{Reporter, Update, combine},
};

const SERVICE: GUID = GUID::from_u128(0x6e40fff0_b5a3_f393_e0a9_e50e24dcca9e);
const WRITE: GUID = GUID::from_u128(0x6e400002_b5a3_f393_e0a9_e50e24dcca9e);
const NOTIFY: GUID = GUID::from_u128(0x6e400003_b5a3_f393_e0a9_e50e24dcca9e);
const DEVICE_ADDRESS_PROPERTY: &str = "System.Devices.Aep.DeviceAddress";
pub const LAST_RING: &str = "ring-address.txt";
const OP_TIMEOUT: Duration = Duration::from_secs(8);
const SCAN_DURATION: Duration = Duration::from_secs(6);
const REPLY_TIMEOUT: Duration = Duration::from_secs(4);

#[derive(Clone, Copy)]
pub enum AddressMatch {
    Full(u64),
    Suffix(u16),
}

impl AddressMatch {
    pub fn parse(input: &str) -> Option<Self> {
        if let Some(address) = parse_address(input) {
            return Some(Self::Full(address));
        }
        let input = input.trim().as_bytes();
        let (a, b, c, d) = match input {
            [a, b, c, d] | [a, b, b':' | b'-', c, d] => (*a, *b, *c, *d),
            _ => return None,
        };
        let digits = [a, b, c, d];
        if !digits.iter().all(u8::is_ascii_hexdigit) {
            return None;
        }
        u16::from_str_radix(std::str::from_utf8(&digits).ok()?, 16)
            .ok()
            .map(Self::Suffix)
    }

    pub fn matches(self, address: u64) -> bool {
        match self {
            Self::Full(full) => full == address,
            Self::Suffix(suffix) => suffix == address as u16,
        }
    }
}

#[derive(Clone, Debug, PartialEq)]
pub struct Device {
    pub address: u64,
    pub name: String,
    command_service: bool,
    pub connectable: bool,
    address_type: Option<BluetoothAddressType>,
    paired_id: Option<HSTRING>,
}

impl Device {
    pub fn label(&self) -> &str {
        if self.name.is_empty() {
            "未命名设备"
        } else {
            &self.name
        }
    }

    pub fn rank(&self, known: Option<AddressMatch>) -> u8 {
        if matches!(known, Some(AddressMatch::Full(address)) if address == self.address) {
            4
        } else if self.command_service {
            3
        } else if known.is_some_and(|address| address.matches(self.address)) {
            2
        } else if looks_like_ring(&self.name) {
            1
        } else {
            0
        }
    }

    pub fn reasons(&self, known: Option<AddressMatch>) -> String {
        let mut reasons = Vec::new();
        if let Some(known) = known.filter(|address| address.matches(self.address)) {
            reasons.push(match known {
                AddressMatch::Full(_) => "地址精确匹配",
                AddressMatch::Suffix(_) => "地址尾号匹配",
            });
        }
        if self.command_service {
            reasons.push("Leaptic 命令服务");
        }
        if looks_like_ring(&self.name) {
            reasons.push("名称疑似戒指");
        }
        if self.paired_id.is_some() {
            reasons.push("Windows 已配对");
        }
        if !self.connectable {
            reasons.push("广播不可连接");
        }
        reasons.join(" · ")
    }

    fn from_advertisement(
        args: &BluetoothLEAdvertisementReceivedEventArgs,
    ) -> windows::core::Result<Option<Self>> {
        if args.IsAnonymous()? || args.BluetoothAddress()? == 0 {
            return Ok(None);
        }
        let advertisement = args.Advertisement()?;
        let address_type = args.BluetoothAddressType()?;
        Ok(Some(Self {
            address: args.BluetoothAddress()?,
            name: advertisement.LocalName()?.to_string_lossy(),
            command_service: advertisement
                .ServiceUuids()?
                .into_iter()
                .any(|value| value == SERVICE),
            connectable: args.IsConnectable()?,
            address_type: (address_type == BluetoothAddressType::Public
                || address_type == BluetoothAddressType::Random)
                .then_some(address_type),
            paired_id: None,
        }))
    }

    fn from_pairing(info: &DeviceInformation) -> windows::core::Result<Option<Self>> {
        let value = info
            .Properties()?
            .Lookup(&HSTRING::from(DEVICE_ADDRESS_PROPERTY))?;
        let address_text = value
            .cast::<IPropertyValue>()?
            .GetString()?
            .to_string_lossy();
        Ok(parse_address(&address_text).map(|address| Self {
            address,
            name: info
                .Name()
                .map(|name| name.to_string_lossy())
                .unwrap_or_default(),
            command_service: false,
            connectable: true,
            address_type: None,
            paired_id: info.Id().ok(),
        }))
    }
}

pub fn parse_address(input: &str) -> Option<u64> {
    let input = input.trim();
    let hex: String;
    let digits = if input.len() == 12 {
        input
    } else if input.len() == 17 {
        let separator = if input.contains(':') { ':' } else { '-' };
        let groups: Vec<_> = input.split(separator).collect();
        if groups.len() != 6 || groups.iter().any(|group| group.len() != 2) {
            return None;
        }
        hex = groups.concat();
        &hex
    } else {
        return None;
    };
    if !digits.bytes().all(|byte| byte.is_ascii_hexdigit()) {
        return None;
    }
    u64::from_str_radix(digits, 16)
        .ok()
        .filter(|address| *address != 0)
}

pub fn address_label(address: u64) -> String {
    let bytes = address.to_be_bytes();
    bytes[2..]
        .iter()
        .map(|byte| format!("{byte:02X}"))
        .collect::<Vec<_>>()
        .join(":")
}

fn looks_like_ring(name: &str) -> bool {
    let name = name.to_ascii_lowercase();
    name.contains("leaptic")
        || name.contains("oudmon")
        || name.contains("戒指")
        || name
            .split(|c: char| !c.is_ascii_alphabetic())
            .any(|word| matches!(word, "ring" | "smartring"))
}

fn merge(results: &mut BTreeMap<u64, Device>, incoming: Device) {
    if let Some(old) = results.get_mut(&incoming.address) {
        if old.name.is_empty() || (!looks_like_ring(&old.name) && !incoming.name.is_empty()) {
            old.name = incoming.name;
        }
        old.command_service |= incoming.command_service;
        old.connectable |= incoming.connectable;
        old.address_type = incoming.address_type.or(old.address_type);
        old.paired_id = incoming.paired_id.or(old.paired_id.take());
    } else {
        results.insert(incoming.address, incoming);
    }
}

pub async fn scan(
    report: &Reporter,
    stop: &CancellationToken,
) -> Result<Option<Vec<Device>>, String> {
    let adapter = match operation(
        "查找蓝牙适配器",
        BluetoothAdapter::GetDefaultAsync(),
        stop,
        OP_TIMEOUT,
    )
    .await
    {
        Ok(adapter) => adapter,
        Err(_) if stop.is_cancelled() => return Ok(None),
        Err(error) => return Err(error),
    };
    if !win("检查蓝牙低功耗支持", adapter.IsCentralRoleSupported())? {
        return Err("此电脑没有可用于 BLE 扫描的蓝牙适配器。".into());
    }
    let watcher = win("创建蓝牙扫描", BluetoothLEAdvertisementWatcher::new())?;
    win(
        "设置主动扫描",
        watcher.SetScanningMode(BluetoothLEScanningMode::Active),
    )?;

    let results = Arc::new(Mutex::new(BTreeMap::new()));
    let scanner_results = results.clone();
    let received = win(
        "订阅蓝牙广播",
        watcher.Received(&TypedEventHandler::new(
            move |_: Ref<BluetoothLEAdvertisementWatcher>,
                  args: Ref<BluetoothLEAdvertisementReceivedEventArgs>| {
                if let Some(device) = Device::from_advertisement(args.ok()?)? {
                    merge(&mut scanner_results.lock().unwrap(), device);
                }
                Ok(())
            },
        )),
    )?;
    let (error_tx, error_rx) = oneshot::channel();
    let error_tx = Mutex::new(Some(error_tx));
    let stopped = win(
        "订阅蓝牙扫描状态",
        watcher.Stopped(&TypedEventHandler::new(
            move |_: Ref<BluetoothLEAdvertisementWatcher>,
                  args: Ref<BluetoothLEAdvertisementWatcherStoppedEventArgs>| {
                if let Some(tx) = error_tx.lock().unwrap().take() {
                    let _ = tx.send(args.ok()?.Error()?);
                }
                Ok(())
            },
        )),
    )?;

    let result = async {
        win("开始蓝牙扫描", watcher.Start())?;
        let selector = win(
            "查找 Windows 已配对设备",
            BluetoothLEDevice::GetDeviceSelectorFromPairingState(true),
        )?;
        let properties: IIterable<HSTRING> = vec![HSTRING::from(DEVICE_ADDRESS_PROPERTY)].into();
        let scan_time = async {
            tokio::select! {
                () = time::sleep(SCAN_DURATION) => Ok(()),
                stopped = error_rx => match stopped {
                    Ok(BluetoothError::Success) => Ok(()),
                    Ok(error) => Err(format!("蓝牙扫描停止（{}），请检查 Windows 蓝牙开关和权限。", error.0)),
                    Err(_) => Err("蓝牙扫描已中断。".into()),
                }
            }
        };
        let enumeration = operation(
            "读取已配对设备",
            DeviceInformation::FindAllAsyncAqsFilterAndAdditionalProperties(&selector, &properties),
            stop,
            SCAN_DURATION,
        );
        let (scan_state, paired) = tokio::join!(scan_time, enumeration);
        scan_state?;
        match paired {
            Ok(devices) => {
                let mut results = results.lock().unwrap();
                for info in devices {
                    if let Ok(Some(device)) = Device::from_pairing(&info) {
                        merge(&mut results, device);
                    }
                }
            }
            Err(error) => report.update(Update::Detail(error)),
        }
        Ok(())
    };
    let result: Result<(), String> = tokio::select! {
        biased;
        () = stop.cancelled() => Ok(()),
        result = result => result,
    };
    let _ = watcher.RemoveReceived(received);
    let _ = watcher.RemoveStopped(stopped);
    if watcher.Status().ok() == Some(BluetoothLEAdvertisementWatcherStatus::Started) {
        let _ = watcher.Stop();
    }
    result?;
    if stop.is_cancelled() {
        return Ok(None);
    }
    let devices = std::mem::take(&mut *results.lock().unwrap())
        .into_values()
        .collect();
    Ok(Some(devices))
}

pub async fn connect(
    selected: Device,
    data: &Path,
    report: &Reporter,
    stop: &CancellationToken,
) -> Result<(), String> {
    let label = format!(
        "{}  ·  {}",
        selected.label(),
        address_label(selected.address)
    );
    let opening = if let Some(id) = &selected.paired_id {
        BluetoothLEDevice::FromIdAsync(id)
    } else if let Some(kind) = selected.address_type {
        BluetoothLEDevice::FromBluetoothAddressWithBluetoothAddressTypeAsync(selected.address, kind)
    } else {
        BluetoothLEDevice::FromBluetoothAddressAsync(selected.address)
    };
    let device = match operation("连接戒指", opening, stop, OP_TIMEOUT).await {
        Ok(device) => device,
        Err(_) if stop.is_cancelled() => return Ok(()),
        Err(error) => return Err(error),
    };
    let mut link = Link::new(
        device,
        data.join(format!("mode-{:012X}.bin", selected.address)),
    );
    let result = async {
        link.inspect_and_subscribe(stop).await?;
        let mode = link.enable_events(stop).await?;
        if link.lost.is_cancelled()
            || win("检查戒指连接", link.device.ConnectionStatus())?
                != BluetoothConnectionStatus::Connected
        {
            return Err("戒指已断开。".into());
        }
        if let Err(error) = fs::create_dir_all(data)
            .and_then(|()| fs::write(data.join(LAST_RING), address_label(selected.address)))
        {
            report.update(Update::Detail(format!("无法保存戒指地址：{error}")));
        }
        report.update(Update::Ready(format!(
            "已连接 {label}，触控模式 {mode} 已验证"
        )));
        link.gesture_loop(report, stop).await
    }
    .await;

    let result = if stop.is_cancelled() { Ok(()) } else { result };
    let restored = link.restore().await;
    let released = link.release().await;
    combine(combine(result, restored), released)
}

pub async fn is_connected(address: u64) -> Result<bool, String> {
    let by_address = win(
        "读取戒指设备标识",
        BluetoothLEDevice::GetDeviceSelectorFromBluetoothAddress(address),
    )?;
    let connected = win(
        "读取 Windows 连接状态",
        BluetoothLEDevice::GetDeviceSelectorFromConnectionStatus(
            BluetoothConnectionStatus::Connected,
        ),
    )?;
    let query = HSTRING::from(format!("({by_address}) AND ({connected})"));
    let devices = operation(
        "查询 Windows 戒指连接",
        DeviceInformation::FindAllAsyncAqsFilter(&query),
        &CancellationToken::new(),
        OP_TIMEOUT,
    )
    .await?;
    Ok(win("读取 Windows 戒指连接", devices.Size())? != 0)
}

pub async fn wait_for_disconnect(address: u64) -> Result<bool, String> {
    let deadline = Instant::now() + OP_TIMEOUT;
    loop {
        if !is_connected(address).await? {
            return Ok(true);
        }
        if Instant::now() >= deadline {
            return Ok(false);
        }
        time::sleep(Duration::from_millis(300)).await;
    }
}

type Frame = ([u8; 16], Instant);

struct Link {
    device: BluetoothLEDevice,
    service: Option<GattDeviceService>,
    tx: Option<(GattCharacteristic, GattWriteOption)>,
    rx: Option<(GattCharacteristic, i64)>,
    connection_token: Option<i64>,
    lost: CancellationToken,
    incoming: Option<mpsc::Receiver<Frame>>,
    mode_path: PathBuf,
    original: Option<u8>,
}

impl Link {
    fn new(device: BluetoothLEDevice, mode_path: PathBuf) -> Self {
        Self {
            device,
            mode_path,
            service: None,
            tx: None,
            rx: None,
            connection_token: None,
            lost: CancellationToken::new(),
            incoming: None,
            original: None,
        }
    }

    async fn inspect_and_subscribe(&mut self, stop: &CancellationToken) -> Result<(), String> {
        let services = operation(
            "查找 Leaptic 命令服务",
            self.device
                .GetGattServicesForUuidWithCacheModeAsync(SERVICE, BluetoothCacheMode::Uncached),
            stop,
            OP_TIMEOUT,
        )
        .await?;
        gatt_status(
            "查找 Leaptic 命令服务",
            win("读取服务状态", services.Status())?,
        )?;
        let mut services = win("读取 Leaptic 命令服务", services.Services())?.into_iter();
        let service = services.next().ok_or("所选设备没有 Leaptic 命令服务。")?;
        self.service = Some(service.clone());
        for extra in services {
            let _ = extra.Close();
        }
        let characteristics = operation(
            "读取戒指命令通道",
            service.GetCharacteristicsWithCacheModeAsync(BluetoothCacheMode::Uncached),
            stop,
            OP_TIMEOUT,
        )
        .await?;
        gatt_status(
            "读取戒指命令通道",
            win("读取命令通道状态", characteristics.Status())?,
        )?;
        let mut tx = None;
        let mut rx = None;
        for characteristic in win("读取命令通道", characteristics.Characteristics())? {
            match win("读取特征 UUID", characteristic.Uuid())? {
                WRITE => tx = Some(characteristic),
                NOTIFY => rx = Some(characteristic),
                _ => {}
            }
        }
        let (Some(tx), Some(rx)) = (tx, rx) else {
            return Err("所选设备缺少 Leaptic 写入或通知通道。".into());
        };
        let properties = win("读取命令写入属性", tx.CharacteristicProperties())?;
        let write_option = if properties.contains(Properties::Write) {
            GattWriteOption::WriteWithResponse
        } else if properties.contains(Properties::WriteWithoutResponse) {
            GattWriteOption::WriteWithoutResponse
        } else {
            return Err("戒指命令通道不支持写入。".into());
        };
        let properties = win("读取命令通知属性", rx.CharacteristicProperties())?;
        let subscription = if properties.contains(Properties::Notify) {
            Descriptor::Notify
        } else if properties.contains(Properties::Indicate) {
            Descriptor::Indicate
        } else {
            return Err("戒指命令通道不支持通知。".into());
        };
        self.tx = Some((tx, write_option));

        let lost = self.lost.clone();
        let connection_token = win(
            "订阅戒指连接状态",
            self.device.ConnectionStatusChanged(&TypedEventHandler::new(
                move |device: Ref<BluetoothLEDevice>, _: Ref<IInspectable>| {
                    if device.ok()?.ConnectionStatus()? == BluetoothConnectionStatus::Disconnected {
                        lost.cancel();
                    }
                    Ok(())
                },
            )),
        )?;
        self.connection_token = Some(connection_token);
        let (incoming_tx, incoming) = mpsc::channel(128);
        let overflow = self.lost.clone();
        let event_token = win(
            "订阅戒指数据",
            rx.ValueChanged(&TypedEventHandler::new(
                move |_: Ref<GattCharacteristic>, args: Ref<GattValueChangedEventArgs>| {
                    let buffer = args.ok()?.CharacteristicValue()?;
                    if buffer.Length()? != 16 {
                        return Ok(());
                    }
                    let mut frame = [0; 16];
                    DataReader::FromBuffer(&buffer)?.ReadBytes(&mut frame)?;
                    if (protocol::mode_reply(&frame).is_some()
                        || protocol::button_event(&frame).is_some())
                        && matches!(
                            incoming_tx.try_send((frame, Instant::now())),
                            Err(mpsc::error::TrySendError::Full(_))
                        )
                    {
                        overflow.cancel();
                    }
                    Ok(())
                },
            )),
        )?;
        self.rx = Some((rx.clone(), event_token));
        self.incoming = Some(incoming);
        let result = operation(
            "启用戒指通知",
            rx.WriteClientCharacteristicConfigurationDescriptorAsync(subscription),
            stop,
            OP_TIMEOUT,
        )
        .await?;
        gatt_status("启用戒指通知", result)
    }

    async fn enable_events(&mut self, stop: &CancellationToken) -> Result<u8, String> {
        let current = self.read_mode(stop).await?;
        let saved = match fs::read(&self.mode_path) {
            Ok(data) if data.len() == 1 => Some(data[0]),
            Ok(_) => return Err("保存的戒指触控模式记录无效。".into()),
            Err(error) if error.kind() == io::ErrorKind::NotFound => None,
            Err(error) => return Err(format!("读取触控模式记录失败：{error}")),
        };
        if current == EVENT_MODE || current == 0 {
            self.original = saved;
        }
        if current == EVENT_MODE {
            return Ok(current);
        }
        if self.original.is_none() {
            let directory = self
                .mode_path
                .parent()
                .expect("mode file has a parent directory");
            let temp = self.mode_path.with_extension("tmp");
            fs::create_dir_all(directory)
                .and_then(|()| fs::write(&temp, [current]))
                .and_then(|()| fs::rename(&temp, &self.mode_path))
                .map_err(|error| format!("保存戒指原有触控模式失败：{error}"))?;
            self.original = Some(current);
        }
        if current != 0 {
            self.write(protocol::write_mode(0), stop).await?;
        }
        self.set_mode(EVENT_MODE, stop).await?;
        Ok(EVENT_MODE)
    }

    async fn restore(&mut self) -> Result<(), String> {
        let Some(original) = self.original else {
            return Ok(());
        };
        let cleanup = CancellationToken::new();
        let result = async {
            let current = self.read_mode(&cleanup).await?;
            if current != original && (current == EVENT_MODE || current == 0) {
                self.set_mode(original, &cleanup).await?;
            }
            fs::remove_file(&self.mode_path).map_err(|error| format!("清理模式记录失败：{error}"))
        };
        let result = time::timeout(Duration::from_secs(10), result)
            .await
            .map_err(|_| "恢复触控模式超时".to_string())
            .and_then(|result| result);
        result.map_err(|error| {
            format!("无法确认已恢复戒指原有触控模式（{error}），请重新连接戒指后再断开。")
        })
    }

    async fn set_mode(&mut self, mode: u8, stop: &CancellationToken) -> Result<(), String> {
        self.write(protocol::write_mode(mode), stop).await?;
        let actual = self.read_mode(stop).await?;
        if actual == mode {
            Ok(())
        } else {
            Err(format!("戒指回读触控模式为 {actual}，预期为 {mode}。"))
        }
    }

    async fn read_mode(&mut self, stop: &CancellationToken) -> Result<u8, String> {
        if self.lost.is_cancelled() {
            return Err("戒指连接已中断".into());
        }
        let incoming = self.incoming.as_mut().expect("notified link");
        while incoming.try_recv().is_ok() {}
        self.write(protocol::read_mode(), stop).await?;
        let incoming = self.incoming.as_mut().expect("notified link");
        let read = async {
            while let Some((frame, _)) = incoming.recv().await {
                if let Some(mode) = protocol::mode_reply(&frame) {
                    return mode.map_err(|code| format!("戒指拒绝触控模式命令（0x{code:02X}）"));
                }
            }
            Err("戒指通知已停止".into())
        };
        tokio::select! {
            biased;
            () = stop.cancelled() => Err("已取消读取触控模式".into()),
            () = self.lost.cancelled() => Err("戒指连接中断".into()),
            result = time::timeout(REPLY_TIMEOUT, read) =>
                result.map_err(|_| "戒指没有回复触控模式。".to_string())?,
        }
    }

    async fn write(&self, frame: [u8; 16], stop: &CancellationToken) -> Result<(), String> {
        let (tx, option) = self.tx.as_ref().expect("verified write channel");
        let writer = win("创建蓝牙命令", DataWriter::new())?;
        win("编码蓝牙命令", writer.WriteBytes(&frame))?;
        let buffer = win("读取蓝牙命令", writer.DetachBuffer())?;
        let result = tokio::select! {
            biased;
            () = self.lost.cancelled() => return Err("戒指连接中断".into()),
            result = operation("写入戒指命令", tx.WriteValueWithOptionAsync(&buffer, *option), stop, OP_TIMEOUT) => result?,
        };
        gatt_status("写入戒指命令", result)
    }

    async fn gesture_loop(
        &mut self,
        report: &Reporter,
        stop: &CancellationToken,
    ) -> Result<(), String> {
        let incoming = self.incoming.as_mut().expect("notified link");
        while incoming.try_recv().is_ok() {}
        let mut touch = Touch::default();
        loop {
            tokio::select! {
                biased;
                () = stop.cancelled() => return Ok(()),
                () = self.lost.cancelled() => return Err("戒指连接中断，请重新扫描并连接。".into()),
                frame = incoming.recv() => {
                    let Some((frame, timestamp)) = frame else {
                        return Err("戒指通知已停止。".into());
                    };
                    if let Some(button) = protocol::button_event(&frame) {
                        for gesture in touch.accept(button, timestamp).into_iter().flatten() {
                            report.gesture(1, gesture)?;
                        }
                    }
                }
                () = wait_for_tap(touch.deadline()) => {
                    if let Some(gesture) = touch.flush() {
                        report.gesture(1, gesture)?;
                    }
                }
            }
        }
    }

    async fn release(mut self) -> Result<(), String> {
        let mut result = Ok(());
        if let Some((rx, token)) = self.rx.take() {
            if !self.lost.is_cancelled()
                && self.device.ConnectionStatus().ok() == Some(BluetoothConnectionStatus::Connected)
            {
                let label = "关闭戒指通知";
                result = operation(
                    label,
                    rx.WriteClientCharacteristicConfigurationDescriptorAsync(Descriptor::None),
                    &CancellationToken::new(),
                    OP_TIMEOUT,
                )
                .await
                .and_then(|status| gatt_status(label, status));
            }
            result = combine(result, win("移除戒指通知", rx.RemoveValueChanged(token)));
        }
        if let Some(token) = self.connection_token {
            result = combine(
                result,
                win(
                    "移除连接状态订阅",
                    self.device.RemoveConnectionStatusChanged(token),
                ),
            );
        }
        self.tx = None;
        if let Some(service) = self.service.take() {
            let session = win("读取戒指 GATT 会话", service.Session());
            result = combine(result, win("关闭戒指服务", service.Close()));
            result = combine(
                result,
                session.and_then(|session| win("释放戒指 GATT 会话", session.Close())),
            );
        }
        combine(result, win("释放戒指连接", self.device.Close()))
    }
}

async fn wait_for_tap(deadline: Option<Instant>) {
    match deadline {
        Some(deadline) => time::sleep_until(deadline.into()).await,
        None => std::future::pending().await,
    }
}

async fn operation<T: RuntimeType + 'static>(
    label: &str,
    opening: windows::core::Result<IAsyncOperation<T>>,
    stop: &CancellationToken,
    deadline: Duration,
) -> Result<T, String> {
    let operation = win(label, opening)?;
    let result = tokio::select! {
        biased;
        () = stop.cancelled() => Err(format!("{label}已取消。")),
        () = time::sleep(deadline) => Err(format!("{label}超时。请检查戒指是否唤醒且手机已释放连接。")),
        result = operation.clone() => return win(label, result),
    };
    let _ = operation.Cancel();
    result
}

fn win<T>(label: &str, result: windows::core::Result<T>) -> Result<T, String> {
    result.map_err(|error| format!("{label}失败：{error}"))
}

fn gatt_status(label: &str, status: GattCommunicationStatus) -> Result<(), String> {
    if status == GattCommunicationStatus::Success {
        Ok(())
    } else {
        Err(format!(
            "{label}失败（GATT 状态 {}）。请检查戒指连接。",
            status.0
        ))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn candidates_keep_reasons_and_address_type_across_responses() {
        let address = parse_address("12:34:56:ab:cd:ef").unwrap();
        assert_eq!(address_label(address), "12:34:56:AB:CD:EF");
        assert_eq!(parse_address("123456abcdef"), Some(address));
        for invalid in ["12:34-56:ab:cd:ef", "00:00:00:00:00:00", "123456abcdef0"] {
            assert_eq!(parse_address(invalid), None);
        }
        let mut results = BTreeMap::new();
        let ad = Device {
            address,
            name: String::new(),
            command_service: true,
            connectable: false,
            address_type: Some(BluetoothAddressType::Random),
            paired_id: None,
        };
        merge(&mut results, ad.clone());
        assert_eq!(results[&address].rank(None), 3);
        merge(
            &mut results,
            Device {
                name: "Leaptic Ring-1234".into(),
                command_service: false,
                connectable: true,
                address_type: None,
                ..ad.clone()
            },
        );
        merge(
            &mut results,
            Device {
                command_service: false,
                address_type: None,
                ..ad.clone()
            },
        );
        let tracked = &results[&address];
        assert!(tracked.connectable);
        assert!(tracked.address_type == Some(BluetoothAddressType::Random));
        assert_eq!(
            tracked.reasons(Some(AddressMatch::Full(address))),
            "地址精确匹配 · Leaptic 命令服务 · 名称疑似戒指"
        );
        assert_eq!(tracked.rank(Some(AddressMatch::Full(address))), 4);

        let named = Device {
            name: "Oudmon".into(),
            command_service: false,
            ..ad.clone()
        };
        let unknown = Device {
            name: "Headphones".into(),
            command_service: false,
            ..ad
        };
        assert_eq!(named.rank(None), 1);
        assert_eq!(unknown.rank(None), 0);
        for suffix in ["CD:EF", "cdef", "CD-EF"] {
            let suffix = AddressMatch::parse(suffix).unwrap();
            assert_eq!(unknown.rank(Some(suffix)), 2);
            assert_eq!(unknown.reasons(Some(suffix)), "地址尾号匹配 · 广播不可连接");
        }
        assert!(AddressMatch::parse("123").is_none());
        assert_eq!(unknown.rank(Some(AddressMatch::Full(address))), 4);
    }
}
