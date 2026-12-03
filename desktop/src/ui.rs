use std::{cell::RefCell, path::PathBuf, time::Duration};

#[cfg(windows)]
use crate::windows_handoff::{self, Action as WindowsAction};
use nsh_base::button;
use nsh_core::{
    desktop::window::WindowAttributes,
    element::{Input, View, desktop::window, input},
    prelude::*,
};

use crate::{
    ble::{self, AddressMatch, Device, address_label},
    keyboard::Bindings,
    lan::PORT,
    protocol::Gesture,
    worker::{Request, Update, Worker},
};

const PAPER: u32 = 0xf1f5f4;
const CARD: u32 = 0xffffff;
const FIELD: u32 = 0xf9fbfa;
const INK: u32 = 0x172e2a;
const MUTED: u32 = 0x4a625d;
const ACCENT: u32 = 0x07614c;
const SELECTED: u32 = 0xddeee6;
const LINE: u32 = 0xd3e1dc;
const ALERT: u32 = 0x962a31;

thread_local! {
    static WORKER: RefCell<Option<Worker>> = const { RefCell::new(None) };
}

#[derive(Clone, Copy, PartialEq, Eq)]
enum Source {
    Bluetooth,
    Phone,
}

#[derive(Clone, Copy, PartialEq, Eq)]
enum Activity {
    Idle,
    Running(InputTask),
    Stopping(InputTask),
}

#[derive(Clone, Copy, PartialEq, Eq)]
enum InputTask {
    #[cfg(windows)]
    WindowsInput,
    Scan,
    Connecting,
    Connected,
    Listen,
}

#[derive(Clone, Copy)]
struct Ui {
    source: Signal<Source>,
    activity: Signal<Activity>,
    ready: Signal<Option<u64>>,
    status: Signal<String>,
    #[cfg(windows)]
    windows_action: Signal<Option<(u64, WindowsAction)>>,
    detail: Signal<String>,
    endpoints: Signal<String>,
    pin: Signal<String>,
    devices: Signal<Vec<Device>>,
    has_scan: Signal<bool>,
    other: Signal<bool>,
    address: Signal<String>,
    fields: [Signal<String>; 6],
    bindings: Signal<Bindings>,
    config_status: Signal<String>,
    config_error: Signal<bool>,
    open: Signal<bool>,
    closing: Signal<bool>,
}

impl Ui {
    fn new() -> Self {
        let (address, loaded) = match data_dir() {
            Ok(directory) => (
                std::fs::read_to_string(directory.join(ble::LAST_RING)).unwrap_or_default(),
                Bindings::load(&directory),
            ),
            Err(error) => (String::new(), Err(error)),
        };
        let (fields, error) = match loaded {
            Ok(fields) => (fields, String::new()),
            Err(error) => (std::array::from_fn(|_| String::new()), error),
        };
        #[cfg(windows)]
        let (windows_action, error) = match data_dir().and_then(|p| windows_handoff::pending(&p)) {
            Ok(pending) => (
                pending.map(|(address, _)| (address, WindowsAction::Restore)),
                error,
            ),
            Err(e) => (None, format!("{error} {e}").trim().to_owned()),
        };
        let bindings = Bindings::parse(&fields).expect("validated bindings");
        Self {
            source: signal(Source::Bluetooth),
            activity: signal(Activity::Idle),
            ready: signal(None),
            #[cfg(windows)]
            windows_action: signal(windows_action),
            status: signal("等待扫描附近戒指".into()),
            detail: signal(String::new()),
            endpoints: signal(String::new()),
            pin: signal(String::new()),
            devices: signal(Vec::new()),
            has_scan: signal(false),
            other: signal(false),
            address: signal(address),
            fields: fields.map(signal),
            bindings: signal(bindings),
            config_error: signal(!error.is_empty()),
            config_status: signal(error),
            open: signal(true),
            closing: signal(false),
        }
    }

    fn is_busy(self) -> bool {
        self.activity.get() != Activity::Idle
    }

    fn choose(self, source: Source) {
        if self.activity.get_untracked() != Activity::Idle || self.source.get_untracked() == source
        {
            return;
        }
        self.source.set(source);
        self.detail.set(String::new());
        self.status.set(
            match source {
                Source::Bluetooth if self.has_scan.get_untracked() => "请从列表选择戒指",
                Source::Bluetooth => "等待扫描附近戒指",
                Source::Phone => "手机接收已关闭",
            }
            .into(),
        );
    }

