use std::{
    fs, io,
    io::Write,
    os::windows::io::{AsRawHandle, FromRawHandle, OwnedHandle},
    path::Path,
    process::ExitCode,
    time::Duration,
};

use tokio_util::sync::CancellationToken;
use windows::{
    Win32::{
        Foundation::{ERROR_CANCELLED, HANDLE, WAIT_OBJECT_0, WAIT_TIMEOUT},
        System::Threading::{
            CreateEventW, EVENT_MODIFY_STATE, GetExitCodeProcess, OpenEventW, OpenProcess,
            PROCESS_SYNCHRONIZE, SYNCHRONIZATION_SYNCHRONIZE, SetEvent, WaitForMultipleObjects,
            WaitForSingleObject,
        },
        UI::{
            Shell::{SEE_MASK_NOCLOSEPROCESS, SHELLEXECUTEINFOW, ShellExecuteExW},
            WindowsAndMessaging::{MB_ICONERROR, MB_OK, MessageBoxW, SW_HIDE},
        },
    },
    core::{HRESULT, HSTRING, PCWSTR, w},
};

use crate::{
    ble, hid_node,
    worker::{Reporter, Update},
};
const RECEIPT: &str = "windows-input-recovery.txt";
const SWITCH_WINDOW_MS: u32 = 45_000;
const RESTORE_FAILED: u8 = 2;

#[derive(Clone, Copy, PartialEq, Eq)]
pub enum Action {
    Pause,
    Restore,
}

pub fn pending(dir: &Path) -> Result<Option<(u64, String)>, String> {
    let text = match fs::read_to_string(dir.join(RECEIPT)) {
        Ok(text) => text,
        Err(e) if e.kind() == io::ErrorKind::NotFound => return Ok(None),
        Err(e) => return Err(format!("读取 Windows 输入恢复记录失败：{e}")),
    };
    let (address, node) = text.split_once('\n').ok_or("Windows 输入恢复记录损坏。")?;
    let address = ble::parse_address(address).ok_or("恢复记录的戒指地址无效。")?;
    if hid_node::is_running(address, node) == Ok(true) {
        match fs::remove_file(dir.join(RECEIPT)) {
            Err(e) if e.kind() != io::ErrorKind::NotFound => {
                return Err(format!("清理已恢复的 Windows 输入记录失败：{e}"));
            }
            _ => return Ok(None),
        }
    }
    Ok(Some((address, node.to_owned())))
}

fn event_name(pid: u32, nonce: u64, kind: &str) -> HSTRING {
    format!("Local\\xLeaptic-{pid}-{nonce:016x}-{kind}").into()
}

fn own(handle: HANDLE) -> OwnedHandle {
    unsafe { OwnedHandle::from_raw_handle(handle.0) }
}
fn raw(handle: &OwnedHandle) -> HANDLE {
    HANDLE(handle.as_raw_handle())
}

fn launch(address: u64, instance: &str, action: Action, nonce: u64) -> Result<OwnedHandle, String> {
    let exe: HSTRING = std::env::current_exe()
        .map_err(|e| e.to_string())?
        .as_path()
        .into();
    let mode = if action == Action::Pause {
        "pause"
    } else {
        "restore"
    };
    // ShellExecuteEx starts this executable directly. Quote the PnP ID as one argument.
    if instance.contains('"') || instance.ends_with('\\') || instance.chars().any(char::is_control)
    {
        return Err("戒指输入服务的实例标识无效。".into());
    }
    let args: HSTRING = format!(
        r#"--ring-input-helper {mode} {address:012X} {} {nonce:016x} "{instance}""#,
        std::process::id()
    )
    .into();
    let mut info = SHELLEXECUTEINFOW {
        cbSize: size_of::<SHELLEXECUTEINFOW>() as u32,
        fMask: SEE_MASK_NOCLOSEPROCESS,
        lpVerb: w!("runas"),
        lpFile: PCWSTR(exe.as_ptr()),
        lpParameters: PCWSTR(args.as_ptr()),
        nShow: SW_HIDE.0,
        ..Default::default()
    };
    unsafe { ShellExecuteExW(&mut info) }.map_err(|e| {
        if e.code() == HRESULT::from_win32(ERROR_CANCELLED.0) {
            "已取消管理员授权。".to_owned()
        } else {
            format!("启动 Windows 输入助手失败：{e}")
        }
    })?;
    if info.hProcess.is_invalid() {
        return Err("未收到 Windows 输入助手的进程句柄。".into());
    }
    Ok(own(info.hProcess))
}

