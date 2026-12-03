use std::{path::PathBuf, sync::mpsc, thread};

use tokio_util::sync::CancellationToken;
#[cfg(windows)]
use windows::Win32::System::WinRT::{RO_INIT_MULTITHREADED, RoInitialize, RoUninitialize};

use crate::{ble, lan, protocol::Gesture};

pub enum Request {
    Scan,
    Connect(ble::Device, PathBuf),
    Listen,
}

pub enum Update {
    ScanResults(Vec<ble::Device>),
    Ready(String),
    Listening { addresses: String, pin: String },
    Peer(Option<(u64, String)>),
    Detail(String),
    Finished(Result<(), String>),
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

pub struct Worker {
    stop: CancellationToken,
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
        let thread = thread::Builder::new()
            .name("xleaptic-input".into())
            .spawn(move || {
                report.update(Update::Finished(run(request, &report, &token)));
            })
            .map_err(|error| format!("无法启动手势输入：{error}"))?;
        Ok(Self {
            stop,
            thread,
            updates,
            gestures,
        })
    }

    pub fn stop(&self) {
        self.stop.cancel();
    }

    pub fn join(self) {
        self.stop.cancel();
        let _ = self.thread.join();
    }
}

fn run(request: Request, report: &Reporter, stop: &CancellationToken) -> Result<(), String> {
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
            Request::Connect(device, data) => ble::connect(device, &data, report, stop).await,
            Request::Listen => unreachable!(),
        }
    });
    #[cfg(windows)]
    unsafe {
        RoUninitialize()
    }
    result
}