    fn start(self, request: Request) {
        if self.activity.get_untracked() != Activity::Idle {
            return;
        }
        #[cfg(windows)]
        if matches!(request, Request::Scan | Request::Connect(..))
            && matches!(
                self.windows_action.get_untracked(),
                Some((_, WindowsAction::Pause))
            )
        {
            self.windows_action.set(None);
        }
        let (activity, status) = match &request {
            #[cfg(windows)]
            Request::WindowsInput(_, action, _) => (
                Activity::Running(InputTask::WindowsInput),
                match action {
                    WindowsAction::Pause => "正在申请临时释放 Windows 输入连接…",
                    WindowsAction::Restore => "正在恢复 Windows 输入连接…",
                },
            ),
            Request::Scan => {
                self.has_scan.set(false);
                self.devices.set(Vec::new());
                self.other.set(false);
                (Activity::Running(InputTask::Scan), "正在扫描附近 BLE 设备…")
            }
            Request::Connect(_, _) => (
                Activity::Running(InputTask::Connecting),
                "正在验证戒指服务与触控模式…",
            ),
            Request::Listen => (Activity::Running(InputTask::Listen), "正在开启局域网监听…"),
        };
        self.detail.set(String::new());
        match Worker::start(request) {
            Ok(worker) => {
                WORKER.with(|current| *current.borrow_mut() = Some(worker));
                self.activity.set(activity);
                self.status.set(status.into());
            }
            Err(error) => self.detail.set(error),
        }
    }

    fn connect(self, device: Device) {
        #[cfg(windows)]
        if matches!(
            self.windows_action.get_untracked(),
            Some((_, WindowsAction::Restore))
        ) {
            self.detail
                .set("请先恢复上次暂停的 Windows 输入连接，再连接戒指。".into());
            return;
        }
        match data_dir() {
            Ok(path) => self.start(Request::Connect(device, path)),
            Err(error) => self.detail.set(error),
        }
    }

    fn stop(self, handoff: bool) {
        let Activity::Running(task) = self.activity.get_untracked() else {
            return;
        };
        self.ready.set(None);
        self.activity.set(Activity::Stopping(task));
        self.status.set(
            match task {
                #[cfg(windows)]
                InputTask::WindowsInput => "正在恢复 Windows 输入连接…",
                InputTask::Scan => "正在停止扫描…",
                InputTask::Connecting => "正在取消连接…",
                InputTask::Connected => "正在断开戒指…",
                InputTask::Listen => "正在停止手机接收…",
            }
            .into(),
        );
        self.detail.set(String::new());
        self.pin.set(String::new());
        self.endpoints.set(String::new());
        WORKER.with(|current| {
            if let Some(worker) = current.borrow().as_ref() {
                worker.stop(handoff && task == InputTask::Connected);
            }
        });
    }

    fn close(self) {
        if self.activity.get_untracked() == Activity::Idle {
            self.open.set(false);
        } else {
            self.closing.set(true);
            self.stop(false);
        }
    }

    fn save(self) {
        let fields = self.fields.map(|field| field.get_untracked());
        match data_dir().and_then(|directory| Bindings::save(&directory, &fields)) {
            Ok(bindings) => {
                self.bindings.set(bindings);
                self.config_status.set("快捷键已保存".into());
                self.config_error.set(false);
            }
            Err(error) => {
                self.config_status.set(error);
                self.config_error.set(true);
            }
        }
    }

