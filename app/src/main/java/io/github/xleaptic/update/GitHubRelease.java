package io.github.xleaptic.update;

import java.net.URI;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/** Pure parser for a GitHub latest-release payload and its versioned APK/checksum assets. */
final class GitHubRelease {
    private static final Pattern APK_NAME = Pattern.compile("OrbitHealth-(.+)-([0-9]+)\\.apk");
    private GitHubRelease() { }

    static Selection select(String body, long currentVersionCode) throws Exception {
        JSONObject root = new JSONObject(body);
        JSONArray assets = root.getJSONArray("assets");
        JSONObject apk = null;
        Matcher matched = null;
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.getJSONObject(i);
            Matcher matcher = APK_NAME.matcher(asset.getString("name"));
            if (matcher.matches()) { apk = asset; matched = matcher; break; }
        }
        if (apk == null) throw new IllegalArgumentException(
                "最新 Release 缺少 OrbitHealth-版本号-构建号.apk");
        long code;
        try { code = Long.parseLong(matched.group(2)); }
        catch (NumberFormatException e) { throw new IllegalArgumentException("GitHub APK 构建号无效"); }
        if (code <= currentVersionCode) return null;
        String checksumName = apk.getString("name") + ".sha256";
        JSONObject checksum = null;
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.getJSONObject(i);
            if (checksumName.equals(asset.getString("name"))) { checksum = asset; break; }
        }
        if (checksum == null) throw new IllegalArgumentException("最新 Release 缺少 APK 的 .sha256 校验文件");
        return new Selection(matched.group(1), code, root.optString("body", ""),
                root.optString("publishedAt", ""), apk.getString("name"),
                httpsGithubUrl(apk.getString("browser_download_url")),
                httpsGithubUrl(checksum.getString("browser_download_url")), apk.getLong("size"));
    }

    static String parseSha256(String text) {
        if (text == null) throw new IllegalArgumentException("SHA-256 文件为空");
        Matcher matcher = Pattern.compile("(?i)(?<![0-9a-f])[0-9a-f]{64}(?![0-9a-f])").matcher(text);
        if (!matcher.find()) throw new IllegalArgumentException("SHA-256 文件格式无效");
        return matcher.group().toLowerCase(Locale.ROOT);
    }

    private static URI httpsGithubUrl(String raw) {
        URI url = URI.create(raw);
        if (!"https".equalsIgnoreCase(url.getScheme()) || !"github.com".equalsIgnoreCase(url.getHost())
                || url.getUserInfo() != null) throw new IllegalArgumentException("GitHub 更新文件地址无效");
        return url;
    }

    static final class Selection {
        final String version, notes, publishedAt, fileName;
        final long code, size;
        final URI apkUrl, checksumUrl;
        Selection(String version, long code, String notes, String publishedAt, String fileName,
                  URI apkUrl, URI checksumUrl, long size) {
            this.version = version; this.code = code; this.notes = notes;
            this.publishedAt = publishedAt; this.fileName = fileName;
            this.apkUrl = apkUrl; this.checksumUrl = checksumUrl; this.size = size;
        }
        UpdateRelease toRelease(String sha256, long currentVersionCode) {
            return UpdateRelease.github(code, version, notes, publishedAt, fileName, apkUrl, size,
                    sha256, currentVersionCode);
        }
    }
}
