package io.github.xleaptic.update;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;

/** Streaming SHA-256 verification and APK signing-certificate compatibility checker. */
public final class UpdateIntegrity {
    private UpdateIntegrity() { }

    public static void copy(InputStream input, OutputStream output, long expectedSize, String expectedSha256,
                            BooleanSupplier cancelled, LongConsumer progress) throws Exception {
        if (expectedSize <= 0 || expectedSize > UpdateRelease.MAX_APK_BYTES) {
            throw new IOException("更新包大小无效");
        }
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] buffer = new byte[65536];
        long total = 0, lastReported = 0;
        progress.accept(0);
        while (true) {
            if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted()) {
                throw new IOException("更新下载已取消");
            }
            int count = input.read(buffer);
            if (count < 0) break;
            total += count;
            if (total > expectedSize) throw new IOException("更新包大小超出清单声明");
            digest.update(buffer, 0, count);
            output.write(buffer, 0, count);
            if (total - lastReported >= 65536) {
                lastReported = total;
                progress.accept(total);
            }
        }
        if (total != expectedSize) throw new IOException("更新包下载不完整，请重试");
        if (!hex(digest.digest()).equalsIgnoreCase(expectedSha256)) {
            throw new IOException("更新包 SHA-256 校验失败，请重新下载");
        }
        progress.accept(total);
    }

    public static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) sb.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        return sb.toString();
    }

    public static boolean compatibleSigners(boolean installedMultiple, Set<String> installed,
                                            boolean candidateMultiple, Set<String> candidate,
                                            Set<String> history) {
        if (installed.isEmpty() || candidate.isEmpty()) return false;
        if (installedMultiple || candidateMultiple) {
            return installedMultiple == candidateMultiple && installed.equals(candidate);
        }
        return installed.size() == 1 && candidate.size() == 1 && history.containsAll(installed);
    }
}