    fn poll(self) {
        let Some((gestures, updates)) = WORKER.with(|current| {
            current.borrow().as_ref().map(|worker| {
                (
                    worker.gestures.try_iter().take(32).collect::<Vec<_>>(),
                    worker.updates.try_iter().take(128).collect::<Vec<_>>(),
                )
            })
        }) else {
            return;
        };
        for update in updates {
            if let Update::Finished(result) = update {
                self.finish(result);
                break;
            }
            #[cfg(windows)]
            if let Update::WindowsInputAction(next) = &update {
                self.windows_action.set(*next);
                continue;
            }
            if matches!(self.activity.get_untracked(), Activity::Stopping(_)) {
                continue;
            }
            match update {
                #[cfg(windows)]
                Update::WindowsInputPaused => self.status.set(
                    "这枚戒指的 Windows 输入已暂停，请在手机或 Mac 上连接。45 秒后自动恢复。"
                        .into(),
                ),
                #[cfg(windows)]
                Update::WindowsInputAction(_) => unreachable!(),
                Update::ScanResults(devices) => {
                    self.devices.set(devices);
                    self.has_scan.set(true);
                    self.status.set("扫描完成".into());
                }
                Update::Ready(message) => {
                    self.activity.set(Activity::Running(InputTask::Connected));
                    self.ready.set(Some(1));
                    self.status.set(message);
                }
                Update::Listening { addresses, pin } => {
                    self.status.set("等待手机配对".into());
                    self.endpoints.set(addresses);
                    self.pin.set(pin);
                }
                Update::Peer(peer) => {
                    self.ready
                        .set(peer.as_ref().map(|(generation, _)| *generation));
                    self.status.set(match peer {
                        Some((_, ip)) => format!("手机已连接  {ip}"),
                        None => "手机已断开，等待配对".into(),
                    });
                    self.detail.set(String::new());
                }
                Update::Detail(message) => self.detail.set(message),
                Update::Finished(_) => unreachable!(),
            }
        }
        for (generation, gesture) in gestures {
            if self.ready.get_untracked() == Some(generation) {
                let result = self.bindings.get_untracked().dispatch(gesture);
                self.detail.set(match result {
                    Ok(true) => format!("已发送「{}」的快捷键", gesture.label()),
                    Ok(false) => format!("「{}」未绑定动作", gesture.label()),
                    Err(message) => message,
                });
            }
        }
    }

    fn finish(self, result: Result<(), String>) {
        shutdown();
        let before = self.activity.get_untracked();
        self.activity.set(Activity::Idle);
        self.ready.set(None);
        self.endpoints.set(String::new());
        self.pin.set(String::new());
        match result {
            Err(message) => {
                self.closing.set(false);
                self.status.set("手势输入已停止".into());
                self.detail.set(message);
            }
            Ok(()) => {
                #[cfg(windows)]
                if matches!(before, Activity::Running(InputTask::WindowsInput)) {
                    self.status.set("Windows 输入连接已恢复".into());
                }
                if let Activity::Stopping(task) = before {
                    let status = match task {
                        #[cfg(windows)]
                        InputTask::WindowsInput => "Windows 输入连接已恢复",
                        InputTask::Scan => "已停止扫描",
                        InputTask::Connecting => "已取消连接",
                        InputTask::Connected => "已断开戒指，可在另一台设备上连接",
                        InputTask::Listen => "手机接收已关闭",
                    };
                    self.status.set(status.into());
                }
                if self.closing.get_untracked() {
                    self.open.set(false);
                }
            }
        }
    }
}

fn shutdown() {
    let worker = WORKER.with(|current| current.borrow_mut().take());
    if let Some(worker) = worker {
        worker.join();
    }
}

#[cfg(windows)]
fn data_dir() -> Result<PathBuf, String> {
    std::env::var_os("LOCALAPPDATA")
        .map(|directory| PathBuf::from(directory).join("xLeaptic").join("Windows"))
        .ok_or_else(|| "Windows 没有设置 LOCALAPPDATA，无法读写本机快捷键和戒指配置。".into())
}

#[cfg(target_os = "macos")]
fn data_dir() -> Result<PathBuf, String> {
    std::env::var_os("HOME")
        .map(|home| PathBuf::from(home).join("Library/Application Support/xLeaptic"))
        .ok_or_else(|| "无法找到当前用户的主目录。".into())
}

#[cfg(windows)]
const DEVICE_FIELD: (&str, &str, &str) = (
    "戒指地址",
    "完整地址或尾号，例如 AB:CD",
    "可在 Android 的「我的戒指」查看地址，并断开手机与戒指的连接。戒指触控休眠时双击唤醒，然后重新扫描。",
);
#[cfg(target_os = "macos")]
const DEVICE_FIELD: (&str, &str, &str) = (
    "本机设备标识",
    "可选，输入此 Mac 显示的完整 UUID",
    "候选列表优先显示上次连接的戒指以及服务或名称匹配的设备。Mac 使用本机 UUID，与手机的蓝牙地址不同。手机已连接时，可在「我的戒指」中断开连接，再用 Mac 扫描。",
);

