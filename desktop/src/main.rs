#![cfg_attr(all(windows, not(test)), windows_subsystem = "windows")]

#[cfg(windows)]
mod ble;
#[cfg(target_os = "macos")]
#[path = "ble_macos.rs"]
mod ble;
mod keyboard;
mod lan;
mod protocol;
mod ui;
mod worker;

#[cfg(target_os = "macos")]
use nsh_platform_macos as platform;
#[cfg(windows)]
use nsh_platform_windows as platform;

fn main() -> std::process::ExitCode {
    platform::run_app(
        platform::AppSource::Rust(platform::Root::of::<ui::App>()),
        platform::AppOptions {
            title: "xLeaptic".into(),
            #[cfg(windows)]
            app_id: "io.github.xleaptic.windows".into(),
            #[cfg(target_os = "macos")]
            app_id: "io.github.xleaptic.macos".into(),
            size: (960, 690),
            ..Default::default()
        },
    )
}
