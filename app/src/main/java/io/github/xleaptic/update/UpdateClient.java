package io.github.xleaptic.update;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.os.Build;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URI;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.Set;
import java.util.function.LongConsumer;

/**
 * Pure Java HTTP client for Paperfly NAS Update Center.
 * Checks /api/v1/apps/orbit-health/stable/latest, streams APK downloads with SHA-256 check,
 * and verifies package name, versionCode and signing certificate before installation.
 */
public final class UpdateClient implements UpdateChannelClient {
    private static final String PREFS = "orbit_update_prefs";

    private final Context context;
    private volatile boolean closed;
    private volatile HttpURLConnection active;

    public UpdateClient(Context context) {
        this.context = context.getApplicationContext();
    }

    public static final String SOURCE_GITHUB = "github", SOURCE_NAS = "nas";

    public static String source(Context context) {
        return prefs(context).getString("source", SOURCE_GITHUB);
    }
    public static boolean isGitHub(Context context) { return SOURCE_GITHUB.equals(source(context)); }
    public static void setSource(Context context, String source) {
        if (!SOURCE_GITHUB.equals(source) && !SOURCE_NAS.equals(source))
            throw new IllegalArgumentException("未知更新源");
        prefs(context).edit().putString("source", source).apply();
    }

    public static String serverOrigin(Context context) {
        return prefs(context).getString("origin", UpdateRelease.DEFAULT_ORIGIN);
    }

    public static void setServerOrigin(Context context, String origin) {
        URI normalized = UpdateRelease.normalizeOrigin(origin);
        prefs(context).edit().putString("origin", normalized.toString()).apply();
    }

    public static long lastCheckedAt(Context context) {
        return prefs(context).getLong("last_checked_at", 0L);
    }

    public static void markCheckedNow(Context context) {
        prefs(context).edit().putLong("last_checked_at", System.currentTimeMillis()).apply();
    }