#[component]
pub fn App() -> impl IntoElement {
    let ui = Ui::new();
    set_interval(Duration::from_millis(75), move || ui.poll());
    let mut attributes = WindowAttributes::default();
    attributes.close_on_press = Some(false);
    attributes.min_size = Some(Some(size(px(760.0), px(540.0))));
    window()
        .id("main")
        .title("xLeaptic")
        .attributes(attributes)
        .open(move || ui.open.get())
        .on_close_press(move |_| ui.close())
        .content(move || {
            scroll().flex_1().bg(rgb(PAPER)).child(
                view()
                    .p_6()
                    .gap_5()
                    .child(
                        view()
                            .gap_1()
                            .child(
                                text("xLeaptic")
                                    .text_3xl()
                                    .font_weight(FontWeight::BOLD)
                                    .text_color(rgb(INK)),
                            )
                            .child(text("戒指手势遥控").text_sm().text_color(rgb(MUTED))),
                    )
                    .child(
                        view()
                            .flex_row()
                            .gap_4()
                            .items_start()
                            .child(connection_card(ui))
                            .child(shortcuts(ui)),
                    ),
            )
        })
}

fn connection_card(ui: Ui) -> impl IntoElement {
    card()
        .flex_1()
        .gap_4()
        .child(
            text("输入来源")
                .text_lg()
                .font_weight(FontWeight::SEMIBOLD)
                .text_color(rgb(INK)),
        )
        .child(
            view()
                .flex_row()
                .gap_2()
                .child(source_button(ui, Source::Bluetooth, "戒指直连"))
                .child(source_button(ui, Source::Phone, "手机转发")),
        )
        .child(
            view()
                .bg(rgb(FIELD))
                .border_1()
                .border_color(rgb(LINE))
                .rounded(px(9.0))
                .p_3()
                .gap_1()
                .child(
                    text(move || ui.status.get())
                        .text_sm()
                        .font_weight(FontWeight::SEMIBOLD)
                        .text_color(rgb(ACCENT)),
                )
                .child(when(
                    move || !ui.detail.with(|message| message.is_empty()),
                    move || {
                        text(move || ui.detail.get())
                            .text_sm()
                            .text_color(rgb(MUTED))
                    },
                )),
        )
        .child(
            when(
                move || ui.source.get() == Source::Bluetooth,
                move || bluetooth(ui),
            )
            .otherwise(move || phone(ui)),
        )
}

fn source_button(ui: Ui, source: Source, label: &'static str) -> impl IntoElement {
    button()
        .disabled(move || ui.is_busy())
        .disabled_style(|style| style.opacity(0.6))
        .selected(move || ui.source.get() == source)
        .selected_style(|style| style.bg(rgb(SELECTED)).border_color(rgb(ACCENT)))
        .on_press(move || ui.choose(source))
        .rounded(px(8.0))
        .border_1()
        .border_color(rgb(LINE))
        .px_3()
        .py_2()
        .child(
            text(label)
                .text_sm()
                .font_weight(FontWeight::SEMIBOLD)
                .text_color(rgb(INK)),
        )
}

fn bluetooth(ui: Ui) -> impl IntoElement {
    let actions = view().gap_3();
    #[cfg(windows)]
    let actions = actions.child(when(
        move || ui.windows_action.get().is_some() && ui.activity.get() == Activity::Idle,
        move || {
            let (address, action) = ui.windows_action.get_untracked().expect("visible Windows input action");
            let (label, help) = match action {
                WindowsAction::Pause => ("释放 Windows 输入连接", "仅临时停用这枚戒指的 Windows 键鼠服务。允许管理员授权后，请在 45 秒内用另一台设备连接；也可提前恢复。"),
                WindowsAction::Restore => ("恢复 Windows 输入连接", "上次暂时停用的戒指键鼠服务需要恢复。请允许管理员授权。"),
            };
            view().gap_2()
                .child(text(help).text_sm().text_color(rgb(MUTED)))
                .child(control(label, true, move || ui.is_busy(), move || match data_dir() {
                    Ok(data) => ui.start(Request::WindowsInput(address, action, data)),
                    Err(e) => ui.detail.set(e),
                }))
        },
    ));
    actions
        .child(control(
            move || match ui.activity.get() {
                Activity::Idle => "扫描戒指",
                Activity::Running(task) | Activity::Stopping(task) => match task {
                    #[cfg(windows)]
                    InputTask::WindowsInput => "立即恢复 Windows 输入连接",
                    InputTask::Scan => "停止扫描",
                    InputTask::Connecting => "取消连接",
                    InputTask::Connected => "断开连接",
                    InputTask::Listen => "停止接收",
                },
            },
            true,
            move || matches!(ui.activity.get(), Activity::Stopping(_)),
            move || match ui.activity.get_untracked() {
                Activity::Idle => ui.start(Request::Scan),
                _ => ui.stop(true),
            },
        ))
        .child(
            text(DEVICE_FIELD.0)
                .text_sm()
                .font_weight(FontWeight::SEMIBOLD)
                .text_color(rgb(INK)),
        )
        .child(field(ui.address, DEVICE_FIELD.0, DEVICE_FIELD.1))
        .child(text(DEVICE_FIELD.2).text_sm().text_color(rgb(MUTED)))
        .child(when(move || ui.has_scan.get(), move || scan_results(ui)))
}

