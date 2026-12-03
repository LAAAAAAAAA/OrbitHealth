use windows::Win32::Devices::DeviceAndDriverInstallation::{
    CM_DEVNODE_STATUS_FLAGS, CM_Disable_DevNode, CM_Enable_DevNode, CM_GETIDLIST_FILTER_ENUMERATOR,
    CM_GETIDLIST_FILTER_PRESENT, CM_Get_DevNode_Status, CM_Get_Device_ID_List_SizeW,
    CM_Get_Device_ID_ListW, CM_Get_Device_IDW, CM_Get_Parent, CM_LOCATE_DEVNODE_NORMAL,
    CM_Locate_DevNodeW, CM_PROB, CM_PROB_DISABLED, CONFIGRET, CR_ACCESS_DENIED, CR_BUFFER_SMALL,
    CR_SUCCESS, DN_HAS_PROBLEM, DN_STARTED, MAX_DEVICE_ID_LEN,
};
use windows::core::{HSTRING, w};

const HOGP: &str = "{00001812-0000-1000-8000-00805F9B34FB}";

fn check(result: CONFIGRET, action: &str) -> Result<(), String> {
    match result {
        CR_SUCCESS => Ok(()),
        CR_ACCESS_DENIED => Err(format!("{action}被拒绝，请确认管理员权限。")),
        code => Err(format!("{action}失败（Windows PnP 0x{:02X}）。", code.0)),
    }
}

fn matches_id(id: &str, bus: &str, device: &str) -> bool {
    let mut fields = id.split('\\');
    matches!(
        (fields.next(), fields.next(), fields.next(), fields.next()),
        (Some(found_bus), Some(found_device), Some(instance), None)
        if found_bus.eq_ignore_ascii_case(bus) && found_device.eq_ignore_ascii_case(device)
            && !instance.is_empty() && !instance.contains('\0')
    )
}

fn hogp_id(id: &str, address: u64) -> bool {
    matches_id(id, "BTHLEDEVICE", &format!("{HOGP}_{address:012X}"))
}

fn ring_id(id: &str, address: u64) -> bool {
    matches_id(id, "BTHLE", &format!("Dev_{address:012X}"))
}

fn verified_node(address: u64, instance: &str) -> Result<u32, String> {
    if address == 0 || address > 0xFFFF_FFFF_FFFF || !hogp_id(instance, address) {
        return Err("节点与这枚戒指的蓝牙地址或 HID 服务不匹配。".into());
    }
    let mut node = 0;
    let mut parent = 0;
    let mut parent_id = [0u16; MAX_DEVICE_ID_LEN as usize];
    unsafe {
        check(
            CM_Locate_DevNodeW(
                &mut node,
                &HSTRING::from(instance),
                CM_LOCATE_DEVNODE_NORMAL,
            ),
            "定位戒指 HID 节点",
        )?;
        check(CM_Get_Parent(&mut parent, node, 0), "定位蓝牙父节点")?;
        check(
            CM_Get_Device_IDW(parent, &mut parent_id, 0),
            "读取蓝牙父节点标识",
        )?;
    }
    let id = parent_id.split(|c| *c == 0).next().unwrap_or_default();
    if !ring_id(&String::from_utf16_lossy(id), address) {
        return Err("HID 节点不属于这枚蓝牙戒指。".into());
    }
    Ok(node)
}

/// Includes present-but-disabled nodes so a saved receipt can be restored.
pub fn find(address: u64) -> Result<String, String> {
    if address == 0 || address > 0xFFFF_FFFF_FFFF {
        return Err("戒指蓝牙地址无效。".into());
    }
    let flags = CM_GETIDLIST_FILTER_ENUMERATOR | CM_GETIDLIST_FILTER_PRESENT;
    let ids = loop {
        let mut len = 0;
        unsafe {
            check(
                CM_Get_Device_ID_List_SizeW(&mut len, w!("BTHLEDEVICE"), flags),
                "读取蓝牙设备列表长度",
            )?;
            let mut ids = vec![0u16; len as usize];
            let result = CM_Get_Device_ID_ListW(w!("BTHLEDEVICE"), &mut ids, flags);
            if result == CR_BUFFER_SMALL {
                continue; // The PnP tree grew between the two calls.
            }
            check(result, "读取蓝牙设备列表")?;
            break ids;
        }
    };
    let mut candidates = ids
        .split(|c| *c == 0)
        .take_while(|id| !id.is_empty())
        .map(String::from_utf16_lossy)
        .filter(|id| hogp_id(id, address));
    let instance = candidates
        .next()
        .ok_or("没有找到这枚戒指的系统 HID 节点。")?;
    if candidates.next().is_some() {
        return Err("找到多个匹配的戒指 HID 节点，无法确定目标。".into());
    }
    verified_node(address, &instance)?;
    Ok(instance)
}

