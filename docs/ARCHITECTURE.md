# 架构与数据流

## Android 模块

项目当前只有一个 Android Gradle 模块：`:app`。源码使用 Java 17，最低 API 26，目标 API 36。

| 目录 / 类 | 职责 |
| --- | --- |
| `MainActivity` | 权限、主导航、子页面与系统回调 |
| `Dashboard`、`MetricDetail` | 健康摘要、指标统计和趋势图 |
| `Activity*`、`Workout*` | 活动三环、目标和运动记录 |
| `Measurement*` | 即时测量与进度展示 |
| `ble/` | 蓝牙 GATT 会话、发现与串行请求 |
| `protocol/` | 戒指命令编码、分包应答、历史样本和手势 |
| `RingStore`、`DayLog` | 戒指样本持久化和单日聚合 |
| `scale/ScaleClient`、`ScaleParser` | 体脂秤 BLE 扫描与 `0x181B` 广播解析 |
| `ScalePanel`、`BodyStore`、`BodyPanel` | 称重状态、身体成分存储和图表 |
| `AssistantClient / Panel / Store / Preview` | 模型配置、网络请求、报告和中文数据预览 |
| `SecretVault` | 基于 Android Keystore 的 API Key 加密 |
| `FusionReport` | 不含设备标识的单日和周期 JSON 快照 |
| `alarm/` | 系统下一闹钟读取与戒指提醒 |

## 戒指数据流

```text
BLE GATT → protocol 解码 → RingStore(SQLite) → DayLog 聚合
         → 健康图表 / 运动报告 / FusionReport
```

同步和数据库写入使用后台执行器；界面回调回到主线程。运动心率在运动记录中单独展示，日常心率统计会排除已记录的运动时段。

## 体脂秤数据流

```text
BLE 0x181B 广播 → ScaleParser → ScalePanel 状态机
               → 稳定体重 + 有效阻抗 → BodyStore(SQLite)
               → BMI / 身体成分估算 → 趋势图 / FusionReport
```

只有稳定体重而没有阻抗时继续扫描，不提前结束本次称重。身体成分估算依赖用户资料，缺失指标保持为空。

## AI 数据流

```text
所选日期 + 日/周/月范围
  → 读取戒指与身体成分记录
  → FusionReport 脱敏快照
  → 中文预览与发送确认
  → 用户配置的 HTTPS 模型接口
  → 本地保存报告
```

日视图使用 `orbit.health/v1`；周和月视图使用 `orbit.health/v2`。周为最近 7 天，月为最近 30 天，并保留每条记录自己的日期和缺失标记。

## 桌面目录

`desktop/` 是上游 xLeaptic 的 Rust 桌面端参考代码，不在 `settings.gradle` 的 Android 构建中，也不由当前 GitHub Actions 发布。
