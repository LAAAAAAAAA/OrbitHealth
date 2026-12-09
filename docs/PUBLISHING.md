# GitHub 与版本发布

## 第一次发布到自己的 GitHub

当前仓库的 `origin` 可能仍指向上游 xLeaptic。先保留上游地址，再添加自己的空仓库；不要把占位符原样执行。

```bash
git remote rename origin upstream
git remote add origin https://github.com/<你的用户名>/OrbitHealth.git
```

检查待提交内容：

```bash
git status --short
git diff --check
git diff --cached
./gradlew testDebugUnitTest lintDebug assembleDebug
```

提交并推送：

```bash
git add .
git commit -m "Release Orbit Health 1.0.0"
git push -u origin main
```

如果这是现有仓库的新代码而不是首次导入，请先确认分支和历史，避免强制推送。

## 发布检查

- README、隐私说明和许可证链接有效。
- `git status` 中没有 `.local/`、`local.properties`、APK、数据库或 `.DS_Store`。
- 搜索源码和暂存 diff，不存在真实 API Key、签名文件、个人健康数据或 MAC 地址。
- 所有 JVM 测试、Lint 和 APK 构建通过。
- 在真实设备上完成核心功能验收，再创建 Release。

## 版本号

在 `app/build.gradle` 中同时更新：

- `versionName`：面向用户的语义化版本，例如 `1.1.0`。
- `versionCode`：单调递增的整数，每次发布至少加 1。

正式发布应使用自己的签名 keystore 构建 Release APK/AAB。签名文件和密码只放在本机或 GitHub Actions Secrets，不进入 Git。

## GitHub Actions

当前工作流只做 Android 测试、Lint 和 Debug APK 构建，并上传临时构建产物；不会自动创建公开 Release，也不会自动上传健康数据。正式签名发布流程应在准备好签名 Secrets 后单独配置。

## GitHub Releases 应用内更新

Orbit Health 默认读取公开仓库 `LAAAAAAAAA/OrbitHealth` 的最新正式 Release，不需要在 App 中配置 GitHub Token。Draft、Pre-release 和旧版本不会作为稳定更新提供。

每个 Release 必须上传两个同名资源，以 `2.0.6 (8)` 为例：

```text
OrbitHealth-2.0.6-8.apk
OrbitHealth-2.0.6-8.apk.sha256
```

文件名中的 `2.0.6` 和 `8` 必须与 APK 内部的 `versionName`、`versionCode` 完全一致，并且 `versionCode` 必须高于用户当前版本。生成校验文件：

```bash
shasum -a 256 OrbitHealth-2.0.6-8.apk > OrbitHealth-2.0.6-8.apk.sha256
```

创建 Tag `v2.0.6`，发布正式 Release 并上传上述两个文件。Release 正文会显示为 App 内的更新说明。不要只上传 `app-debug.apk` 或省略 `.sha256`，更新客户端会拒绝不完整的发布。

下载后 App 仍会核对包名 `app.orbithealth`、APK 内部版本、SHA-256 和签名证书。所有更新必须使用与用户现有安装兼容的签名；签名不匹配时不要卸载旧版，否则会丢失本地健康数据。

GitHub Actions 的临时 Debug Artifact 使用构建机器的签名，不应作为现有测试用户的覆盖更新包。正式自动化发布前，需要单独规划固定的 Release 签名 Secrets 和旧版本迁移。
