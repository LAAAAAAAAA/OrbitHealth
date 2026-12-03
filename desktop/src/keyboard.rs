use std::{fs, io, path::Path};

#[cfg(target_os = "macos")]
#[path = "keyboard/macos.rs"]
mod platform;
#[cfg(target_os = "windows")]
#[path = "keyboard/windows.rs"]
mod platform;

use crate::protocol::Gesture;

pub const BINDINGS_FILE: &str = "shortcuts.txt";

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
struct Shortcut {
    modifiers: [bool; 4],
    key: u16,
}

impl Shortcut {
    fn parse(text: &str) -> Result<Option<Self>, String> {
        let text = text.trim().to_ascii_uppercase();
        if text.is_empty() {
            return Ok(None);
        }
        let invalid = || "请输入 PageUp、F5、A 或 Ctrl+Shift+A 等快捷键，留空停用。".to_string();
        let fields: Vec<_> = text.split('+').map(str::trim).collect();
        let mut modifiers = [false; 4];
        for name in &fields[..fields.len() - 1] {
            let index = match *name {
                "CTRL" => 0,
                "ALT" => 1,
                "SHIFT" => 2,
                #[cfg(target_os = "macos")]
                "CONTROL" => 0,
                #[cfg(target_os = "macos")]
                "OPTION" => 1,
                #[cfg(target_os = "macos")]
                "CMD" | "COMMAND" => 3,
                _ => return Err(invalid()),
            };
            if std::mem::replace(&mut modifiers[index], true) {
                return Err(invalid());
            }
        }
        let key = platform::key_code(fields[fields.len() - 1]).ok_or_else(invalid)?;
        Ok(Some(Self { modifiers, key }))
    }
}

#[derive(Clone, Copy, PartialEq)]
pub struct Bindings([Option<Shortcut>; 6]);

impl Bindings {
    pub fn load(directory: &Path) -> Result<[String; 6], String> {
        let data = match fs::read_to_string(directory.join(BINDINGS_FILE)) {
            Ok(data) => data,
            Err(error) if error.kind() == io::ErrorKind::NotFound => {
                return Ok(["PageUp", "PageDown", "", "", "", ""].map(str::to_owned));
            }
            Err(error) => return Err(format!("读取快捷键失败：{error}")),
        };
        let mut fields = std::array::from_fn(|_| String::new());
        let mut seen = [false; 6];
        for line in data.lines() {
            let Some((gesture, chord)) = line.split_once('=') else {
                return Err("快捷键文件格式无效。".into());
            };
            let Some(index) = Gesture::ALL
                .iter()
                .position(|item| item.identifier() == gesture)
            else {
                return Err("快捷键文件含未知手势。".into());
            };
            if std::mem::replace(&mut seen[index], true) {
                return Err("快捷键文件含重复手势。".into());
            }
            fields[index] = chord.into();
        }
        Self::parse(&fields)?;
        Ok(fields)
    }

    pub fn parse(fields: &[String; 6]) -> Result<Self, String> {
        let mut values = [None; 6];
        for (i, field) in fields.iter().enumerate() {
            values[i] = Shortcut::parse(field)
                .map_err(|message| format!("{}：{message}", Gesture::ALL[i].label()))?;
        }
        Ok(Self(values))
    }

    pub fn save(directory: &Path, fields: &[String; 6]) -> Result<Self, String> {
        let bindings = Self::parse(fields)?;
        let data: String = Gesture::ALL
            .iter()
            .zip(fields)
            .map(|(gesture, field)| format!("{}={}\n", gesture.identifier(), field.trim()))
            .collect();
        fs::create_dir_all(directory)
            .and_then(|()| fs::write(directory.join("shortcuts.tmp"), data))
            .and_then(|()| {
                fs::rename(
                    directory.join("shortcuts.tmp"),
                    directory.join(BINDINGS_FILE),
                )
            })
            .map_err(|error| format!("保存快捷键失败：{error}"))?;
        Ok(bindings)
    }

    pub fn dispatch(self, gesture: Gesture) -> Result<bool, String> {
        let Some(shortcut) = self.0[gesture as usize] else {
            return Ok(false);
        };
        shortcut.dispatch()?;
        Ok(true)
    }
}
