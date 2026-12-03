use std::sync::Once;

use objc2_app_kit::NSWorkspace;
use objc2_core_graphics::{
    CGEvent, CGEventFlags, CGEventSource, CGEventSourceStateID, CGEventTapLocation,
    CGPreflightPostEventAccess, CGRequestPostEventAccess,
};

use super::Shortcut;

// Quartz uses physical virtual key codes from HIToolbox/Events.h.
const LETTERS: [u16; 26] = [
    0, 11, 8, 2, 14, 3, 5, 4, 34, 38, 40, 37, 46, 45, 31, 35, 12, 15, 1, 17, 32, 9, 13, 7, 16, 6,
];
const DIGITS: [u16; 10] = [29, 18, 19, 20, 21, 23, 22, 26, 28, 25];
const FUNCTION_KEYS: [u16; 20] = [
    122, 120, 99, 118, 96, 97, 98, 100, 101, 109, 103, 111, 105, 107, 113, 106, 64, 79, 80, 90,
];

pub(super) fn key_code(name: &str) -> Option<u16> {
    Some(match name {
        "PAGEUP" => 116,
        "PAGEDOWN" => 121,
        "LEFT" => 123,
        "RIGHT" => 124,
        "DOWN" => 125,
        "UP" => 126,
        "HOME" => 115,
        "END" => 119,
        "HELP" => 114,
        "DELETE" => 117,
        "BACKSPACE" => 51,
        "SPACE" => 49,
        "ENTER" | "RETURN" => 36,
        "ESC" | "ESCAPE" => 53,
        "TAB" => 48,
        name => match name.as_bytes() {
            [code @ b'A'..=b'Z'] => LETTERS[(code - b'A') as usize],
            [code @ b'0'..=b'9'] => DIGITS[(code - b'0') as usize],
            [b'F', ..] => {
                let number = name[1..].parse::<usize>().ok()?;
                *FUNCTION_KEYS.get(number.checked_sub(1)?)?
            }
            _ => return None,
        },
    })
}

const MODIFIERS: [CGEventFlags; 4] = [
    CGEventFlags::MaskControl,
    CGEventFlags::MaskAlternate,
    CGEventFlags::MaskShift,
    CGEventFlags::MaskCommand,
];

impl Shortcut {
    fn flags(self) -> CGEventFlags {
        MODIFIERS
            .into_iter()
            .zip(self.modifiers)
            .filter_map(|(flag, required)| required.then_some(flag))
            .collect()
    }

    pub(super) fn dispatch(self) -> Result<(), String> {
        if !CGPreflightPostEventAccess() {
            static REQUEST: Once = Once::new();
            REQUEST.call_once(|| {
                CGRequestPostEventAccess();
            });
            return Err("请在「系统设置 → 隐私与安全性 → 辅助功能」中允许 xLeaptic 控制电脑，再切回目标应用并重试。".into());
        }

        let target = NSWorkspace::sharedWorkspace()
            .frontmostApplication()
            .ok_or("请先切换到需要控制的应用。")?;
        let pid = target.processIdentifier();
        if pid <= 0 || pid as u32 == std::process::id() {
            return Err("请把 Keynote、PowerPoint 放映窗口或其他目标应用切到前台。".into());
        }

        let flags = self.flags();
        let state = CGEventSourceStateID::HIDSystemState;
        let held = CGEventSource::flags_state(state);
        if MODIFIERS
            .into_iter()
            .any(|flag| held.contains(flag) && !flags.contains(flag))
            || CGEventSource::key_state(state, self.key)
        {
            return Err("请松开电脑上按住的按键后重试。".into());
        }
        let event = |down| {
            CGEvent::new_keyboard_event(None, self.key, down).ok_or("macOS 无法创建键盘事件。")
        };
        let down = event(true)?;
        let up = event(false)?;
        for event in [&down, &up] {
            CGEvent::set_flags(Some(event), flags);
            CGEvent::post(CGEventTapLocation::HIDEventTap, Some(event));
        }
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn maps_presentation_keys_and_mac_modifiers() {
        let parse = |text| Shortcut::parse(text).unwrap().unwrap();
        assert_eq!(parse("PageUp").key, 116);
        assert_eq!(parse("PageDown").key, 121);
        assert_eq!(parse("F5").key, 96);
        assert_eq!(parse("F20").key, 90);
        let chord = parse("Command+Option+Shift+a");
        assert_eq!(chord.key, 0);
        assert_eq!(
            chord.flags(),
            CGEventFlags::MaskCommand | CGEventFlags::MaskAlternate | CGEventFlags::MaskShift
        );
        assert_eq!(parse("Ctrl+8").key, 28);
        assert!(Shortcut::parse("F21").is_err());
        assert!(Shortcut::parse("Cmd+Command+a").is_err());
    }
}
