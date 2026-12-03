use std::{
    future::pending,
    net::{IpAddr, Ipv4Addr, SocketAddr},
    time::Duration,
};

#[cfg(windows)]
use std::mem::size_of;
use tokio::{
    io::{AsyncReadExt, AsyncWriteExt},
    net::{TcpListener, TcpStream},
    task::JoinSet,
    time::timeout,
};
use tokio_util::sync::CancellationToken;
#[cfg(windows)]
use windows::Win32::{
    NetworkManagement::{
        IpHelper::{
            GAA_FLAG_SKIP_ANYCAST, GAA_FLAG_SKIP_DNS_SERVER, GAA_FLAG_SKIP_MULTICAST,
            GetAdaptersAddresses, IF_TYPE_SOFTWARE_LOOPBACK,
        },
        Ndis::IfOperStatusUp,
    },
    Networking::WinSock::{AF_INET, SOCKADDR_IN},
};

use crate::{
    protocol::Gesture,
    worker::{Reporter, Update},
};

pub const PORT: u16 = 48190;
const MAX_LINE: usize = 64;
const HANDSHAKE_TIMEOUT: Duration = Duration::from_secs(3);

pub async fn listen(report: &Reporter, stop: &CancellationToken) -> Result<(), String> {
    let local = addresses()?;
    let pin = create_pin()?;
    let hello = format!("XLEAPTIC/1 {pin}");
    let listener = TcpListener::bind((Ipv4Addr::UNSPECIFIED, PORT))
        .await
        .map_err(|error| format!("无法监听 TCP {PORT}：{error}。请检查端口是否被占用。"))?;
    report.update(Update::Listening {
        addresses: local
            .iter()
            .map(|address| address.label())
            .collect::<Vec<_>>()
            .join("\n"),
        pin,
    });

    let mut generation = 0;
    let mut pairings: JoinSet<Result<(TcpStream, SocketAddr), String>> = JoinSet::new();
    let mut active: Option<TcpStream> = None;
    let mut frame = Vec::with_capacity(MAX_LINE);
    let mut unknown_reported = false;
    let mut chunk = [0u8; 256];
    loop {
        tokio::select! {
            biased;
            () = stop.cancelled() => return Ok(()),
            result = pairings.join_next(), if !pairings.is_empty() => {
                match result {
                    Some(Ok(Ok((stream, peer)))) => {
                        generation += 1;
                        active = Some(stream);
                        frame.clear();
                        unknown_reported = false;
                        report.update(Update::Peer(Some((generation, peer.ip().to_string()))));
                    }
                    Some(Ok(Err(message))) => report.update(Update::Detail(message)),
                    Some(Err(error)) => return Err(format!("手机配对任务失败：{error}")),
                    None => {}
                }
            }
            result = listener.accept(), if pairings.len() < 4 => {
                let (stream, peer) = result.map_err(|error| format!("局域网监听失败：{error}"))?;
                let IpAddr::V4(ip) = peer.ip() else { continue };
                if !ip.is_loopback() && !local.iter().any(|address| address.contains(ip)) {
                    continue;
                }
                let hello = hello.clone();
                pairings.spawn(async move {
                    match timeout(HANDSHAKE_TIMEOUT, pair(stream, peer, &hello)).await {
                        Ok(result) => result,
                        Err(_) => Err("手机配对超时，可重新连接。".into()),
                    }
                });
            }
            result = read_peer(&mut active, &mut chunk) => {
                match result {
                    Ok(0) => {
                        active = None;
                        report.update(Update::Peer(None));
                    }
                    Ok(count) => {
                        for &byte in &chunk[..count] {
                            if byte == b'\n' {
                                if let Some(gesture) = Gesture::ALL.into_iter()
                                    .find(|gesture| gesture.identifier().as_bytes() == frame) {
                                    report.gesture(generation, gesture)?;
                                } else if !unknown_reported {
                                    unknown_reported = true;
                                    report.update(Update::Detail("忽略手机发送的未知手势。".into()));
                                }
                                frame.clear();
                            } else if frame.len() == MAX_LINE {
                                active = None;
                                report.update(Update::Peer(None));
                                report.update(Update::Detail("手机发送的数据超出长度限制，已断开。".into()));
                                break;
                            } else {
                                frame.push(byte);
                            }
                        }
                    }
                    Err(error) => {
                        active = None;
                        report.update(Update::Peer(None));
                        report.update(Update::Detail(format!("手机连接中断：{error}")));
                    }
                }
            }

        }
    }
}

