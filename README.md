# xleaptic

xleaptic 是 Leaptic 戒指的非官方 Android 客户端。它通过低功耗蓝牙读取戒指中的健康记录，保存在本机，支持离线查看和按天导出。应用界面为中文，最低支持 Android 8.0（API 26）。

本项目的戒指通信协议实现参考了 [ColorfulCSZ/leaptic-sync](https://github.com/ColorfulCSZ/leaptic-sync)。

## 连接和同步

1. 打开 **我的戒指 → 扫描附近戒指**，授予附近设备权限。列表会优先列出系统已连接和已配对的戒指。如果官方 App 已经连上戒指，可以直接选择标有「系统已连接」的那一项。Android 8–11 扫描附近广播需要定位权限并打开系统定位。
2. 按名称和地址选择自己的戒指。显示「戒指已连接」后选择今天、最近 3 天或最近 7 天，点 **开始同步**。列表也可能包含其他 BLE 设备，连接时会检查 Leaptic 服务。
3. 打开 **健康记录** 查看当天的心率曲线、HRV、睡眠、步数、血氧、压力和温度。点日期可切换日期，点有记录的指标可查看采样时刻和数值。跨午夜睡眠计入醒来日，睡眠时长扣除清醒分期。

同步会校准戒指时间。不同固件可提供的指标取决于已开启的监测项目和戒指中的历史记录。某项读取失败时，设备页显示失败项目，已解码的记录会保存。日步数优先采用 15 分钟分段之和，缺少分段时使用戒指报告的当日总数。应用按戒指地址分别保存数据，重新打开后可查看历史或连接上次使用的戒指。

设备页还支持设置监测项目和心率采样间隔、查找戒指（震动）、读取和编辑闹钟，以及手动发送最长 66 个 UTF-8 字节的文字提醒。设置在点击「应用到戒指」时下发。闹钟的星期排列沿用参考项目的周一至周日约定，实际提醒时间与星期需用对应型号核对。

## 数据导出

| 目的地 | 导出内容 |
| --- | --- |
| Health Connect（Android 14+，系统需提供此服务） | 用户授权的心率、分段步数、血氧、睡眠及分期。使用稳定的记录 ID 更新同一记录。戒指的 HRV 按上游的 SDNN 口径保留在本地，Health Connect 的 HRV 接口使用 RMSSD。 |
| Intervals.icu | 使用个人 API key 手动上传所选日期的日步数、HRV SDNN、睡眠时长和有采样覆盖时的睡眠平均心率。上传前显示可用字段，仅更新所选账户当日的这些字段。API key 仅用于当次请求。 |

## 后台同步

连接自己的戒指后，打开 **我的戒指 → 后台同步设置**。后台采集、Health Connect 和 Intervals.icu 自动导出默认关闭。开启后台采集即可在本地保存，两个导出目的地可分别开启。采集和各目的地的最近结果显示在设备页。

- Android 约每小时安排一次短连接，从已经确认的戒指地址读取历史。首次补拉近两天，后续根据最近一次完成时间补拉最多七天。已读到的部分数据也会保存。应用退出、普通进程结束和设备重启后，系统仍可安排任务。省电策略、后台限制、蓝牙状态和任务配额会影响执行时间。系统设置中的强行停止会暂停任务，重新打开应用后恢复安排。
- Health Connect 需要 Android 14 或更高版本和系统服务。首次开启可授予心率、分段步数、血氧和睡眠写入权限。撤销权限后，相应类型会保留待写入状态。两处导出独立重试，Intervals.icu 等待联网时，采集和 Health Connect 可以继续。
- 首次开启一个目的地时，应用补送近两天的本机记录，随后发送有更新的日记录。暂停自动导出时停止提交该目的地，恢复时会处理之前待发送的记录。
- 在后台同步设置中填写的 Intervals.icu API key 由 Android Keystore 加密保存在本机，可在同一界面更换或忘记。更换后，待发送记录会提交给新密钥所属账户。手动单日上传继续使用单独输入的一次性密钥。

后台任务直接连接已知地址，范围内的戒指可以持续按周期同步。iOS 版的到场即时蓝牙唤醒、来电转发和相机遥控暂未移植。

## 构建

使用 JDK 17、Android SDK Platform 37.0 和 Build Tools 36.0.0。在 Android Studio 中打开项目根目录，或先设置 `ANDROID_HOME` 后从 PowerShell 运行以下命令。

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

APK 输出到 `app/build/outputs/apk/debug/app-debug.apk`。可直接安装到手机，或在启用 USB 调试后执行以下命令。

```powershell
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

`app/src/main/java/io/github/xleaptic/protocol` 包含命令编码、分页应答和历史数据解码。`ble` 包含 GATT 连接和串行命令队列。应用层使用 SQLite 按戒指、指标和采样时刻合并数据。

## 自动发布

在 `app/build.gradle` 中提高 `versionName`（主版本.次版本.修订号）并递增 `versionCode`，推送到 `main` 后，GitHub Actions 会运行单元测试、构建并验证签名 APK。以 `0.1.1` 为例，成功后会自动创建标签 `v0.1.1`，并将 `xleaptic-0.1.1.apk` 附到对应的 [GitHub Release](https://github.com/uiharuayako/xleaptic/releases)。

首次启用时，在仓库的 **Settings → Secrets and variables → Actions** 中配置 `ANDROID_KEYSTORE_BASE64`（单个私钥的 PKCS#12 签名库文件的 Base64 内容）和 `ANDROID_KEYSTORE_PASSWORD`（签名库与私钥共用的密码）。后续版本沿用同一签名，已安装正式版的用户即可覆盖升级。

## 移植参考与验证

协议依据 ColorfulCSZ 的 iOS 客户端所描述的服务 UUID、命令字段和健康记录格式独立实现。所查版本没有随仓库提供许可证，本项目的 Android 源码、界面和图标独立编写。[上游参考提交](https://github.com/ColorfulCSZ/leaptic-sync/tree/a0ccb186bc1536e138dbe5eadd77a7161bcf2cfb)

15 项 JVM 测试覆盖命令与分包、校验、时间归属、闹钟、文字推送及日汇总。在 Android API 37 模拟器上，虚拟 BLE 外设经两条 GATT 通道提供了 7 类指标、共 9 条合成样本。再次同步和重启应用后，数据库均为 9 条。系统 Health Connect 接受了心率、步数、血氧和睡眠共 4 条记录。

0.1.1 已在一部 Android 17 真机上验证：官方 App 保持连接时，xleaptic 可发现同一枚 Leaptic 戒指、建立 GATT 会话并读取电量。一次当日同步已保存心率、HRV、步数、血氧和温度记录。其他型号和固件、实际震动效果仍需实测。Intervals.icu 使用官方增量 wellness 上传方式，当前验证到上传前预览。[Intervals.icu 接口说明](https://forum.intervals.icu/t/intervals-icu-api-integration-cookbook/80090)

## 许可证

xleaptic 采用 [Apache License 2.0](LICENSE)。
