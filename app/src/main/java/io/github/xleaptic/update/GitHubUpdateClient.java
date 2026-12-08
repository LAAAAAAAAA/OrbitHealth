package io.github.xleaptic.update;

import android.content.Context;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.function.LongConsumer;

/** Public, token-free GitHub Releases update channel with checksum and APK signature verification. */
public final class GitHubUpdateClient implements UpdateChannelClient {
    public static final String REPOSITORY = "LAAAAAAAAA/OrbitHealth";
    public static final String RELEASES_URL = "https://github.com/" + REPOSITORY + "/releases";
    private static final URI LATEST = URI.create(
            "https://api.github.com/repos/" + REPOSITORY + "/releases/latest");

    private final Context context;
    private volatile boolean closed;
    private volatile HttpURLConnection active;

    public GitHubUpdateClient(Context context) { this.context = context.getApplicationContext(); }

    @Override public UpdateRelease check() throws Exception {
        long current = UpdateClient.installedVersionCode(context);
        GitHubRelease.Selection selected = GitHubRelease.select(
                requestText(LATEST, "application/vnd.github+json", 2 * 1024 * 1024), current);
        if (selected == null) {
            UpdateClient.markCheckedNow(context);
            return null;
        }
        String sha = GitHubRelease.parseSha256(requestText(selected.checksumUrl,
                "text/plain, application/octet-stream", 4096));
        UpdateClient.markCheckedNow(context);
        return selected.toRelease(sha, current);
    }

    private String requestText(URI url, String accept, int limit) throws Exception {
        HttpURLConnection conn = null;
        try {
            conn = open(url, accept);
            int status = conn.getResponseCode();
            if (status == 404) throw new IOException("GitHub 尚未发布正式 Release");
            if (status == 403) throw new IOException("GitHub API 访问受限，请稍后重试");
            if (status != 200) throw new IOException("GitHub 检查更新失败（HTTP " + status + "）");
            try (InputStream in = conn.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = in.read(buffer)) >= 0) {
                    if (closed) throw new IOException("更新操作已取消");
                    out.write(buffer, 0, count);
                    if (out.size() > limit) throw new IOException("GitHub 更新信息过大");
                }
                return out.toString("UTF-8");
            }
        } finally {
            if (conn != null) disconnect(conn);
        }
    }

    @Override public File download(UpdateRelease release, LongConsumer progress) throws Exception {
        File dir = new File(context.getCacheDir(), "updates");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("无法创建更新缓存目录");
        File partial = File.createTempFile("github-download-", ".apk", dir);
        HttpURLConnection conn = null;
        try {
            conn = open(release.url, "application/vnd.android.package-archive");
            int status = conn.getResponseCode();
            if (status != 200) throw new IOException("GitHub 下载更新包失败（HTTP " + status + "）");
            long length = conn.getContentLengthLong();
            if (length >= 0 && length != release.size) throw new IOException("更新包大小与 Release 不一致");
            long deadline = System.nanoTime() + 180_000_000_000L;
            try (InputStream in = conn.getInputStream(); FileOutputStream out = new FileOutputStream(partial)) {
                UpdateIntegrity.copy(in, out, release.size, release.sha256,
                        () -> closed || System.nanoTime() > deadline, progress);
                out.getFD().sync();
            }
            UpdateClient.verifyArchive(context, partial, release);
            File output = UpdateClient.verifiedFile(context);
            if (output.exists()) output.delete();
            if (!partial.renameTo(output)) throw new IOException("无法保存已校验的更新包");
            return output;
        } finally {
            if (conn != null) disconnect(conn);
            if (partial.exists()) partial.delete();
        }
    }

    private HttpURLConnection open(URI url, String accept) throws Exception {
        if (closed) throw new IOException("更新操作已取消");
        HttpURLConnection conn = (HttpURLConnection) url.toURL().openConnection();
        active = conn;
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(20000);
        // GitHub APK downloads redirect to its release CDN; SHA-256 and signing are checked afterwards.
        conn.setInstanceFollowRedirects(true);
        conn.setUseCaches(false);
        conn.setRequestProperty("Accept", accept);
        conn.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
        conn.setRequestProperty("User-Agent", "OrbitHealth/" + UpdateClient.installedVersionName(context));
        return conn;
    }

    private void disconnect(HttpURLConnection conn) {
        conn.disconnect();
        if (active == conn) active = null;
    }

    @Override public void close() {
        closed = true;
        HttpURLConnection conn = active;
        if (conn != null) conn.disconnect();
        active = null;
    }
}
