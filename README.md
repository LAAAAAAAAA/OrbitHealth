<div align="center">

![星环健康 Orbit Health：戒指、体脂秤、运动与 AI 健康助手](docs/images/orbit-health-hero.png)

**让戒指、体脂秤和运动记录，在同一个清晰、私密的健康空间里协同工作。**

[![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)](https://developer.android.com/)
[![Version](https://img.shields.io/badge/version-2.0.6-5BE9DD)](https://github.com/LAAAAAAAAA/OrbitHealth/releases)
[![License](https://img.shields.io/badge/license-Apache--2.0-blue)](LICENSE)

**[下载最新版](https://github.com/LAAAAAAAAA/OrbitHealth/releases/latest) · [快速开始](#快速使用) · [隐私说明](PRIVACY.md)**

</div>

## 你的健康数据，不该散落在不同 App 里

Orbit Health（星环健康）是一款**本地优先的 Android 健康数据客户端**：连接兼容智能戒指与小米体脂秤 2，把日常体征、睡眠、运动和身体成分整合为可读的趋势，并在你明确确认后，交给自己配置的 AI 模型进行分析。

无需注册账号，不依赖厂商云同步。健康记录默认保存在手机本机；是否发送给 AI、发送哪一段时间的数据，都由你决定。

> 基于 Apache-2.0 许可的 [xLeaptic v0.3.1](https://github.com/uiharuayako/xleaptic) 开发。不是 Leaptic、小米或 Apple 的官方应用；不同戒指固件的兼容性需要实际验证。

## 一套完整、连贯的健康体验

| 日常监测 | 运动与目标 | 身体成分 | AI 健康助手 |
|---|---|---|---|
| 心率、HRV、血氧、温度、压力、步数与睡眠分期 | 活动三环、月度日历、六项运动、连续心率与独立运动战报 | 体重、阻抗、BMI 与多项身体成分趋势 | 当天 / 近 7 天 / 近 30 天数据，支持带着自己的问题生成报告 |
| 自动同步与 40 秒即时测量 | MET 活动热量估算、异常心率过滤与平滑曲线 | 小米体脂秤 2 广播接收，无需系统配对 | 多模型配置、发送前数据预览、API Key 本地加密 |

## 界面与交互

<img align="right" src="docs/images/app-home.png" width="270" alt="Orbit Health 健康首页：活动三环与健康指标">

### 一眼看到今天的节奏

- **Apple Fitness 风格活动三环**：步数、活动热量与锻炼目标清晰呈现。
- **从卡片自然展开的详情**：日 / 周 / 月趋势、运动心率和睡眠分期各有专属图表。
- **科学的运动估算**：六项运动使用一般强度 MET；三环热量排除静息代谢并校正健走 / 跑步的重复步数。
- **更稳定的心率展示**：过滤异常读数，运动曲线采用中位数与短时平滑；断连期间不跨空白连线。
- **克制的提醒方式**：戒指短震动、运动倒计时、系统下一闹钟同步和可配置手势。

<br clear="right" />

## 下载与更新

### GitHub Releases · 公网更新

从 **[Releases](https://github.com/LAAAAAAAAA/OrbitHealth/releases/latest)** 下载最新版 APK，直接覆盖安装即可。进入 App 的 **设备 → 软件更新**，默认通过 GitHub 检查后续版本，无需 GitHub Token。

**从 2.0.4 或更早版本升级的用户，需要先手动覆盖安装 2.0.5 一次**；该版本开始才支持 GitHub 应用内更新。

更新包会经过 **SHA-256、包名、版本号和签名证书**校验。只要保持相同签名并直接覆盖安装，现有健康记录和设置就会保留；请勿先卸载旧版。

### Paperfly NAS · 局域网备用

仍可在“软件更新 → NAS 备用”中使用私有更新中心，适合同一局域网内的测试设备。

## 环境要求

- Android 8.0（API 26）或更高版本，支持 Bluetooth Low Energy。
- 兼容 Leaptic / COLMI 协议的戒指；当前适配小米体脂秤 2。
- AI 分析需要网络和用户自己的兼容 API 服务；其他核心记录功能不依赖 AI 服务。

## 构建

要求 **JDK 17+** 和 **Android SDK 36**。使用 Android Studio 打开项目，或配置 `ANDROID_HOME` 后执行：

```bash
./gradlew testDebugUnitTest lintDebug assembleDebug
```

Debug APK 输出：

```text
app/build/outputs/apk/debug/app-debug.apk
```

安装到已开启 USB 调试的设备：

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

应用 ID 为 `app.orbithealth`，目标 API 为 36。

## 快速使用

1. 打开「设备」，授予蓝牙权限，扫描并连接戒指。
2. 在设备设置中同步历史数据；健康页的同步按钮只同步当天。
3. 在「体脂」右上角「＋」中填写身高、出生日期和生理性别。
4. 在「设备 → 小米体脂秤 2」开始接收，赤脚站上秤并保持不动，直到体重和阻抗均接收完成。
5. 在「体脂 → 健康助手 → 模型设置」添加模型。生成报告前先点「查看数据」检查范围，再确认发送。
6. 选择「日 / 周 / 月」分别分析当天、截至所选日期的最近 7 天或最近 30 天。

## 本地优先，隐私可控

- 健康数据默认仅存储在本机，应用关闭 Android 云备份。
- API Key 使用 Android Keystore 加密；AI 快照不包含设备名称、MAC 地址或 API Key。
- 只有用户确认后，所选周期的数据才会发送到其配置的 HTTPS 服务。
- 发布前不会将密钥、签名文件或真实健康数据提交到仓库。
- 详见 [PRIVACY.md](PRIVACY.md) 和 [SECURITY.md](SECURITY.md)。

## 项目结构与文档

```text
app/src/main/java/io/github/xleaptic/
├── MainActivity.java          # 页面、导航与权限入口
├── Dashboard.java             # 健康首页与指标整理
├── BodyPanel.java             # 身体成分、资料与趋势
├── Assistant*.java            # 模型配置、请求、预览与报告
├── RingStore.java             # 戒指 SQLite 数据存储
├── BodyStore.java             # 身体成分 SQLite 数据存储
├── ble/                       # GATT 连接与串行命令队列
├── protocol/                  # 戒指协议、历史记录与测量控制
├── scale/                     # 体脂秤扫描与广播解析
└── update/                    # GitHub / NAS 更新与安全校验
```

- [架构与数据流](docs/ARCHITECTURE.md)
- [测试与硬件验收](docs/TESTING.md)
- [GitHub 与版本发布](docs/PUBLISHING.md)

`desktop/` 保留上游桌面端参考代码，不属于当前 Android App 的构建与发布目标。

## 许可证与免责声明

代码采用 [Apache License 2.0](LICENSE)，第三方来源与修改说明见 [NOTICE](NOTICE)。

本项目仅用于个人健康记录与趋势参考，不构成医疗诊断、治疗建议或紧急医疗服务。身体成分、距离和热量等部分指标为估算值；持续异常或身体不适时请咨询专业医务人员。