async fn read_peer(active: &mut Option<TcpStream>, chunk: &mut [u8]) -> std::io::Result<usize> {
    match active {
        Some(stream) => stream.read(chunk).await,
        None => pending().await,
    }
}

async fn pair(
    mut stream: TcpStream,
    peer: SocketAddr,
    hello: &str,
) -> Result<(TcpStream, SocketAddr), String> {
    let mut line = Vec::with_capacity(MAX_LINE);
    while line.len() < MAX_LINE {
        match stream.read_u8().await {
            Ok(b'\n') => break,
            Ok(byte) => line.push(byte),
            Err(_) => return Err("手机在配对完成前断开。".into()),
        }
    }
    if line != hello.as_bytes() {
        stream
            .write_all(b"ERR invalid pairing code or protocol\n")
            .await
            .map_err(|error| format!("返回配对结果失败：{error}"))?;
        return Err("手机配对被拒绝，请核对当前配对码。".into());
    }
    stream
        .write_all(b"OK\n")
        .await
        .map_err(|error| format!("确认手机配对失败：{error}"))?;
    Ok((stream, peer))
}

fn create_pin() -> Result<String, String> {
    const RANGE: u32 = 100_000_000;
    loop {
        let random = getrandom::u32().map_err(|error| format!("无法生成配对码：{error}"))?;
        if random < (u32::MAX / RANGE) * RANGE {
            return Ok(format!("{:08}", random % RANGE));
        }
    }
}

struct LocalAddress {
    ip: Ipv4Addr,
    prefix: u8,
    name: String,
}

impl LocalAddress {
    fn contains(&self, ip: Ipv4Addr) -> bool {
        let mask = u32::MAX << (32 - self.prefix);
        u32::from(self.ip) & mask == u32::from(ip) & mask
    }

    fn label(&self) -> String {
        format!("{}:{PORT}  ({})", self.ip, self.name)
    }
}

#[cfg(windows)]
fn addresses() -> Result<Vec<LocalAddress>, String> {
    let mut bytes = 15_000u32;
    let flags = GAA_FLAG_SKIP_ANYCAST | GAA_FLAG_SKIP_MULTICAST | GAA_FLAG_SKIP_DNS_SERVER;
    let mut buffer = vec![0usize; (bytes as usize).div_ceil(size_of::<usize>())];
    for _ in 0..2 {
        let start = buffer.as_mut_ptr().cast();
        let status = unsafe {
            GetAdaptersAddresses(u32::from(AF_INET.0), flags, None, Some(start), &mut bytes)
        };
        if status == 111 {
            buffer.resize((bytes as usize).div_ceil(size_of::<usize>()), 0);
            continue;
        }
        if status != 0 {
            return Err(format!("读取电脑局域网地址失败（Windows {status}）。"));
        }
        let mut endpoints = Vec::new();
        // Win32 returns linked entries and socket addresses in this aligned buffer.
        unsafe {
            let mut next = start;
            while let Some(adapter) = next.as_ref() {
                next = adapter.Next;
                if adapter.OperStatus != IfOperStatusUp
                    || adapter.IfType == IF_TYPE_SOFTWARE_LOOPBACK
                {
                    continue;
                }
                let mut source = adapter.FirstUnicastAddress;
                while let Some(unicast) = source.as_ref() {
                    source = unicast.Next;
                    let Some(sock) = unicast.Address.lpSockaddr.as_ref() else {
                        continue;
                    };
                    if sock.sa_family != AF_INET
                        || unicast.Address.iSockaddrLength < size_of::<SOCKADDR_IN>() as i32
                    {
                        continue;
                    }
                    let sock = &*unicast.Address.lpSockaddr.cast::<SOCKADDR_IN>();
                    let ip = Ipv4Addr::from(sock.sin_addr.S_un.S_addr.to_ne_bytes());
                    let prefix = unicast.OnLinkPrefixLength;
                    if !ip.is_loopback() && !ip.is_unspecified() && (1..=32).contains(&prefix) {
                        let name = adapter.FriendlyName.to_string().unwrap_or_default();
                        endpoints.push(LocalAddress { ip, prefix, name });
                    }
                }
            }
        }
        return if endpoints.is_empty() {
            Err("电脑没有可用的局域网 IPv4 地址。请先连接 Wi-Fi 或网线。".into())
        } else {
            Ok(endpoints)
        };
    }
    Err("局域网接口正在变化，请重新开始接收。".into())
}