#[derive(Debug, Eq, PartialEq)]
enum NodeState {
    Running,
    Disabled,
    Unavailable(u32),
}

fn classify(flags: CM_DEVNODE_STATUS_FLAGS, problem: CM_PROB) -> NodeState {
    if flags.contains(DN_HAS_PROBLEM) && problem == CM_PROB_DISABLED {
        NodeState::Disabled
    } else if !flags.contains(DN_HAS_PROBLEM) && flags.contains(DN_STARTED) {
        NodeState::Running
    } else {
        NodeState::Unavailable(problem.0)
    }
}

fn status(node: u32) -> Result<NodeState, String> {
    let mut flags = CM_DEVNODE_STATUS_FLAGS::default();
    let mut problem = CM_PROB::default();
    check(
        unsafe { CM_Get_DevNode_Status(&mut flags, &mut problem, node, 0) },
        "读取 HID 节点状态",
    )?;
    Ok(classify(flags, problem))
}

pub fn is_running(address: u64, instance: &str) -> Result<bool, String> {
    Ok(status(verified_node(address, instance)?)? == NodeState::Running)
}

pub fn disable(address: u64, instance: &str) -> Result<(), String> {
    let node = verified_node(address, instance)?;
    match status(node)? {
        NodeState::Running => {}
        NodeState::Disabled => return Err("戒指的 HID 节点原本就已停用。".into()),
        NodeState::Unavailable(code) => {
            return Err(format!("戒指的 HID 节点未正常启动（问题代码 {code}）。"));
        }
    }
    // Flags 0 leaves the device enabled after Windows restarts.
    check(unsafe { CM_Disable_DevNode(node, 0) }, "临时停用戒指 HID")
}

/// Only restore an instance recorded after disable succeeded.
pub fn restore(address: u64, instance: &str) -> Result<(), String> {
    let node = verified_node(address, instance)?;
    match status(node)? {
        NodeState::Running => Ok(()),
        NodeState::Disabled => check(unsafe { CM_Enable_DevNode(node, 0) }, "恢复戒指 HID"),
        NodeState::Unavailable(code) => Err(format!(
            "戒指的 HID 节点未处于可恢复的停用状态（问题代码 {code}）。"
        )),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn keeps_user_disabled_and_failed_nodes_distinct_from_a_running_node() {
        assert_eq!(classify(DN_STARTED, CM_PROB(0)), NodeState::Running);
        assert_eq!(
            classify(DN_HAS_PROBLEM, CM_PROB_DISABLED),
            NodeState::Disabled
        );
        assert_eq!(
            classify(DN_HAS_PROBLEM | DN_STARTED, CM_PROB(10)),
            NodeState::Unavailable(10)
        );
    }

    #[test]
    fn matches_only_the_hogp_service_and_its_ble_parent_at_the_full_address() {
        let addr = 0x0012_3456_789A;
        let service = format!(r"bthledevice\{HOGP}_00123456789a\1&0");
        let parent = r"BTHLE\Dev_00123456789A\2&0";
        assert!(hogp_id(&service, addr));
        assert!(ring_id(parent, addr));
        assert!(!hogp_id(&service, addr + 1));
        assert!(!ring_id(parent, addr + 1));
        assert!(!hogp_id(&service.replace("1812", "180F"), addr));
        assert!(!hogp_id(&service.replace("bthledevice", "HID"), addr));
        assert!(!hogp_id(&service.replace("1&0", ""), addr));
        assert!(!hogp_id(&format!("{service}\0untrusted"), addr));
        assert!(!hogp_id(&format!(r"{service}\extra"), addr));
        assert!(!ring_id(&service, addr));
    }
}
