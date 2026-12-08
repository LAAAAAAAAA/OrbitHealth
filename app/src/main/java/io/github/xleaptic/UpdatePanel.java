package io.github.xleaptic;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import io.github.xleaptic.update.UpdateApkProvider;
import io.github.xleaptic.update.GitHubUpdateClient;
import io.github.xleaptic.update.UpdateChannelClient;
import io.github.xleaptic.update.UpdateClient;
import io.github.xleaptic.update.UpdateRelease;
import java.io.File;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.concurrent.ExecutorService;

/**
 * Orbit Health 2.0 NAS Software Update controller & Glass Bottom Sheet.
 * Supports silent check on startup, manual check, live download progress with PulseRingView,
 * SHA-256 + signing-cert verification, and unknown-sources installer handoff.
 */
final class UpdatePanel {
    static final int LOCAL_NETWORK_PERMISSION = 45;
    private static final String PERM_LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK";
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("M月d日 HH:mm");

    private final Activity activity;
    private final Ui ui;
    private final ExecutorService network;
    private final Runnable onBadgeChanged;

    private UpdateRelease available;
    private boolean checking, downloading, readyToInstall, editingOrigin;
    private UpdateRelease pendingDownloadAfterPerm;
    private boolean pendingCheckAfterPerm;
    private long downloadedBytes, totalBytes;
    private String statusText = "";
    private String errorText = "";
    private UpdateChannelClient activeClient;
    private Dialog sheet;
    private LinearLayout sheetBody;

    UpdatePanel(Activity activity, Ui ui, ExecutorService network, Runnable onBadgeChanged) {
        this.activity = activity;
        this.ui = ui;
        this.network = network;
        this.onBadgeChanged = onBadgeChanged;
    }

    UpdateRelease availableRelease() { return available; }

    String summarySubtitle() {
        String cur = "当前 v" + UpdateClient.installedVersionName(activity)
                + " (" + UpdateClient.installedVersionCode(activity) + ")";
        if (available != null) return "发现新版本 v" + available.version + " · " + cur;
        long last = UpdateClient.lastCheckedAt(activity);
        if (last > 0) {
            return cur + " · 上次检查 " + Instant.ofEpochMilli(last).atZone(ZoneId.systemDefault()).format(STAMP);
        }
        return cur + (UpdateClient.isGitHub(activity) ? " · GitHub Releases" : " · NAS 更新中心");
    }

