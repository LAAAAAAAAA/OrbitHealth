package io.github.xleaptic.update;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collections;
import org.junit.Test;
import static org.junit.Assert.*;

public final class UpdateReleaseTest {
    private static final URI ORIGIN = URI.create("http://192.168.5.53:8787");
    private static final String VALID_SHA = "a".repeat(64);

    @Test public void parsesValidNasReleasePayload() throws Exception {
        String json = "{"
                + "\"schemaVersion\":1,"
                + "\"appId\":\"orbit-health\","
                + "\"channel\":\"stable\","
                + "\"version\":\"2.1.0\","
                + "\"versionCode\":3,"
                + "\"publishedAt\":\"2026-12-07T12:00:00.000Z\","
                + "\"notes\":\"优化心率图表与双主题细节\","
                + "\"mandatory\":false,"
                + "\"artifact\":{"
                + "  \"id\":\"art1\","
                + "  \"name\":\"OrbitHealth-2.1.0.apk\","
                + "  \"url\":\"http://192.168.5.53:8787/api/v1/artifacts/art1/OrbitHealth-2.1.0.apk\","
                + "  \"size\":409600,"
                + "  \"sha256\":\"" + VALID_SHA + "\","
                + "  \"contentType\":\"application/vnd.android.package-archive\","
                + "  \"platform\":\"android\","
                + "  \"arch\":\"universal\","
                + "  \"kind\":\"apk\""
                + "}}";
        UpdateRelease release = UpdateRelease.parse(json, ORIGIN, 2);
        assertEquals(3L, release.versionCode);
        assertEquals("2.1.0", release.version);
        assertEquals(409600L, release.size);
        assertTrue(release.matchesArchive("2.1.0", 3L, 2L));
        assertFalse(release.matchesArchive("2.0.0", 2L, 2L));
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsDifferentOriginArtifactUrl() throws Exception {
        String json = "{"
                + "\"schemaVersion\":1,\"appId\":\"orbit-health\",\"channel\":\"stable\","
                + "\"version\":\"2.1.0\",\"versionCode\":3,"
                + "\"artifact\":{\"url\":\"http://evil.example.com/api/v1/artifacts/a/b.apk\","
                + "\"size\":1024,\"sha256\":\"" + VALID_SHA + "\","
                + "\"contentType\":\"application/vnd.android.package-archive\","
                + "\"platform\":\"android\",\"arch\":\"universal\",\"kind\":\"apk\"}}";
        UpdateRelease.parse(json, ORIGIN, 2);
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsDowngradeOrEqualVersionCode() throws Exception {
        String json = "{"
                + "\"schemaVersion\":1,\"appId\":\"orbit-health\",\"channel\":\"stable\","
                + "\"version\":\"2.0.0\",\"versionCode\":2,"
                + "\"artifact\":{\"url\":\"http://192.168.5.53:8787/api/v1/artifacts/a/b.apk\","
                + "\"size\":1024,\"sha256\":\"" + VALID_SHA + "\","
                + "\"contentType\":\"application/vnd.android.package-archive\","
                + "\"platform\":\"android\",\"arch\":\"universal\",\"kind\":\"apk\"}}";
        UpdateRelease.parse(json, ORIGIN, 2);
    }

    @Test public void verifiesStreamingSha256Integrity() throws Exception {
        byte[] payload = "orbit-health-apk-bytes".getBytes(StandardCharsets.UTF_8);
        String sha = UpdateIntegrity.hex(MessageDigest.getInstance("SHA-256").digest(payload));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        UpdateIntegrity.copy(new ByteArrayInputStream(payload), out, payload.length, sha, () -> false, p -> { });
        assertArrayEquals(payload, out.toByteArray());
        assertTrue(UpdateIntegrity.compatibleSigners(false, Collections.singleton("abc"),
                false, Collections.singleton("abc"), Collections.singleton("abc")));
        assertFalse(UpdateIntegrity.compatibleSigners(false, Collections.singleton("abc"),
                false, Collections.singleton("def"), Collections.singleton("def")));
    }
}
