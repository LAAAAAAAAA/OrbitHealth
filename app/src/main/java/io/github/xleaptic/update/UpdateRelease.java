package io.github.xleaptic.update;

import java.net.URI;
import java.util.Locale;
import org.json.JSONObject;

/**
 * Validated Android release metadata from Paperfly NAS Update Center.
 * Strictly validates schemaVersion, appId, channel, versionCode monotonicity,
 * same-origin artifact download URL, and SHA-256 digest format.
 */
public final class UpdateRelease {
    public static final String DEFAULT_ORIGIN = "http://192.168.5.53:8787";
    public static final String APP_ID = "orbit-health";
    public static final String CHANNEL = "stable";
    public static final long MAX_APK_BYTES = 128L * 1024 * 1024;

    public final long versionCode;
    public final long size;
    public final boolean mandatory;
    public final String version;
    public final String notes;
    public final String sha256;
    public final String publishedAt;
    public final String fileName;
    public final URI url;

    private UpdateRelease(long versionCode, String version, String notes, boolean mandatory,
                          String publishedAt, String fileName, URI url, long size, String sha256) {
        this.versionCode = versionCode;
        this.version = version;
        this.notes = notes;
        this.mandatory = mandatory;
        this.publishedAt = publishedAt;
        this.fileName = fileName;
        this.url = url;
        this.size = size;
        this.sha256 = sha256;
    }

    public static UpdateRelease parse(String body, URI origin, long currentVersionCode) throws Exception {
        JSONObject value = new JSONObject(body);
        require(integer(value, "schemaVersion") == 1, "更新清单版本不支持");
        require(APP_ID.equals(value.getString("appId")) && CHANNEL.equals(value.getString("channel")),
                "更新清单不属于星环健康");

        long code = integer(value, "versionCode");
        require(code > currentVersionCode && code <= Integer.MAX_VALUE, "更新版本必须高于当前版本");

        String version = value.getString("version").trim();
        require(!version.isEmpty() && version.length() <= 64, "更新版本名称无效");

        String notes = value.optString("notes", "").trim();
        require(notes.length() <= 16000, "更新说明过长");

        boolean mandatory = value.optBoolean("mandatory", false);
        String publishedAt = value.optString("publishedAt", "");

        JSONObject artifact = value.getJSONObject("artifact");
        require("android".equals(artifact.getString("platform"))
                        && "universal".equals(artifact.getString("arch"))
                        && "apk".equals(artifact.getString("kind")),
                "更新包平台或架构不匹配");
        String contentType = artifact.getString("contentType");
        require("application/vnd.android.package-archive".equals(contentType)
                        || "application/octet-stream".equals(contentType),
                "更新文件不是 Android APK");

        URI url = new URI(artifact.getString("url"));
        require(url.getHost() != null
                        && url.getHost().equalsIgnoreCase(origin.getHost())
                        && port(url) == port(origin)
                        && url.getScheme() != null
                        && url.getScheme().equalsIgnoreCase(origin.getScheme())
                        && url.getUserInfo() == null
                        && url.getFragment() == null
                        && url.getQuery() == null
                        && url.getPath() != null
                        && url.getPath().startsWith("/api/v1/artifacts/")
                        && url.normalize().equals(url),
                "更新包地址不属于当前更新中心");

        long size = integer(artifact, "size");
        require(size > 0 && size <= MAX_APK_BYTES, "更新包大小无效");

        String sha256 = artifact.getString("sha256").trim().toLowerCase(Locale.ROOT);
        require(sha256.matches("[0-9a-f]{64}"), "更新包校验信息无效");

        String name = artifact.optString("name", "OrbitHealth-" + version + ".apk");
        return new UpdateRelease(code, version, notes, mandatory, publishedAt, name, url, size, sha256);
    }

    /** Creates a validated release hosted as a public GitHub Release asset. */
    public static UpdateRelease github(long code, String version, String notes, String publishedAt,
                                       String fileName, URI url, long size, String sha256,
                                       long currentVersionCode) {
        require(code > currentVersionCode && code <= Integer.MAX_VALUE, "GitHub 更新版本必须高于当前版本");
        require(version != null && !version.trim().isEmpty() && version.length() <= 64, "GitHub 更新版本名称无效");
        require(url != null && "https".equalsIgnoreCase(url.getScheme())
                && "github.com".equalsIgnoreCase(url.getHost()) && url.getUserInfo() == null,
                "更新包必须来自 GitHub HTTPS 地址");
        require(size > 0 && size <= MAX_APK_BYTES, "更新包大小无效");
        require(sha256 != null && sha256.matches("(?i)[0-9a-f]{64}"), "更新包 SHA-256 无效");
        String safeNotes = notes == null ? "" : notes.trim();
        require(safeNotes.length() <= 16000, "更新说明过长");
        return new UpdateRelease(code, version.trim(), safeNotes, false, publishedAt,
                fileName, url, size, sha256.toLowerCase(Locale.ROOT));
    }

    public boolean matchesArchive(String archiveVersionName, long archiveVersionCode, long installedVersionCode) {
        return archiveVersionCode > installedVersionCode
                && archiveVersionCode == versionCode
                && version.equals(archiveVersionName);
    }

    public static URI normalizeOrigin(String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        if (trimmed.isEmpty()) trimmed = DEFAULT_ORIGIN;
        while (trimmed.endsWith("/")) trimmed = trimmed.substring(0, trimmed.length() - 1);
        URI uri = URI.create(trimmed);
        require(uri.getScheme() != null
                        && ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                        && uri.getHost() != null && !uri.getHost().isEmpty(),
                "更新中心地址必须为有效的 http/https 地址");
        return uri;
    }

    private static int port(URI url) {
        return url.getPort() >= 0 ? url.getPort() : ("https".equalsIgnoreCase(url.getScheme()) ? 443 : 80);
    }

    private static long integer(JSONObject value, String key) throws Exception {
        String raw = String.valueOf(value.get(key));
        require(raw.matches("[0-9]{1,12}"), "更新清单整数无效");
        return Long.parseLong(raw);
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new IllegalArgumentException(message);
    }
}
