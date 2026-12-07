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
