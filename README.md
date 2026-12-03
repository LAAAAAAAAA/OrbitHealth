<p align="center">
    <a href="https://linux.do" alt="LINUX DO">
        <img
            src="https://img.shields.io/badge/LINUX-DO-FFB003.svg?logo=data:image/svg%2bxml;base64,DQo8c3ZnIHhtbG5zPSJodHRwOi8vd3d3LnczLm9yZy8yMDAwL3N2ZyIgd2lkdGg9IjEwMCIgaGVpZ2h0PSIxMDAiPjxwYXRoIGQ9Ik00Ni44Mi0uMDU1aDYuMjVxMjMuOTY5IDIuMDYyIDM4IDIxLjQyNmM1LjI1OCA3LjY3NiA4LjIxNSAxNi4xNTYgOC44NzUgMjUuNDV2Ni4yNXEtMi4wNjQgMjMuOTY4LTIxLjQzIDM4LTExLjUxMiA3Ljg4NS0yNS40NDUgOC44NzRoLTYuMjVxLTIzLjk3LTIuMDY0LTM4LjAwNC0yMS40M1EuOTcxIDY3LjA1Ni0uMDU0IDUzLjE4di02LjQ3M0MxLjM2MiAzMC43ODEgOC41MDMgMTguMTQ4IDIxLjM3IDguODE3IDI5LjA0NyAzLjU2MiAzNy41MjcuNjA0IDQ2LjgyMS0uMDU2IiBzdHlsZT0ic3Ryb2tlOm5vbmU7ZmlsbC1ydWxlOmV2ZW5vZGQ7ZmlsbDojZWNlY2VjO2ZpbGwtb3BhY2l0eToxIi8+PHBhdGggZD0iTTQ3LjI2NiAyLjk1N3EyMi41My0uNjUgMzcuNzc3IDE1LjczOGE0OS43IDQ5LjcgMCAwIDEgNi44NjcgMTAuMTU3cS00MS45NjQuMjIyLTgzLjkzIDAgOS43NS0xOC42MTYgMzAuMDI0LTI0LjM4N2E2MSA2MSAwIDAgMSA5LjI2Mi0xLjUwOCIgc3R5bGU9InN0cm9rZTpub25lO2ZpbGwtcnVsZTpldmVub2RkO2ZpbGw6IzE5MTkxOTtmaWxsLW9wYWNpdHk6MSIvPjxwYXRoIGQ9Ik03Ljk4IDcwLjkyNmMyNy45NzctLjAzNSA1NS45NTQgMCA4My45My4xMTNRODMuNDI2IDg3LjQ3MyA2Ni4xMyA5NC4wODZxLTE4LjgxIDYuNTQ0LTM2LjgzMi0xLjg5OC0xNC4yMDMtNy4wOS0yMS4zMTctMjEuMjYyIiBzdHlsZT0ic3Ryb2tlOm5vbmU7ZmlsbC1ydWxlOmV2ZW5vZGQ7ZmlsbDojZjlhZjAwO2ZpbGwtb3BhY2l0eToxIi8+PC9zdmc+" />
    </a>
</p>

# xLeaptic

xLeaptic 是 Leaptic 戒指的非官方 Android 客户端。它通过低功耗蓝牙读取戒指中的健康记录，保存在本机，支持离线查看和按天导出。应用界面为中文，最低支持 Android 8.0（API 26）。Windows 和 macOS 客户端可把戒指手势映射为 PowerPoint、Keynote 等应用的快捷键。