fn scan_results(ui: Ui) -> impl IntoElement {
    let counts = move || {
        let known = AddressMatch::parse(&ui.address.get());
        ui.devices.with(|devices| {
            let candidates = devices
                .iter()
                .filter(|device| device.rank(known) > 0)
                .count();
            (candidates, devices.len() - candidates)
        })
    };
    let summary = move || {
        let (candidates, others) = counts();
        format!("候选戒指 {candidates}  ·  其他设备 {others}")
    };
    view().gap_2()
        .child(text(summary).text_sm().font_weight(FontWeight::SEMIBOLD).text_color(rgb(INK)))
        .child(text(move || {
            let input = ui.address.get();
            match AddressMatch::parse(&input) {
                Some(address) => {
                    let matched = ui.devices.with(|devices| {
                        devices.iter().filter(|device| address.matches(device.address)).count()
                    });
                    match (address, matched) {
                        (_, 0) => "当前扫描没有匹配设备。唤醒戒指、释放手机连接后再扫描，或使用手机转发。".to_owned(),
                        (AddressMatch::Full(_), _) => "已找到匹配的设备。".to_owned(),
                        #[cfg(windows)]
                        (AddressMatch::Suffix(_), 1) => "尾号匹配 1 台设备，请核对完整地址。".to_owned(),
                        #[cfg(windows)]
                        (AddressMatch::Suffix(_), _) => format!("尾号匹配 {matched} 台设备，请核对完整地址再连接。"),
                    }
                }
                None if !input.trim().is_empty() => DEVICE_FIELD.1.to_owned(),
                None if counts().0 == 0 => "未找到候选戒指。可核对设备标识或切到手机转发。".to_owned(),
                None => String::new(),
            }
        }).text_sm().text_color(rgb(MUTED)))
        .child(when(move || counts().1 > 0, move || {
            button()
                .expanded(move || Some(ui.other.get()))
                .on_press(move || ui.other.set(!ui.other.get_untracked()))
                .self_start()
                .py_1()
                .child(text(move || if ui.other.get() { "收起其他设备" } else { "展开其他设备" })
                    .text_sm().text_color(rgb(ACCENT)))
        }))
        .child(dynamic(move || {
            let known = AddressMatch::parse(&ui.address.get());
            let show_other = ui.other.get();
            let mut rows = ui.devices.get();
            rows.sort_by_key(|device| (std::cmp::Reverse(device.rank(known)), device.name.clone(), device.address));
            rows.into_iter()
                .filter(|device| show_other || device.rank(known) > 0)
                .map(|device| device_row(ui, device, known))
                .collect::<Vec<_>>()
        }))
}

fn device_row(ui: Ui, device: Device, known: Option<AddressMatch>) -> impl IntoElement {
    let selectable = device.rank(known) > 0 && device.connectable;
    let name = format!("{}  ·  {}", device.label(), address_label(device.address));
    let mut reasons = device.reasons(known);
    if reasons.is_empty() {
        reasons = "请先核对设备标识".into();
    }
    view()
        .flex_row()
        .items_center()
        .justify_between()
        .gap_2()
        .p_3()
        .bg(rgb(FIELD))
        .rounded(px(8.0))
        .child(
            view()
                .flex_1()
                .gap_1()
                .child(
                    text(name)
                        .text_sm()
                        .font_weight(FontWeight::MEDIUM)
                        .text_color(rgb(INK)),
                )
                .child(text(reasons).text_sm().text_color(rgb(MUTED))),
        )
        .child(selectable.then(|| {
            control(
                "连接",
                false,
                move || ui.is_busy(),
                move || ui.connect(device.clone()),
            )
        }))
}

