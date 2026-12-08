package io.github.xleaptic.update;

import static org.junit.Assert.*;
import java.net.URI;
import org.junit.Test;

public final class GitHubReleaseTest {
    private static final String SHA = "0123456789abcdef".repeat(4);
    private static final String APK = "OrbitHealth-2.0.5-7.apk";

    private static String payload(String name, String url, boolean checksum) {
        return "{\"body\":\"新增 GitHub 更新\",\"publishedAt\":\"2026-12-08T00:00:00Z\",\"assets\":[{"
                + "\"name\":\"" + name + "\",\"size\":12345,"
                + "\"browser_download_url\":\"" + url + "\"}"
                + (checksum ? ",{\"name\":\"" + name + ".sha256\",\"size\":80,"
                + "\"browser_download_url\":\"https://github.com/LAAAAAAAAA/OrbitHealth/releases/download/v2.0.5/"
                + name + ".sha256\"}" : "") + "]}";
    }

    @Test public void selectsVersionedApkAndChecksum() throws Exception {
        GitHubRelease.Selection selected = GitHubRelease.select(payload(APK,
                "https://github.com/LAAAAAAAAA/OrbitHealth/releases/download/v2.0.5/" + APK, true), 6);
        assertNotNull(selected);
        assertEquals("2.0.5", selected.version);
        assertEquals(7, selected.code);
        assertEquals(12345, selected.size);
        UpdateRelease release = selected.toRelease(GitHubRelease.parseSha256(SHA + "  " + APK), 6);
        assertEquals("2.0.5", release.version);
        assertEquals(7, release.versionCode);
        assertEquals(SHA, release.sha256);
        assertTrue(release.matchesArchive("2.0.5", 7, 6));
    }

    @Test public void latestSameVersionNeedsNoChecksumOrUpdate() throws Exception {
        assertNull(GitHubRelease.select(payload(APK,
                "https://github.com/LAAAAAAAAA/OrbitHealth/releases/download/v2.0.5/" + APK, false), 7));
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsMissingChecksumForNewVersion() throws Exception {
        GitHubRelease.select(payload(APK,
                "https://github.com/LAAAAAAAAA/OrbitHealth/releases/download/v2.0.5/" + APK, false), 6);
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsNonGithubDownloadHost() throws Exception {
        GitHubRelease.select(payload(APK, "https://evil.example.com/" + APK, true), 6);
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsUnexpectedAssetName() throws Exception {
        GitHubRelease.select(payload("app-debug.apk",
                "https://github.com/LAAAAAAAAA/OrbitHealth/releases/download/v2.0.5/app-debug.apk", true), 6);
    }

    @Test public void githubFactoryRejectsDowngradeAndUnsafeUrls() throws Exception {
        URI uri = URI.create("https://github.com/LAAAAAAAAA/OrbitHealth/releases/download/v2.0.5/" + APK);
        assertThrows(IllegalArgumentException.class, () -> UpdateRelease.github(6, "2.0.5", "", "",
                APK, uri, 123, SHA, 6));
        assertThrows(IllegalArgumentException.class, () -> UpdateRelease.github(7, "2.0.5", "", "",
                APK, URI.create("http://github.com/a.apk"), 123, SHA, 6));
    }
}
