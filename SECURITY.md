# 安全说明

## 不要公开敏感信息

请勿在 Issue、Pull Request 或日志中提交：

- API Key、签名私钥、keystore 密码；
- 完整健康数据导出、可识别的身体测量记录；
- 真实设备 MAC 地址或个人账号信息。

复现问题时，请使用合成数据，并对设备标识和接口凭据打码。

## 报告漏洞

如果仓库托管在 GitHub，请优先使用 **Security → Report a vulnerability** 私下报告。不要在公开 Issue 中披露尚未修复的敏感漏洞。

## 本地密钥

AI API Key 由 Android Keystore 加密。开发者自己的签名文件和 `local.properties` 已被 `.gitignore` 排除；发布前仍应检查待提交文件和 Git 历史。