fn phone(ui: Ui) -> impl IntoElement {
    view().gap_3()
        .child(
            view().flex_row().gap_2()
                .child(control("开始接收", true, move || ui.is_busy(), move || ui.start(Request::Listen)))
                .child(control("停止接收", false, move || ui.activity.get() != Activity::Running(InputTask::Listen), move || ui.stop(false))),
        )
        .child(text("手机和电脑连接同一可信局域网。在 Android 的「我的戒指 → 转发手势到电脑」输入地址和配对码。").text_sm().text_color(rgb(MUTED)))
        .child(text(format!("如果无法连接，请选择与手机在同一网络的地址，并允许本应用在本地网络接收 TCP {PORT} 连接。"))
            .text_sm().text_color(rgb(MUTED)))
        .child(when(move || !ui.pin.with(|pin| pin.is_empty()), move || {
            view().gap_2().p_4().bg(rgb(SELECTED)).rounded(px(9.0))
                .child(text("电脑地址").text_sm().font_weight(FontWeight::SEMIBOLD).text_color(rgb(INK)))
                .child(text(move || ui.endpoints.get()).text_sm().text_color(rgb(INK)).selectable(true))
                .child(text(move || format!("配对码  {}", ui.pin.get())).text_xl().font_weight(FontWeight::BOLD).text_color(rgb(ACCENT)).selectable(true))
        }))
}

fn shortcuts(ui: Ui) -> impl IntoElement {
    card()
        .w(px(334.0))
        .flex_none()
        .gap_3()
        .child(
            text("手势快捷键")
                .text_lg()
                .font_weight(FontWeight::SEMIBOLD)
                .text_color(rgb(INK)),
        )
        .child(
            text(
                if cfg!(target_os = "macos") {
                    "可输入 Cmd+Shift+A 或 F5，留空停用。请在系统设置中允许 xLeaptic 使用辅助功能，并切到 Keynote 或 PowerPoint 放映窗口。"
                } else {
                    "输入按键名，例如 Ctrl+Shift+A 或 F5。留空可停用。保存后切到 PowerPoint 放映窗口。"
                },
            )
            .text_sm()
            .text_color(rgb(MUTED)),
        )
        .children(
            Gesture::ALL
                .into_iter()
                .zip(ui.fields)
                .map(|(gesture, value)| {
                    view()
                        .flex_row()
                        .items_center()
                        .gap_2()
                        .child(
                            text(gesture.label())
                                .w(px(52.0))
                                .text_sm()
                                .font_weight(FontWeight::MEDIUM)
                                .text_color(rgb(INK)),
                        )
                        .child(field(value, gesture.label(), "无动作").flex_1())
                }),
        )
        .child(control("保存快捷键", true, || false, move || ui.save()).into_element())
        .child(
            text(move || ui.config_status.get())
                .text_sm()
                .text_color(move || rgb(if ui.config_error.get() { ALERT } else { ACCENT })),
        )
}

fn card() -> View {
    view()
        .p_5()
        .bg(rgb(CARD))
        .border_1()
        .border_color(rgb(LINE))
        .rounded(px(13.0))
}

fn field(value: Signal<String>, label: &'static str, placeholder: &'static str) -> Input {
    input()
        .value(move || value.get())
        .on_change(move |input: &str| value.set(input.to_owned()))
        .label(label)
        .placeholder(placeholder)
        .text_sm()
        .text_color(rgb(INK))
        .px_3()
        .py_2()
        .bg(rgb(FIELD))
        .border_1()
        .border_color(rgb(LINE))
        .rounded(px(8.0))
}

fn control(
    label: impl IntoReactive<SharedString>,
    primary: bool,
    disabled: impl Fn() -> bool + 'static,
    action: impl Fn() + 'static,
) -> impl IntoElement {
    button()
        .disabled(disabled)
        .disabled_style(|style| style.opacity(0.45))
        .on_press(action)
        .self_start()
        .border_1()
        .border_color(rgb(if primary { ACCENT } else { LINE }))
        .bg(rgb(if primary { ACCENT } else { CARD }))
        .rounded(px(8.0))
        .px_3()
        .py_2()
        .child(
            text(label)
                .text_sm()
                .font_weight(FontWeight::SEMIBOLD)
                .text_color(rgb(if primary { CARD } else { INK })),
        )
}