pub async fn run(
    address: u64,
    action: Action,
    dir: &Path,
    report: &Reporter,
    stop: &CancellationToken,
) -> Result<(), String> {
    if action == Action::Pause && !ble::is_connected(address).await? {
        report.update(Update::WindowsInputAction(None));
        report.update(Update::Detail(
            "Windows 已断开戒指，可在另一台设备上连接。".into(),
        ));
        return Ok(());
    }
    let instance = hid_node::find(address)?;
    let receipt = dir.join(RECEIPT);
    match (action, pending(dir)?) {
        (Action::Restore, Some((saved, ref node)))
            if saved == address && instance.eq_ignore_ascii_case(node) =>
        {
            ()
        }
        (Action::Restore, None) if hid_node::is_running(address, &instance)? => {
            report.update(Update::WindowsInputAction(None));
            return Ok(());
        }
        (Action::Restore, _) => return Err("无法核对这枚戒指上次临时停用的输入服务。".into()),
        (Action::Pause, Some(_)) => return Err("请先恢复上次临时停用的戒指输入服务。".into()),
        (Action::Pause, None) => (),
    }
    let pid = std::process::id();
    let nonce = getrandom::u64().map_err(|e| e.to_string())?;
    let ready = own(
        unsafe { CreateEventW(None, true, false, &event_name(pid, nonce, "ready")) }
            .map_err(|e| e.to_string())?,
    );
    let resume = own(
        unsafe { CreateEventW(None, true, false, &event_name(pid, nonce, "resume")) }
            .map_err(|e| e.to_string())?,
    );
    let child = launch(address, &instance, action, nonce)?;
    let mut paused = false;
    let mut resume_sent = false;
    let mut receipt_error = None;
    let mut owns_receipt = action == Action::Restore;
    loop {
        if !paused && unsafe { WaitForSingleObject(raw(&ready), 0) } == WAIT_OBJECT_0 {
            paused = true;
            match fs::OpenOptions::new()
                .write(true)
                .create_new(true)
                .open(&receipt)
            {
                Ok(mut file) => {
                    owns_receipt = true;
                    if let Err(e) = write!(file, "{address:012X}\n{instance}") {
                        receipt_error = Some(format!("保存 Windows 输入恢复记录失败：{e}"));
                    }
                }
                Err(e) => receipt_error = Some(format!("创建 Windows 输入恢复记录失败：{e}")),
            }
            report.update(Update::WindowsInputPaused);
        }
        if !resume_sent && (stop.is_cancelled() || receipt_error.is_some()) {
            unsafe { SetEvent(raw(&resume)) }.map_err(|e| format!("通知助手提前恢复失败：{e}"))?;
            resume_sent = true;
        }
        match unsafe { WaitForSingleObject(raw(&child), 0) } {
            WAIT_OBJECT_0 => break,
            WAIT_TIMEOUT => tokio::time::sleep(Duration::from_millis(100)).await,
            _ => {
                return Err(format!(
                    "读取 Windows 输入助手状态失败：{}",
                    windows::core::Error::from_thread()
                ));
            }
        }
    }
    let mut code = 0;
    unsafe { GetExitCodeProcess(raw(&child), &mut code) }.map_err(|e| e.to_string())?;
    if code != 0 {
        if code == u32::from(RESTORE_FAILED) || paused || action == Action::Restore {
            report.update(Update::WindowsInputAction(Some((address, Action::Restore))));
            return Err(
                "Windows 输入服务尚未恢复，请点「恢复 Windows 输入连接」重试，或重启电脑。".into(),
            );
        }
        return Err("Windows 输入连接未释放。".into());
    }
    if owns_receipt {
        match fs::remove_file(receipt) {
            Err(e) if e.kind() != io::ErrorKind::NotFound => {
                return Err(format!("输入已恢复，清理恢复记录失败：{e}"));
            }
            _ => (),
        }
    }
    report.update(Update::WindowsInputAction(None));
    if let Some(e) = receipt_error {
        return Err(e);
    }
    Ok(())
}

// The elevated helper operates on one validated HOGP child. It never reads or writes GUI files.
pub fn helper_command() -> Option<ExitCode> {
    let args: Vec<_> = std::env::args().skip(1).collect();
    if args.first().map(String::as_str) != Some("--ring-input-helper") {
        return None;
    }
    let result =
        (|| {
            let [_, mode, address, pid, nonce, instance] = args.as_slice() else {
                return Err("参数无效。".to_owned());
            };
            let address = ble::parse_address(address).ok_or("戒指地址无效。")?;
            let pid = pid.parse::<u32>().map_err(|_| "进程标识无效。")?;
            let nonce = u64::from_str_radix(nonce, 16).map_err(|_| "会话标识无效。")?;
            let parent = own(unsafe { OpenProcess(PROCESS_SYNCHRONIZE, false, pid) }
                .map_err(|e| e.to_string())?);
            let resume = own(unsafe {
                OpenEventW(
                    SYNCHRONIZATION_SYNCHRONIZE,
                    false,
                    &event_name(pid, nonce, "resume"),
                )
            }
            .map_err(|e| e.to_string())?);
            let ready = own(unsafe {
                OpenEventW(EVENT_MODIFY_STATE, false, &event_name(pid, nonce, "ready"))
            }
            .map_err(|e| e.to_string())?);
            let restore = |node: &str| match hid_node::restore(address, node) {
                Ok(()) => ExitCode::SUCCESS,
                Err(e) => {
                    show_error(&e);
                    ExitCode::from(RESTORE_FAILED)
                }
            };
            match mode.as_str() {
                "restore" => Ok(restore(instance)),
                "pause" => {
                    let handles = [raw(&parent), raw(&resume)];
                    if unsafe { WaitForMultipleObjects(&handles, false, 0) } != WAIT_TIMEOUT {
                        return Ok(ExitCode::SUCCESS);
                    }
                    hid_node::disable(address, instance)?;
                    if unsafe { SetEvent(raw(&ready)) }.is_ok() {
                        unsafe {
                            WaitForMultipleObjects(&handles, false, SWITCH_WINDOW_MS);
                        }
                    }
                    Ok(restore(instance))
                }
                _ => Err("操作无效。".into()),
            }
        })();
    Some(result.unwrap_or_else(|message| {
        show_error(&message);
        ExitCode::FAILURE
    }))
}

fn show_error(message: &str) {
    unsafe {
        MessageBoxW(
            None,
            &HSTRING::from(message),
            w!("xLeaptic · Windows 输入连接"),
            MB_OK | MB_ICONERROR,
        );
    }
}
