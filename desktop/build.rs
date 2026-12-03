#[cfg(windows)]
fn main() -> std::io::Result<()> {
    if std::env::var("CARGO_CFG_TARGET_OS").as_deref() != Ok("windows") {
        return Ok(());
    }
    let icon = "assets/xleaptic.ico";
    println!("cargo:rerun-if-changed={icon}");
    winresource::WindowsResource::new().set_icon(icon).compile()
}

#[cfg(not(windows))]
fn main() {}