    public static long installedVersionCode(Context context) {
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            if (Build.VERSION.SDK_INT >= 28) return info.getLongVersionCode();
            @SuppressWarnings("deprecation")
            long code = info.versionCode;
            return code;
        } catch (Exception e) {
            return 1L;
        }
    }

    public static String installedVersionName(Context context) {
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            return info.versionName == null ? "1.0.0" : info.versionName;
        } catch (Exception e) {
            return "1.0.0";
        }
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean isLocalNetworkHost(String host) {
        if (host == null) return false;
        String h = host.trim().toLowerCase(java.util.Locale.ROOT);
        if (h.equals("localhost") || h.endsWith(".local") || h.startsWith("127.") || h.startsWith("10.")
                || h.startsWith("192.168.")) return true;
        if (h.startsWith("172.")) {
            String[] parts = h.split("\\.");
            if (parts.length == 4) {
                try {
                    int second = Integer.parseInt(parts[1]);
                    return second >= 16 && second <= 31;
                } catch (NumberFormatException ignored) { }
            }
        }
        return false;
    }

    private HttpURLConnection open(URI url, String accept) throws Exception {
        if (closed) throw new IOException("更新操作已取消");
        HttpURLConnection conn = isLocalNetworkHost(url.getHost())
                ? (HttpURLConnection) url.toURL().openConnection(Proxy.NO_PROXY)
                : (HttpURLConnection) url.toURL().openConnection();
        active = conn;
        conn.setConnectTimeout(6000);
        conn.setReadTimeout(15000);
        conn.setInstanceFollowRedirects(false);
        conn.setUseCaches(false);
        conn.setRequestProperty("Accept", accept);
        conn.setRequestProperty("User-Agent", "OrbitHealth/" + installedVersionName(context));
        if (closed) {
            conn.disconnect();
            throw new IOException("更新操作已取消");
        }
        return conn;
    }

    /** Returns null when 204 No Content (already up to date or no published release). */
    public UpdateRelease check() throws Exception {
        URI origin = UpdateRelease.normalizeOrigin(serverOrigin(context));
        long currentCode = installedVersionCode(context);
        String currentName = installedVersionName(context);
        URI url = URI.create(origin + "/api/v1/apps/" + UpdateRelease.APP_ID + "/" + UpdateRelease.CHANNEL
                + "/latest?platform=android&arch=universal&currentVersionCode=" + currentCode
                + "&currentVersion=" + java.net.URLEncoder.encode(currentName, "UTF-8"));
        HttpURLConnection conn = open(url, "application/json");
        try {
            int status = conn.getResponseCode();
            if (status == 204) {
                markCheckedNow(context);
                return null;
            }
            if (status != 200) throw new IOException("NAS 更新中心暂不可用（HTTP " + status + "）");
            try (InputStream in = conn.getInputStream(); ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[4096];
                int count;
                long deadline = System.nanoTime() + 15_000_000_000L;
                while ((count = in.read(buffer)) != -1) {
                    if (closed || System.nanoTime() > deadline) throw new IOException("检查更新超时或已取消");
                    if (bytes.size() + count > 128 * 1024) throw new IOException("更新清单过大");
                    bytes.write(buffer, 0, count);
                }
                markCheckedNow(context);
                return UpdateRelease.parse(bytes.toString("UTF-8"), origin, currentCode);
            }
        } finally {
            disconnect(conn);
        }
    }

    public File download(UpdateRelease release, LongConsumer progress) throws Exception {
        File dir = new File(context.getCacheDir(), "updates");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("无法创建更新缓存目录");
        File partial = File.createTempFile("download-", ".apk", dir);
        HttpURLConnection conn = null;
        try {
            conn = open(release.url, "application/vnd.android.package-archive");
            int status = conn.getResponseCode();
            if (status != 200) throw new IOException("下载更新包失败（HTTP " + status + "）");
            long length = conn.getContentLengthLong();
            if (length >= 0 && length != release.size) throw new IOException("更新包大小与清单不一致");
            long deadline = System.nanoTime() + 180_000_000_000L;
            try (InputStream in = conn.getInputStream(); FileOutputStream out = new FileOutputStream(partial)) {
                UpdateIntegrity.copy(in, out, release.size, release.sha256,
                        () -> closed || System.nanoTime() > deadline, progress);
                out.getFD().sync();
            }
            verifyArchive(context, partial, release);
            File output = verifiedFile(context);
            if (output.exists()) output.delete();
            if (!partial.renameTo(output)) throw new IOException("无法保存已校验的更新包");
            return output;
        } finally {
            if (conn != null) disconnect(conn);
            if (partial.exists()) partial.delete();
        }
    }

    @SuppressWarnings("deprecation")
    static void verifyArchive(Context context, File apk, UpdateRelease release) throws Exception {
        PackageManager pm = context.getPackageManager();
        long installedCode = installedVersionCode(context);
        if (Build.VERSION.SDK_INT >= 28) {
            PackageInfo archive = pm.getPackageArchiveInfo(apk.getAbsolutePath(), PackageManager.GET_SIGNING_CERTIFICATES);
            PackageInfo installed = pm.getPackageInfo(context.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
            if (archive == null || !context.getPackageName().equals(archive.packageName)
                    || !release.matchesArchive(archive.versionName, archive.getLongVersionCode(), installedCode)) {
                throw new IOException("更新包的应用 ID 或版本号与清单不匹配");
            }
            SigningInfo oldSig = installed.signingInfo, nextSig = archive.signingInfo;
            if (oldSig == null || nextSig == null) throw new IOException("无法核对应用签名");
            Set<String> current = signers(nextSig.getApkContentsSigners());
            Set<String> history = signers(nextSig.getSigningCertificateHistory());
            if (history.isEmpty()) history = current;
            if (!UpdateIntegrity.compatibleSigners(oldSig.hasMultipleSigners(),
                    signers(oldSig.getApkContentsSigners()), nextSig.hasMultipleSigners(), current, history)) {
                throw new IOException("更新包签名与当前安装版本不一致");
            }
            if (archive.applicationInfo != null && archive.applicationInfo.minSdkVersion > Build.VERSION.SDK_INT) {
                throw new IOException("此更新需要更高的 Android 系统版本");
            }
        } else {
            PackageInfo archive = pm.getPackageArchiveInfo(apk.getAbsolutePath(), PackageManager.GET_SIGNATURES);
            PackageInfo installed = pm.getPackageInfo(context.getPackageName(), PackageManager.GET_SIGNATURES);
            if (archive == null || !context.getPackageName().equals(archive.packageName)
                    || !release.matchesArchive(archive.versionName, archive.versionCode, installedCode)) {
                throw new IOException("更新包的应用 ID 或版本号与清单不匹配");
            }
            Set<String> oldSigs = signers(installed.signatures);
            Set<String> newSigs = signers(archive.signatures);
            if (oldSigs.isEmpty() || !oldSigs.equals(newSigs)) {
                throw new IOException("更新包签名与当前安装版本不一致");
            }
        }
    }

    private static Set<String> signers(Signature[] signatures) throws Exception {
        Set<String> result = new HashSet<>();
        if (signatures != null) {
            for (Signature s : signatures) {
                result.add(UpdateIntegrity.hex(MessageDigest.getInstance("SHA-256").digest(s.toByteArray())));
            }
        }
        return result;
    }

    private void disconnect(HttpURLConnection conn) {
        conn.disconnect();
        if (active == conn) active = null;
    }

    public static File verifiedFile(Context context) {
        return new File(context.getCacheDir(), "updates/verified.apk");
    }

    @Override public void close() {
        closed = true;
        HttpURLConnection conn = active;
        if (conn != null) conn.disconnect();
    }
}