#[cfg(target_os = "macos")]
fn addresses() -> Result<Vec<LocalAddress>, String> {
    use std::{ffi::CStr, ptr, slice};

    let mut first = ptr::null_mut();
    if unsafe { libc::getifaddrs(&mut first) } != 0 {
        return Err(format!(
            "读取电脑局域网地址失败：{}",
            std::io::Error::last_os_error()
        ));
    }
    let mut endpoints = Vec::new();
    // getifaddrs owns the list, interface names and socket addresses until freeifaddrs.
    unsafe {
        let mut next = first;
        while let Some(interface) = next.as_ref() {
            next = interface.ifa_next;
            let addr = interface.ifa_addr;
            let mask = interface.ifa_netmask;
            if interface.ifa_flags & libc::IFF_UP as u32 == 0
                || interface.ifa_flags & libc::IFF_LOOPBACK as u32 != 0
                || addr.is_null()
                || mask.is_null()
                || i32::from((*addr).sa_family) != libc::AF_INET
            {
                continue;
            }
            let ip = Ipv4Addr::from(
                (*addr.cast::<libc::sockaddr_in>())
                    .sin_addr
                    .s_addr
                    .to_ne_bytes(),
            );
            let mask = slice::from_raw_parts(mask.cast::<u8>(), usize::from((*mask).sa_len));
            if let Some(prefix) = ipv4_prefix(mask)
                && !ip.is_loopback()
                && !ip.is_unspecified()
            {
                let name = CStr::from_ptr(interface.ifa_name)
                    .to_string_lossy()
                    .into_owned();
                endpoints.push(LocalAddress { ip, prefix, name });
            }
        }
        libc::freeifaddrs(first);
    }
    if endpoints.is_empty() {
        Err("电脑没有可用的局域网 IPv4 地址。请先连接 Wi-Fi 或网线。".into())
    } else {
        Ok(endpoints)
    }
}

#[cfg(target_os = "macos")]
fn ipv4_prefix(sockaddr: &[u8]) -> Option<u8> {
    // Darwin may trim trailing zero bytes, including part of sin_addr.
    let octets = sockaddr.get(std::mem::offset_of!(libc::sockaddr_in, sin_addr)..)?;
    let count = octets.len().min(4);
    let mut bytes = [0; 4];
    bytes[..count].copy_from_slice(&octets[..count]);
    let mask = u32::from_be_bytes(bytes);
    let prefix = mask.leading_ones();
    (prefix > 0 && mask == u32::MAX << (32 - prefix)).then_some(prefix as u8)
}

#[cfg(all(test, target_os = "macos"))]
mod tests {
    use super::*;

    #[test]
    fn matches_lan_peers_with_trimmed_darwin_netmasks() {
        let address = LocalAddress {
            ip: Ipv4Addr::new(192, 168, 3, 1),
            prefix: ipv4_prefix(&[7, 0, 0, 0, 255, 255, 254]).unwrap(),
            name: "en0".into(),
        };
        assert!(address.contains(Ipv4Addr::new(192, 168, 2, 5)));
        assert!(!address.contains(Ipv4Addr::new(192, 168, 4, 5)));
        assert_eq!(ipv4_prefix(&[5, 0, 0, 0, 255]), Some(8));
        assert_eq!(ipv4_prefix(&[7, 0, 0, 0, 255, 0, 255]), None);
        assert_eq!(ipv4_prefix(&[]), None);
    }
}
