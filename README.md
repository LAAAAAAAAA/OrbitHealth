# 星环健康 · Orbit Health

一款独立的 Android 健康数据客户端，将兼容戒指与小米体脂秤 2 的记录保存在本机，并在用户明确确认后交给自行配置的 AI 模型分析。

> 本项目基于 Apache-2.0 许可的 [xLeaptic v0.3.1](https://github.com/uiharuayako/xleaptic) 开发，不是 Leaptic、小米或 Apple 的官方应用。不同戒指固件的兼容性需要实际验证。

## 功能

- **戒指数据**：蓝牙连接、电量、定时同步；心率、HRV、血氧、温度、压力、步数和睡眠分期。
- **健康首页**：每日活动三环、月度活动日历、目标设置、趋势图，以及从卡片位置展开的详情动画。
- **运动记录**：运动前确认与倒计时、运动中心率采集、独立运动心率曲线；不足 5 分钟不保存。
- **即时测量**：心率、血氧和温度采样进度与结果展示。
- **手势与提醒**：可配置戒指手势、短震动反馈和系统下一闹钟同步。
- **小米体脂秤 2**：无需系统配对，通过 `0x181B` 广播接收体重和阻抗；同次称重等待两项数据齐全后再保存。
- **身体成分**：按真实测量时间记录，BMI 自动计算；资料完整时估算体脂率、肌肉量、水分率、内脏脂肪等级和基础代谢。
- **AI 健康助手**：支持多个 OpenAI Chat Completions / Responses API 配置；可分析当天、最近 7 天或最近 30 天的数据，并将用户问题一并发送。
- **本地优先**：SQLite 保存健康记录；API Key 使用 Android Keystore 加密；发送前可查看中文数据预览。

## 环境要求

- Android 8.0（API 26）或更高版本。
- 支持 Bluetooth Low Energy 的 Android 手机。
- 兼容的 Leaptic / COLMI 协议戒指；小米体脂秤 2 为当前适配的体脂秤型号。
- AI 分析需要网络及用户自己的兼容 API 服务；其他核心记录功能不依赖 AI 服务。

## 构建

要求 **JDK 17+** 和 **Android SDK 36**。在 Android Studio 中打开项目根目录，或配置 `ANDROID_HOME` 后执行：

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

## 项目结构

```text
app/src/main/java/io/github/xleaptic/
├── MainActivity.java          # 页面、导航与权限入口
├── Dashboard.java             # 健康首页与指标整理
├── BodyPanel.java             # 身体成分、资料与趋势
├── ScalePanel.java            # 体脂秤称重流程
├── Assistant*.java            # 模型配置、请求、预览与报告
├── FusionReport.java          # 脱敏单日 / 周期健康快照
├── RingStore.java             # 戒指 SQLite 数据存储
├── BodyStore.java             # 身体成分 SQLite 数据存储
├── ble/                       # GATT 连接与串行命令队列
├── protocol/                  # 戒指协议、历史记录与测量控制
├── scale/                     # 体脂秤扫描与广播解析
└── alarm/                     # 系统闹钟与戒指提醒
```

更多说明见[架构文档](docs/ARCHITECTURE.md)。`desktop/` 保留上游桌面端参考代码，不属于当前 Android App 的构建与发布目标。

## 隐私与安全

- 健康数据默认仅存储在本机，应用关闭 Android 云备份。
- AI 快照不包含设备名称、MAC 地址或 API Key，但健康数据本身仍属于敏感信息。
- 只有用户确认后，数据才会发送到其配置的 HTTPS 服务。
- 发布构建前请检查密钥、签名文件和真实健康数据，不要提交到仓库。
- 详见 [PRIVACY.md](PRIVACY.md) 和 [SECURITY.md](SECURITY.md)。

## 文档

- [架构与数据流](docs/ARCHITECTURE.md)
- [测试与硬件验收](docs/TESTING.md)
- [GitHub 与版本发布](docs/PUBLISHING.md)

## 许可证与免责声明

代码采用 [Apache License 2.0](LICENSE)，第三方来源与修改说明见 [NOTICE](NOTICE)。

本项目仅用于个人健康记录与趋势参考，不构成医疗诊断、治疗建议或紧急医疗服务。身体成分和距离、热量等部分指标为估算值；持续异常或身体不适时请咨询专业医务人员。