    private boolean needsLocalNetworkPermission() {
        if (UpdateClient.isGitHub(activity) || Build.VERSION.SDK_INT < 37) return false;
        try {
            java.net.URI origin = UpdateRelease.normalizeOrigin(UpdateClient.serverOrigin(activity));
            if (!UpdateClient.isLocalNetworkHost(origin.getHost())) return false;
        } catch (Exception ignored) { }
        return activity.checkSelfPermission(PERM_LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED;
    }

    void onPermissionResult(boolean granted) {
        UpdateRelease pendingDl = pendingDownloadAfterPerm;
        boolean pendingChk = pendingCheckAfterPerm;
        pendingDownloadAfterPerm = null;
        pendingCheckAfterPerm = false;
        if (!granted) {
            errorText = "需要「本地网络」权限才能访问局域网 NAS 更新中心，请在系统权限中开启";
            rebuildSheet();
            return;
        }
        errorText = "";
        if (pendingDl != null) downloadAndInstall(pendingDl);
        else if (pendingChk) checkNow();
    }

    void checkSilently() {
        if (checking || downloading || needsLocalNetworkPermission()) return;
        checking = true;
        network.execute(() -> {
            try (UpdateChannelClient client = newClient()) {
                UpdateRelease found = client.check();
                activity.runOnUiThread(() -> {
                    checking = false;
                    available = found;
                    readyToInstall = false;
                    if (found != null) statusText = "发现新版本 v" + found.version;
                    onBadgeChanged.run();
                    rebuildSheet();
                });
            } catch (Exception ignored) {
                activity.runOnUiThread(() -> checking = false);
            }
        });
    }

    void open() {
        editingOrigin = false;
        sheet = GlassDetailDialog.showBottomSheet(ui, "软件更新",
                UpdateClient.isGitHub(activity) ? "GitHub Releases · 公网更新"
                        : "Paperfly NAS 更新中心 · " + UpdateRelease.APP_ID, content -> {
                    sheetBody = content;
                    renderSheet();
                });
        sheet.setOnDismissListener(d -> {
            sheet = null;
            sheetBody = null;
        });
        if (!checking && !downloading && available == null) {
            checkNow();
        }
    }

    void close() {
        cancelActive();
        if (sheet != null && sheet.isShowing()) sheet.dismiss();
    }

    private void cancelActive() {
        UpdateChannelClient c = activeClient;
        if (c != null) c.close();
    }

    private void rebuildSheet() {
        if (sheet != null && sheet.isShowing() && sheetBody != null) {
            sheetBody.removeAllViews();
            renderSheet();
        }
    }

    private void renderSheet() {
        LinearLayout p = sheetBody;
        if (p == null) return;

        String curVer = "v" + UpdateClient.installedVersionName(activity)
                + " (" + UpdateClient.installedVersionCode(activity) + ")";

        // 1) Status Hero Card
        LinearLayout hero = ui.heroCard();
        hero.setGravity(Gravity.CENTER_HORIZONTAL);

        if (downloading) {
            float ratio = totalBytes > 0 ? Math.min(1f, downloadedBytes / (float) totalBytes) : 0f;
            int pct = Math.round(ratio * 100f);
            PulseRingView ring = new PulseRingView(activity, ui.t, ui.t.blue);
            ring.setProgress(ratio);
            ring.setLabels(pct + "%", "下载校验中");
            ring.setPulsing(true);
            hero.addView(ring, ui.dp(136), ui.dp(136));
            ui.gap(hero, 8);
            hero.addView(ui.tnum(formatSize(downloadedBytes) + " / " + formatSize(totalBytes), 13, ui.t.inkMuted, true));
            ui.gap(hero, 4);
            hero.addView(ui.text("下载后自动进行 SHA-256 与应用签名校验", 11, ui.t.inkSubtle, false));
        } else if (available != null) {
            LinearLayout top = ui.row();
            top.addView(ui.eyebrow("NEW VERSION AVAILABLE", ui.t.green));
            ui.flex(top, new View(activity));
            top.addView(ui.pill(available.mandatory ? "重要更新" : "stable", available.mandatory ? ui.t.red : ui.t.green));
            hero.addView(top, new LinearLayout.LayoutParams(-1, -2));
            ui.gap(hero, 8);

            LinearLayout verRow = ui.row();
            verRow.addView(ui.display("v" + available.version, 28, ui.t.ink));
            ui.gap(verRow, 8);
            verRow.addView(ui.pill("Build " + available.versionCode, ui.t.blue));
            ui.flex(verRow, new View(activity));
            verRow.addView(ui.tnum(formatSize(available.size), 12, ui.t.inkMuted, true));
            hero.addView(verRow, new LinearLayout.LayoutParams(-1, -2));

            ui.gap(hero, 6);
            TextView curLabel = ui.text("当前版本：" + curVer, 12, ui.t.inkMuted, false);
            curLabel.setGravity(Gravity.START);
            hero.addView(curLabel, new LinearLayout.LayoutParams(-1, -2));

            if (!available.notes.isEmpty()) {
                ui.gap(hero, 12);
                LinearLayout notesBox = ui.col();
                notesBox.setBackground(ui.shape(ui.t.bgSurface2, 14));
                ui.pad(notesBox, 12, 10);
                notesBox.addView(ui.text("更新内容", 11, ui.t.inkMuted, true));
                ui.gap(notesBox, 4);
                notesBox.addView(ui.report(available.notes, ui.t.ink));
                hero.addView(notesBox, new LinearLayout.LayoutParams(-1, -2));
            }
        } else {
            hero.addView(new FitnessIconView(activity, FitnessIconView.Kind.SYNC,
                    checking ? ui.t.blue : errorText.isEmpty() ? ui.t.green : ui.t.orange), ui.dp(50), ui.dp(50));
            ui.gap(hero, 10);
            String title = checking ? (UpdateClient.isGitHub(activity)
                    ? "正在连接 GitHub Releases…" : "正在连接 NAS 更新中心…")
                    : !errorText.isEmpty() ? "检查更新失败"
                    : statusText.isEmpty() ? "当前版本 " + curVer : statusText;
            TextView tv = ui.display(title, 18, ui.t.ink);
            tv.setGravity(Gravity.CENTER);
            hero.addView(tv);
            ui.gap(hero, 4);
            String sub = checking ? (UpdateClient.isGitHub(activity)
                    ? GitHubUpdateClient.RELEASES_URL : UpdateClient.serverOrigin(activity))
                    : !errorText.isEmpty() ? errorText
                    : "星环健康 " + curVer + " · 已是最新可用版本";
            TextView stv = ui.text(sub, 12, !errorText.isEmpty() ? ui.t.orange : ui.t.inkMuted, false);
            stv.setGravity(Gravity.CENTER);
            hero.addView(stv);
        }
        p.addView(hero);
        ui.gap(p, 12);

        // 2) Primary Action Buttons
        if (downloading) {
            p.addView(ui.accentButton("取消下载", ui.t.tint(ui.t.red), ui.t.red, () -> {
                cancelActive();
                downloading = false;
                statusText = "已取消下载";
                rebuildSheet();
            }));
        } else if (available != null) {
            if (readyToInstall && UpdateClient.verifiedFile(activity).exists()) {
                p.addView(ui.accentButton("立即安装 v" + available.version, ui.t.green, 0xffffffff, this::launchInstaller));
                ui.gap(p, 8);
                p.addView(ui.button("重新检查更新", false, this::checkNow));
            } else {
                p.addView(ui.accentButton("下载并安装 v" + available.version, ui.t.blue, 0xffffffff,
                        () -> downloadAndInstall(available)));
                ui.gap(p, 8);
                p.addView(ui.button("重新检查", false, this::checkNow));
            }
        } else {
            Button checkBtn = ui.accentButton(checking ? "检查中…" : "立即检查更新", ui.t.blue, 0xffffffff, this::checkNow);
            ui.enable(checkBtn, !checking);
            p.addView(checkBtn);
        }

        // 3) Public GitHub Releases by default, with the private NAS channel retained.
        LinearLayout sourceCard = ui.card();
        LinearLayout sHead = ui.row();
        sHead.addView(ui.text("更新来源", 13, ui.t.ink, true));
        ui.flex(sHead, new View(activity));
        sHead.addView(ui.pill(UpdateClient.isGitHub(activity) ? "公网" : "局域网",
                UpdateClient.isGitHub(activity) ? ui.t.green : ui.t.blue));
        sourceCard.addView(sHead);
        ui.gap(sourceCard, 10);
        LinearLayout sourceButtons = ui.row();
        Button github = UpdateClient.isGitHub(activity)
                ? ui.accentButton("GitHub Releases", ui.t.blue, 0xffffffff, () -> { })
                : ui.button("GitHub Releases", false, () -> selectSource(UpdateClient.SOURCE_GITHUB));
        Button nas = !UpdateClient.isGitHub(activity)
                ? ui.accentButton("NAS 备用", ui.t.blue, 0xffffffff, () -> { })
                : ui.button("NAS 备用", false, () -> selectSource(UpdateClient.SOURCE_NAS));
        ui.flex(sourceButtons, github); ui.gap(sourceButtons, 8); ui.flex(sourceButtons, nas);
        sourceCard.addView(sourceButtons);
        ui.gap(sourceCard, 8);
        sourceCard.addView(ui.text(UpdateClient.isGitHub(activity)
                ? GitHubUpdateClient.RELEASES_URL + "\n公开 Release，无需 Token"
                : UpdateClient.serverOrigin(activity) + "  ·  appId: " + UpdateRelease.APP_ID,
                11, ui.t.inkMuted, false));

        if (!UpdateClient.isGitHub(activity)) {
            TextView editToggle = ui.text(editingOrigin ? "收起" : "修改 NAS 地址", 12, ui.t.blue, true);
            editToggle.setOnClickListener(v -> {
                ui.hapticTick(v); editingOrigin = !editingOrigin; rebuildSheet();
            });
            sourceCard.addView(editToggle);
        }
        if (!UpdateClient.isGitHub(activity) && editingOrigin) {
            ui.gap(sourceCard, 10);
            EditText input = ui.input(UpdateRelease.DEFAULT_ORIGIN, false);
            input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
            input.setText(UpdateClient.serverOrigin(activity));
            sourceCard.addView(input);
            ui.gap(sourceCard, 8);
            LinearLayout row = ui.row();
            ui.flex(row, ui.button("恢复默认", false, () -> {
                UpdateClient.setServerOrigin(activity, UpdateRelease.DEFAULT_ORIGIN);
                editingOrigin = false; available = null; errorText = ""; rebuildSheet();
                Toast.makeText(activity, "已恢复默认 NAS 地址", Toast.LENGTH_SHORT).show();
            }));
            ui.gap(row, 8);
            ui.flex(row, ui.accentButton("保存地址", ui.t.blue, 0xffffffff, () -> {
                try {
                    UpdateClient.setServerOrigin(activity, input.getText().toString());
                    editingOrigin = false; available = null; errorText = ""; rebuildSheet(); checkNow();
                } catch (Exception e) {
                    Toast.makeText(activity, e.getMessage(), Toast.LENGTH_SHORT).show();
                }
            }));
            sourceCard.addView(row);
        }
        p.addView(sourceCard);
    }

    private UpdateChannelClient newClient() {
        return UpdateClient.isGitHub(activity) ? new GitHubUpdateClient(activity) : new UpdateClient(activity);
    }

    private void selectSource(String source) {
        if (source.equals(UpdateClient.source(activity))) return;
        cancelActive();
        UpdateClient.setSource(activity, source);
        available = null; readyToInstall = false; editingOrigin = false;
        errorText = ""; statusText = ""; downloadedBytes = 0; totalBytes = 0;
        onBadgeChanged.run();
        rebuildSheet();
        checkNow();
    }

    private void checkNow() {
        if (checking || downloading) return;
        if (needsLocalNetworkPermission()) {
            pendingCheckAfterPerm = true;
            pendingDownloadAfterPerm = null;
            activity.requestPermissions(new String[]{PERM_LOCAL_NETWORK}, LOCAL_NETWORK_PERMISSION);
            return;
        }
        checking = true;
        errorText = "";
        statusText = "";
        rebuildSheet();
        final UpdateChannelClient client = newClient();
        activeClient = client;
        network.execute(() -> {
            try {
                UpdateRelease found = client.check();
                activity.runOnUiThread(() -> {
                    checking = false;
                    if (activeClient == client) activeClient = null;
                    available = found;
                    readyToInstall = false;
                    statusText = found == null ? "已是最新版本" : "发现新版本 v" + found.version;
                    onBadgeChanged.run();
                    rebuildSheet();
                });
            } catch (Exception e) {
                activity.runOnUiThread(() -> {
                    checking = false;
                    if (activeClient == client) activeClient = null;
                    errorText = friendlyError(e);
                    rebuildSheet();
                });
            } finally {
                client.close();
            }
        });
    }

    private void downloadAndInstall(UpdateRelease release) {
        if (downloading) return;
        if (needsLocalNetworkPermission()) {
            pendingDownloadAfterPerm = release;
            pendingCheckAfterPerm = false;
            activity.requestPermissions(new String[]{PERM_LOCAL_NETWORK}, LOCAL_NETWORK_PERMISSION);
            return;
        }
        downloading = true;
        readyToInstall = false;
        errorText = "";
        downloadedBytes = 0;
        totalBytes = release.size;
        rebuildSheet();

        final UpdateChannelClient client = newClient();
        activeClient = client;
        network.execute(() -> {
            try {
                File apk = client.download(release, bytes -> activity.runOnUiThread(() -> {
                    downloadedBytes = bytes;
                    rebuildSheet();
                }));
                activity.runOnUiThread(() -> {
                    downloading = false;
                    if (activeClient == client) activeClient = null;
                    if (apk != null && apk.exists()) {
                        readyToInstall = true;
                        rebuildSheet();
                        launchInstaller();
                    }
                });
            } catch (Exception e) {
                activity.runOnUiThread(() -> {
                    downloading = false;
                    if (activeClient == client) activeClient = null;
                    errorText = friendlyError(e);
                    Toast.makeText(activity, errorText, Toast.LENGTH_LONG).show();
                    rebuildSheet();
                });
            } finally {
                client.close();
            }
        });
    }

    private void launchInstaller() {
        if (!activity.getPackageManager().canRequestPackageInstalls()) {
            Toast.makeText(activity, "请允许星环健康安装应用更新，开启后返回点击立即安装", Toast.LENGTH_LONG).show();
            try {
                activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + activity.getPackageName())));
            } catch (Exception e) {
                Toast.makeText(activity, "请前往系统设置开启安装未知应用权限", Toast.LENGTH_LONG).show();
            }
            return;
        }
        try {
            Uri uri = UpdateApkProvider.verifiedUri(activity);
            Intent install = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(install);
        } catch (Exception e) {
            Toast.makeText(activity, "无法调起系统安装器 · " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private static String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
        return String.format(Locale.ROOT, "%.2f MB", bytes / (1024.0 * 1024.0));
    }

    private String friendlyError(Exception e) {
        String msg = e.getMessage();
        boolean github = UpdateClient.isGitHub(activity);
        if (msg == null || msg.trim().isEmpty()) return github
                ? "无法连接 GitHub Releases，请检查网络后重试"
                : "无法连接 NAS 更新中心，请确认手机与 NAS 在同一局域网";
        if (msg.contains("CLEARTEXT")) return "当前地址不允许明文 HTTP，请使用默认 NAS 地址或 HTTPS 域名";
        if (msg.contains("EPERM") || msg.contains("Permission denied")) {
            return "系统拦截了局域网访问，请在系统应用权限中开启「本地网络」后重试";
        }
        if (msg.contains("failed to connect") || msg.contains("EHOSTUNREACH") || msg.contains("timeout")) {
            return github ? "无法连接 GitHub Releases，请检查网络或稍后重试"
                    : "无法连接 NAS 更新中心（请确认连接同一局域网且服务已启动）";
        }
        return msg;
    }
}