本项目的戒指通信协议实现参考了 [ColorfulCSZ/leaptic-sync](https://github.com/ColorfulCSZ/leaptic-sync)。

## 连接和同步

1. 首次使用时，打开 **我的戒指 → 扫描附近戒指**，授予附近设备权限。列表用绿色突出上次使用的戒指、广播 Leaptic 服务的设备和名称疑似戒指的设备。其他蓝牙设备可展开查看。Android 8–11 扫描附近广播需要定位权限并打开系统定位。
2. 点选戒指，应用会检查它的 Leaptic 命令通道。首次连上后，应用会记住戒指，并在下次打开或从后台返回时尝试重连。手动断开后，自动重连会暂停。要读取数据，选择今天、最近 3 天或最近 7 天，点 **开始同步**。
3. 打开 **健康记录** 查看当天的心率曲线、HRV、睡眠、步数、血氧、压力和温度。点日期可切换日期，点有记录的指标可查看采样时刻和数值。跨午夜睡眠计入醒来日，睡眠时长扣除清醒分期。

要把戒指交给另一台设备，在 Android 的 **我的戒指** 页面点 **断开戒指连接**，再到目标设备连接。手机会记住这次选择，即使重新打开应用，后台采集和手机定时震动也会暂停连接这枚戒指。点 **重新连接戒指** 即可恢复，已有记录、手势配置和闹钟计划都会保留。

同步会校准戒指时间。不同固件可提供的指标取决于已开启的监测项目和戒指中的历史记录。某项读取失败时，设备页显示失败项目，已解码的记录会保存。日步数优先采用 15 分钟分段之和，缺少分段时使用戒指报告的当日总数。应用按戒指地址分别保存数据，离线时也可查看历史。

设备页的「让戒指震动」可用于查找戒指，也可以设置定时震动闹钟。

### 监测项目与频率

选择一个指标后可以单独修改开关和设备支持的采样间隔。「应用到戒指」只写入该指标，再读回核对。心率和血氧使用分钟，温度设置接口使用秒（2–120）；部分固件会返回「未报告间隔」。压力使用固件报告的最小值和当前间隔，时间单位尚未确认。HRV 协议只提供启停。分段步数和睡眠由戒指自行记录。

### 手势与动作

在 **我的戒指 → 手势与动作** 启用自定义手势。每枚戒指的上滑、下滑、单击、双击、三击和长按各有一个绑定。手势设置页用于预览识别结果。关闭预览或切到目标应用后，再做手势即可执行绑定的动作。停用自定义手势会尝试恢复戒指先前的触控模式。

- **打开指定应用** 从已安装的应用中选择。授予跨应用控制后，可在其他应用内用戒指打开所选应用。xLeaptic 在前台时也可直接执行此动作。
- **点按和滑屏** 支持按横向、纵向百分比点按，或固定向上、下、左、右滑。坐标从屏幕左上角起算，随当前屏幕方向换算。短视频通常向上滑到下一条，电子书的左右翻页方向以阅读器设置为准。
- **相机快门** 选择支持 Android 拍照入口的相机应用，按实际拍摄方向填写快门按钮的屏幕坐标百分比。先在所选相机打开拍照取景界面，再做绑定手势，戒指会点按该位置。更换相机布局或拍摄方向后需重新校准。
- 原有媒体控制、音量、手机响铃、戒指震动、同步今天及定向广播继续可选。

点 **开启跨应用控制**，在 Android 的辅助功能设置中开启 **xLeaptic Service**。它使用焦点窗口的包名和窗口位置选定触控目标。手机需亮屏且解锁，键盘、系统界面或覆盖目标的弹窗会阻止触控。已授权且启用手势的戒指在切换应用或关闭 xLeaptic 界面后保持同一条蓝牙连接。断开、超出范围或应用进程被系统结束后，请打开 xLeaptic 重新连接。关闭辅助功能会停用跨应用控制。

按照 Leaptic 官方 App 的使用说明，连续 5 分钟没有触控操作，戒指的智能触控会自动休眠。即使蓝牙仍然连接，也需要先双击戒指触控区唤醒，随后再做要识别的手势。

相邻点击间隔在 450 毫秒内时，xLeaptic 将它们合并，每一组只执行一次。要交给自动化应用处理，可选「通知自动化应用」，输入接收方包名。广播 action 为 `io.github.xleaptic.action.RING_GESTURE`，字符串参数 `gesture` 取值为 `SWIPE_UP`、`SWIPE_DOWN`、`SINGLE_TAP`、`DOUBLE_TAP`、`TRIPLE_TAP` 或 `LONG_PRESS`。

### 管理闹钟

打开 **我的戒指 → 管理闹钟** 后，应用优先读取戒指的内置闹钟，依次尝试按槽位读取和整表读取。在能读到闹钟的机型上，保存后会再次读取，核对设置。两种接口都无法提供闹钟数据时，页面会显示 **手机定时 · 戒指震动**。手机可设置一次性或按星期重复的闹钟，到点由 Android 唤醒 xLeaptic，连接对应戒指并发送震动指令。手机须保持开机、蓝牙开启，戒指须在连接范围内。Android 12 及以上需要开启系统「闹钟和提醒」，通知权限用于显示未送达提醒。

## 数据导出

| 目的地 | 导出内容 |
| --- | --- |
| Health Connect（Android 14+，系统需提供此服务） | 用户授权的心率、分段步数、血氧、睡眠及分期。使用稳定的记录 ID 更新同一记录。戒指的 HRV 按上游的 SDNN 口径保留在本地，Health Connect 的 HRV 接口使用 RMSSD。 |
| Intervals.icu | 使用个人 API key 手动上传所选日期的日步数、HRV SDNN、睡眠时长和有采样覆盖时的睡眠平均心率。上传前显示可用字段，仅更新所选账户当日的这些字段。API key 仅用于当次请求。 |

## 后台同步

连接自己的戒指后，打开 **我的戒指 → 后台同步设置**。后台采集、Health Connect 和 Intervals.icu 自动导出默认关闭。开启后台采集即可在本地保存，两个导出目的地可分别开启。采集和各目的地的最近结果显示在设备页。

- Android 约每小时从已经确认的戒指读取历史。戒指跨应用控制已保持连接时会复用该连接，否则后台任务尝试短连接。首次补拉近两天，后续根据最近一次完成时间补拉最多七天。已读到的部分数据也会保存。应用退出、普通进程结束和设备重启后，系统仍可安排任务。省电策略、后台限制、蓝牙状态和任务配额会影响执行时间。系统设置中的强行停止会暂停任务，重新打开应用后恢复安排。
- Health Connect 需要 Android 14 或更高版本和系统服务。首次开启可授予心率、分段步数、血氧和睡眠写入权限。撤销权限后，相应类型会保留待写入状态。两处导出独立重试，Intervals.icu 等待联网时，采集和 Health Connect 可以继续。
- 首次开启一个目的地时，应用补送近两天的本机记录，随后发送有更新的日记录。暂停自动导出时停止提交该目的地，恢复时会处理之前待发送的记录。
- 在后台同步设置中填写的 Intervals.icu API key 由 Android Keystore 加密保存在本机，可在同一界面更换或忘记。更换后，待发送记录会提交给新密钥所属账户。手动单日上传继续使用单独输入的一次性密钥。

也可以用 **开始同步** 或戒指的「同步今天」手势主动读取，并从健康记录页面手动导出。

## Windows 和 macOS 手势遥控

从 [GitHub Releases](https://github.com/uiharuayako/xleaptic/releases/latest) 下载桌面客户端。Windows x64 解压后运行 `xleaptic.exe`。macOS 14 及以上解压后将 `xLeaptic.app` 拖入「应用程序」，同一个包支持 Apple Silicon 和 Intel。Mac 版采用临时签名，尚未经过 Apple 公证；首次打开若被系统拦截，可在「系统设置 → 隐私与安全性」中确认打开。

1. **戒指直连**。在电脑点 **扫描戒指**。上次连接的戒指、广播 Leaptic 服务的设备和名称匹配的设备优先显示，其余设备默认折叠。Windows 还可以用 Android「我的戒指」里的完整蓝牙地址或末四位筛选。macOS 需要蓝牙权限，列表显示此 Mac 分配的设备 UUID，可用该 UUID 再次查找。切换设备时，先在当前桌面客户端点 **断开连接**，等到显示已断开，再到目标设备连接。从手机切到电脑时，先在 Android 的 **我的戒指** 中断开，然后在电脑扫描。若官方 App 也在占用戒指，需要在该 App 中释放连接。戒指休眠时可双击触控区唤醒后再扫。
2. **手机转发**。让 Android 保持戒指连接，在 **手势与动作** 启用自定义手势并关闭预览。电脑切到 **手机转发 → 开始接收**。在 Android 的 **我的戒指 → 转发手势到电脑** 输入电脑显示的局域网 IPv4 地址和本次 8 位配对码。按系统提示允许本地网络访问。手机切到其他应用时，需启用 Android 跨应用控制。结束时在 Android 点 **停止转发，恢复手机动作**，电脑点 **停止接收**。
3. **控制放映**。两种连接共用六个手势绑定。默认上滑为上一页（`PageUp`），下滑为下一页（`PageDown`）。每个手势可单独设置按键或组合键，留空即停用。Windows 可填 `Ctrl+Shift+A`，Mac 可填 `Cmd+Shift+A`。点 **保存快捷键**，把放映窗口切到前台。Mac 需在「系统设置 → 隐私与安全性 → 辅助功能」中允许 xLeaptic 发送按键。若戒指闲置后没有响应，先双击触控区唤醒。

如果 Windows 提示系统仍连着戒指，可点 **释放 Windows 输入连接**，按提示确认管理员权限，并在 45 秒内从手机或 Mac 连接。这个操作只临时暂停所选戒指的 Windows HID 输入，配对记录会保留。到时会自动恢复，也可以在客户端提前恢复。

快捷键保存在 Windows 的 `%LOCALAPPDATA%\xLeaptic\Windows\shortcuts.txt` 或 macOS 的 `~/Library/Application Support/xLeaptic/shortcuts.txt`。手机转发以明文传输配对码和手势，只适合可信局域网。每次开始接收会生成新码。连接失败时请确认手机和电脑在同一网络，并允许桌面客户端在本地网络接收 TCP 48190 连接。

## 构建

### Android

使用 JDK 17、Android SDK Platform 37.0 和 Build Tools 36.0.0。在 Android Studio 中打开项目根目录，或先设置 `ANDROID_HOME` 后从 PowerShell 运行以下命令。

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

APK 输出到 `app/build/outputs/apk/debug/app-debug.apk`。可直接安装到手机，或在启用 USB 调试后执行以下命令。

```powershell
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

`app/src/main/java/io/github/xleaptic/protocol` 包含命令编码、分页应答和历史数据解码。`ble` 包含 GATT 连接和串行命令队列。应用层使用 SQLite 按戒指、指标和采样时刻合并数据。

### Windows 和 macOS

两个桌面平台共用 Rust 和 [Native Shell](https://nsh.dev/)。安装 Rust 1.100.1。Windows x64 还需要 Visual Studio C++ 构建工具及 Windows SDK，Mac 需要 Xcode Command Line Tools。在仓库根目录执行：

```sh
cargo +1.100.1 test --locked --manifest-path desktop/Cargo.toml
cargo +1.100.1 build --release --locked --manifest-path desktop/Cargo.toml
```

Windows 可直接运行 `desktop/target/release/xleaptic.exe`。在 Mac 上把 arm64 和 x86_64 两份可执行文件作为参数传给 `bash desktop/package-macos.sh <版本> <arm64 文件> <x86_64 文件> <输出目录>`，可生成带图标和权限说明的通用应用压缩包。

## 自动发布

GitHub Actions 在拉取请求和每次推送到 `main` 时测试并构建 Android、Windows x64、macOS。macOS 在 Apple Silicon 和 Intel 上分别测试，合并为通用应用后再验证签名并启动。

发布时同步提高 `app/build.gradle` 的 `versionName` 和 `desktop/Cargo.toml` 的包版本，递增 Android 的 `versionCode` 并更新 `desktop/Cargo.lock`。推送到 `main` 后，所有平台构建成功才会创建 `vX.Y.Z` 标签，并在同一条 [GitHub Release](https://github.com/uiharuayako/xleaptic/releases) 中提供正式签名 APK、Windows 便携 ZIP 和 macOS 通用 ZIP。

首次启用时，在仓库的 **Settings → Secrets and variables → Actions** 中配置 `ANDROID_KEYSTORE_BASE64`（单个私钥的 PKCS#12 签名库文件的 Base64 内容）和 `ANDROID_KEYSTORE_PASSWORD`（签名库与私钥共用的密码）。后续版本沿用同一签名，已安装正式版的用户即可覆盖升级。

## 移植参考与验证

协议依据 ColorfulCSZ 的 iOS 客户端所描述的服务 UUID、命令字段和健康记录格式独立实现。所查版本没有随仓库提供许可证，本项目的 Android 源码、界面和图标独立编写。[上游参考提交](https://github.com/ColorfulCSZ/leaptic-sync/tree/a0ccb186bc1536e138dbe5eadd77a7161bcf2cfb)

JVM 测试覆盖命令与分包、校验、时间归属、闹钟、手势识别、监测设置及日汇总。在 Android API 37 模拟器上，虚拟 BLE 外设经两条 GATT 通道提供了 7 类指标、共 9 条合成样本。再次同步和重启应用后，数据库均为 9 条。系统 Health Connect 接受了心率、步数、血氧和睡眠共 4 条记录。

0.1.1 在一部 Android 17 真机上验证了与官方 App 同时连接。xLeaptic 能发现同一枚 Leaptic 戒指、建立 GATT 会话并读取电量。一次当日同步已保存心率、HRV、步数、血氧和温度记录。Intervals.icu 使用官方增量 wellness 上传方式，当前验证到上传前预览。[Intervals.icu 接口说明](https://forum.intervals.icu/t/intervals-icu-api-integration-cookbook/80090)

0.2.0 在同一枚戒指上识别了真实三击。独立调整并恢复心率、血氧和压力间隔后，其他项目的回读值均保持原值。

在 Leaptic Ring-5903（官方 App 显示固件为 `RT08LR_1.00.09_260730`）上，`0x3C` 能力回包中的 `supportAlarm` 位为 0。读取 8 个闹钟槽位均返回错误 `0xEE`。通过 `0x2C` 写入测试闹钟前后，整表读取都返回 `BC 2C 01 00 BF 40 00`，其载荷只有一个 `00`。协议中可编辑的空表载荷为 `01 00`。这次内置闹钟到点未震动，手机后台定时发送的震动已在同一枚戒指上验证。

若曾通过官方 Android App 给 RT08LR 升级，旧手机可能保留主控固件 `.bin`。官方 App 2.1.0 的下载目录可用 `adb shell ls -l /sdcard/Android/data/com.photonleap.leaptic/files/Download/FirmwareDownload/` 查看。保留原文件名和戒指型号有助于确认镜像适用范围。App 1.9.0 和 2.1.0 内置的 `RT08LR_TP_FILE_0x72E7_260729_01` 都是触控资源。

## 许可证

xLeaptic 采用 [Apache License 2.0](LICENSE)。
