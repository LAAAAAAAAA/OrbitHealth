use std::time::{Duration, Instant};

pub const EVENT_MODE: u8 = 9;
const MODE_COMMAND: u8 = 0x3b;
const TAP_WINDOW: Duration = Duration::from_millis(450);

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum Gesture {
    SwipeUp,
    SwipeDown,
    Tap,
    DoubleTap,
    TripleTap,
    LongPress,
}

impl Gesture {
    pub const ALL: [Self; 6] = [
        Self::SwipeUp,
        Self::SwipeDown,
        Self::Tap,
        Self::DoubleTap,
        Self::TripleTap,
        Self::LongPress,
    ];

    pub fn identifier(self) -> &'static str {
        match self {
            Self::SwipeUp => "swipe_up",
            Self::SwipeDown => "swipe_down",
            Self::Tap => "tap",
            Self::DoubleTap => "double_tap",
            Self::TripleTap => "triple_tap",
            Self::LongPress => "long_press",
        }
    }

    pub fn label(self) -> &'static str {
        match self {
            Self::SwipeUp => "上滑",
            Self::SwipeDown => "下滑",
            Self::Tap => "单击",
            Self::DoubleTap => "双击",
            Self::TripleTap => "三击",
            Self::LongPress => "长按",
        }
    }
}

pub fn read_mode() -> [u8; 16] {
    mode_command(1, 0)
}

pub fn write_mode(mode: u8) -> [u8; 16] {
    mode_command(2, mode)
}

fn mode_command(operation: u8, mode: u8) -> [u8; 16] {
    let mut frame = [0; 16];
    frame[0] = MODE_COMMAND;
    frame[1] = operation;
    frame[3] = mode;
    frame[15] = checksum(&frame[..15]);
    frame
}

fn checksum(data: &[u8]) -> u8 {
    data.iter().fold(0u8, |sum, b| sum.wrapping_add(*b))
}

pub fn valid_frame(frame: &[u8]) -> bool {
    frame.len() == 16 && frame[15] == checksum(&frame[..15])
}

pub fn mode_reply(frame: &[u8]) -> Option<Result<u8, u8>> {
    if !valid_frame(frame) {
        return None;
    }
    match frame[..4] {
        [MODE_COMMAND, 1, 0, mode] => Some(Ok(mode)),
        [0xbb, code, ..] => Some(Err(code)),
        _ => None,
    }
}

pub fn button_event(frame: &[u8]) -> Option<u8> {
    if !valid_frame(frame) {
        return None;
    }
    match frame[..3] {
        [0x73 | 0x78, 0x2d, button @ 1..=4] => Some(button),
        _ => None,
    }
}

#[derive(Default)]
pub struct Touch {
    taps: u8,
    deadline: Option<Instant>,
}

impl Touch {
    pub fn deadline(&self) -> Option<Instant> {
        self.deadline
    }

    pub fn accept(&mut self, button: u8, now: Instant) -> [Option<Gesture>; 2] {
        if button == 3 {
            let pending = if self.deadline.is_some_and(|deadline| now > deadline) {
                self.flush()
            } else {
                None
            };
            self.taps += 1;
            if self.taps == 3 {
                self.flush();
                return [pending, Some(Gesture::TripleTap)];
            }
            self.deadline = Some(now + TAP_WINDOW);
            return [pending, None];
        }
        let gesture = match button {
            1 => Gesture::SwipeDown,
            2 => Gesture::SwipeUp,
            4 => Gesture::LongPress,
            _ => return [None, None],
        };
        [self.flush(), Some(gesture)]
    }

    pub fn flush(&mut self) -> Option<Gesture> {
        self.deadline = None;
        match std::mem::take(&mut self.taps) {
            1 => Some(Gesture::Tap),
            2 => Some(Gesture::DoubleTap),
            _ => None,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn checks_wire_vectors_and_ignores_write_acknowledgment() {
        assert_eq!(
            read_mode(),
            [0x3b, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0x3c]
        );
        assert_eq!(
            write_mode(9),
            [0x3b, 2, 0, 9, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0x46]
        );
        assert_eq!(mode_reply(&write_mode(9)), None);
        assert_eq!(mode_reply(&mode_command(1, 9)), Some(Ok(9)));
        let mut bad = mode_command(1, 9);
        bad[15] ^= 1;
        assert_eq!(mode_reply(&bad), None);
        for (opcode, button, check) in [(0x73, 1, 0xa1), (0x78, 2, 0xa7), (0x78, 4, 0xa9)] {
            assert_eq!(
                button_event(&[
                    opcode, 0x2d, button, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, check
                ]),
                Some(button)
            );
        }
    }

    #[test]
    fn groups_taps_once_and_flushes_before_movement() {
        let mut touch = Touch::default();
        let now = Instant::now();
        let ms = |delay| now + Duration::from_millis(delay);
        assert_eq!(touch.accept(3, ms(0)), [None, None]);
        assert_eq!(touch.deadline(), Some(ms(450)));
        assert_eq!(touch.accept(3, ms(450)), [None, None]);
        assert_eq!(
            touch.accept(2, ms(451)),
            [Some(Gesture::DoubleTap), Some(Gesture::SwipeUp)]
        );
        assert_eq!(touch.accept(3, ms(500)), [None, None]);
        assert_eq!(touch.accept(3, ms(600)), [None, None]);
        assert_eq!(touch.accept(3, ms(700)), [None, Some(Gesture::TripleTap)]);
        assert_eq!(touch.flush(), None);
        assert_eq!(touch.accept(3, ms(800)), [None, None]);
        assert_eq!(touch.accept(3, ms(1251)), [Some(Gesture::Tap), None]);
        assert_eq!(
            touch.accept(4, ms(1300)),
            [Some(Gesture::Tap), Some(Gesture::LongPress)]
        );
        assert_eq!(touch.accept(1, ms(1301)), [None, Some(Gesture::SwipeDown)]);
    }
}
