use std::mem::size_of;

use windows::Win32::UI::{
    Input::KeyboardAndMouse::{
        GetAsyncKeyState, INPUT, INPUT_0, INPUT_KEYBOARD, KEYBD_EVENT_FLAGS, KEYBDINPUT,
        KEYEVENTF_EXTENDEDKEY, KEYEVENTF_KEYUP, MAPVK_VK_TO_VSC_EX, MapVirtualKeyW, SendInput,
        VIRTUAL_KEY,
    },
    WindowsAndMessaging::{GetForegroundWindow, GetWindowThreadProcessId},
};

use super::Shortcut;

const MODIFIERS: [u16; 3] = [0x11, 0x12, 0x10]; // Ctrl, Alt, Shift.
const WINDOWS_KEYS: [u16; 2] = [0x5b, 0x5c];

pub(super) fn key_code(name: &str) -> Option<u16> {
    Some(match name {
        "PAGEUP" => 0x21,
        "PAGEDOWN" => 0x22,
        "LEFT" => 0x25,
        "UP" => 0x26,
        "RIGHT" => 0x27,
        "DOWN" => 0x28,
        "HOME" => 0x24,
        "END" => 0x23,
        "INSERT" => 0x2d,
        "DELETE" => 0x2e,
        "SPACE" => 0x20,
        "ENTER" => 0x0d,
        "ESC" | "ESCAPE" => 0x1b,
        "TAB" => 0x09,
        "BACKSPACE" => 0x08,
        name => match name.as_bytes() {
            [code @ (b'A'..=b'Z' | b'0'..=b'9')] => u16::from(*code),
            [b'F', rest @ ..] => {
                let number: u16 = std::str::from_utf8(rest)
                    .ok()
                    .and_then(|value| value.parse().ok())
                    .filter(|number| (1..=24).contains(number))?;
                0x6f + number
            }
            _ => return None,
        },
    })
}

impl Shortcut {
    fn sequence(self, is_down: impl Fn(u16) -> bool) -> Option<Vec<(u16, bool)>> {
        if is_down(self.key) || WINDOWS_KEYS.into_iter().any(&is_down) {
            return None;
        }
        let mut keys = Vec::new();
        for (key, required) in MODIFIERS.into_iter().zip(self.modifiers) {
            match (required, is_down(key)) {
                (false, true) => return None,
                (true, false) => keys.push(key),
                _ => {}
            }
        }
        keys.push(self.key);
        Some(
            keys.iter()
                .map(|key| (*key, false))
                .chain(keys.iter().rev().map(|key| (*key, true)))
                .collect(),
        )
    }

    pub(super) fn dispatch(self) -> Result<(), String> {
        let mut process_id = 0;
        unsafe {
            let window = GetForegroundWindow();
            if window.is_invalid() {
                return Err("请先切换到需要控制的窗口。".into());
            }
            GetWindowThreadProcessId(window, Some(&mut process_id));
        }
        if process_id == std::process::id() {
            return Err("请把 PowerPoint 放映窗口或其他目标应用切到前台。".into());
        }
        let Some(sequence) = self.sequence(|key| unsafe { GetAsyncKeyState(i32::from(key)) < 0 })
        else {
            return Err("请松开电脑上按住的按键后重试。".into());
        };
        let inputs: Vec<_> = sequence
            .iter()
            .map(|&(key, up)| keyboard_input(key, up))
            .collect();
        let sent = send_input(&inputs);
        if sent == inputs.len() {
            return Ok(());
        }
        let pressed = sequence.len() / 2;
        let remaining = if sent < pressed {
            &inputs[inputs.len() - sent..]
        } else {
            &inputs[sent..]
        };
        if !remaining.is_empty() {
            send_input(remaining);
        }
        Err(format!(
            "Windows 只接收了 {sent}/{} 个按键事件。请确认目标窗口与本程序权限相同。",
            inputs.len()
        ))
    }
}

fn keyboard_input(key: u16, up: bool) -> INPUT {
    let scan = unsafe { MapVirtualKeyW(u32::from(key), MAPVK_VK_TO_VSC_EX) };
    let mut flags = KEYBD_EVENT_FLAGS(0);
    if scan >> 8 == 0xe0 {
        flags |= KEYEVENTF_EXTENDEDKEY;
    }
    if up {
        flags |= KEYEVENTF_KEYUP;
    }
    INPUT {
        r#type: INPUT_KEYBOARD,
        Anonymous: INPUT_0 {
            ki: KEYBDINPUT {
                wVk: VIRTUAL_KEY(key),
                wScan: (scan & 0xff) as u16,
                dwFlags: flags,
                ..Default::default()
            },
        },
    }
}

fn send_input(inputs: &[INPUT]) -> usize {
    unsafe { SendInput(inputs, size_of::<INPUT>() as i32) as usize }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn validates_chords_and_modifier_order() {
        let parse = |text| Shortcut::parse(text).unwrap();
        assert_eq!(parse("  "), None);
        assert_eq!(parse("PageUp").unwrap().key, 0x21);
        assert_eq!(parse("F24").unwrap().key, 0x87);
        for invalid in [
            "Ctrl",
            "Ctrl+Ctrl+A",
            "Ctrl++",
            "F25",
            "A+Ctrl",
            "no action",
        ] {
            assert!(Shortcut::parse(invalid).is_err(), "{invalid}");
        }
        let shortcut = parse("Shift+Ctrl+a").unwrap();
        assert_eq!(
            shortcut.sequence(|_| false),
            Some(vec![
                (0x11, false),
                (0x10, false),
                (0x41, false),
                (0x41, true),
                (0x10, true),
                (0x11, true),
            ])
        );
        assert_eq!(shortcut.sequence(|key| key == 0x12), None);
        assert_eq!(
            shortcut.sequence(|key| key == 0x11),
            Some(vec![
                (0x10, false),
                (0x41, false),
                (0x41, true),
                (0x10, true),
            ])
        );
    }
}
