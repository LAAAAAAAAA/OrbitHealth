use std::{path::PathBuf, sync::mpsc, thread};

use tokio_util::sync::CancellationToken;
#[cfg(windows)]
use windows::Win32::System::WinRT::{RO_INIT_MULTITHREADED, RoInitialize, RoUninitialize};

use crate::{ble, lan, protocol::Gesture};

pub enum Request {
    Scan,
    Connect(ble::Device, PathBuf),
    Listen,
    #[cfg(windows)]
    WindowsInput(u64, crate::windows_handoff::Action, PathBuf),
}

pub enum Update {
    ScanResults(Vec<ble::Device>),
    Ready(String),
    Listening {
        addresses: String,
        pin: String,
    },
    Peer(Option<(u64, String)>),
    Detail(String),
    Finished(Result<(), String>),
    #[cfg(windows)]
    WindowsInputAction(Option<(u64, crate::windows_handoff::Action)>),
    #[cfg(windows)]
    WindowsInputPaused,
}

#[derive(Clone)]
pub struct Reporter {
    updates: mpsc::Sender<Update>,
    gestures: mpsc::SyncSender<(u64, Gesture)>,
}

impl Reporter {
    pub fn update(&self, update: Update) {
        let _ = self.updates.send(update);
    }

    pub fn gesture(&self, generation: u64, gesture: Gesture) -> Result<(), String> {
        self.gestures
            .try_send((generation, gesture))
            .map_err(|error| match error {
                mpsc::TrySendError::Full(_) => "手势队列已满，连接已停止，请重新连接。".into(),
                mpsc::TrySendError::Disconnected(_) => "xLeaptic 已关闭。".into(),
            })
    }
}

pub(super) fn combine(
    result: Result<(), String>,
    cleanup: Result<(), String>,
) -> Result<(), String> {
    match (result, cleanup) {
        (Err(e), Err(c)) => Err(format!("{e} {c}")),
        (Err(e), _) | (_, Err(e)) => Err(e),
        _ => Ok(()),
    }
}

pub struct Worker {
    stop: CancellationToken,
    handoff: CancellationToken,
    thread: thread::JoinHandle<()>,
    pub updates: mpsc::Receiver<Update>,
    pub gestures: mpsc::Receiver<(u64, Gesture)>,
}

impl Worker {
    pub fn start(request: Request) -> Result<Self, String> {
        let (update_tx, updates) = mpsc::channel();
        let (gesture_tx, gestures) = mpsc::sync_channel(32);
        let report = Reporter {
            updates: update_tx,
            gestures: gesture_tx,
        };
        let stop = CancellationToken::new();
        let token = stop.clone();
        let handoff = CancellationToken::new();
        let manual = handoff.clone();
        let thread = thread::Builder::new()
            .name("xleaptic-input".into())
            .spawn(move || {
                report.update(Update::Finished(run(request, &report, &token, &manual)));
            })
            .map_err(|error| format!("无法启动手势输入：{error}"))?;
        Ok(Self {
            stop,
            handoff,
            thread,
            updates,
            gestures,
        })
    }

    pub fn stop(&self, handoff: bool) {
        if handoff {
            self.handoff.cancel();
        }
        self.stop.cancel();
    }

    pub fn join(self) {
        self.stop.cancel();
        let _ = self.thread.join();
    }
}

fn run(
    request: Request,
    report: &Reporter,
    stop: &CancellationToken,
    _handoff: &CancellationToken,
) -> Result<(), String> {
    let runtime = tokio::runtime::Builder::new_current_thread()
        .enable_all()
        .build()
        .map_err(|error| format!("无法启动输入线程：{error}"))?;
    if matches!(request, Request::Listen) {
        return runtime.block_on(lan::listen(report, stop));
    }

    #[cfg(windows)]
    unsafe { RoInitialize(RO_INIT_MULTITHREADED) }
        .map_err(|error| format!("Windows 蓝牙初始化失败：{error}"))?;
    let result = runtime.block_on(async {
        match request {
            Request::Scan => {
                if let Some(results) = ble::scan(report, stop).await? {
                    report.update(Update::ScanResults(results));
                }
                Ok(())
            }
            Request::Connect(device, data) => {
                #[cfg(windows)]
                let address = device.address;
                #[cfg(windows)]
                let result = ble::connect(device, &data, report, stop).await;
                #[cfg(target_os = "macos")]
                let result = ble::connect(device, &data, report, stop, _handoff).await;
                #[cfg(windows)]
                if _handoff.is_cancelled() {
                    let verified = match ble::wait_for_disconnect(address).await {
                        Ok(true) => Ok(()),
                        Ok(false) => {
                            if let Ok(instance) = crate::hid_node::find(address)
                                && crate::hid_node::is_running(address, &instance) == Ok(true)
                            {
                                report.update(Update::WindowsInputAction(Some((address, crate::windows_handoff::Action::Pause))));
                            }
                            Err("xLeaptic 已释放蓝牙会话，Windows 仍连接着这枚戒指。请检查系统输入连接或其他正在使用戒指的应用。".into())
                        }
                        Err(e) => Err(e),
                    };
                    return combine(result, verified);
                }
                result
            }
            #[cfg(windows)]
            Request::WindowsInput(address, action, data) => {
                crate::windows_handoff::run(address, action, &data, report, stop).await
            }
            Request::Listen => unreachable!(),
        }
    });
    #[cfg(windows)]
    unsafe {
        RoUninitialize()
    }
    result
}
