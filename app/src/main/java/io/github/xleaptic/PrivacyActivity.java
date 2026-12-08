package io.github.xleaptic;

import android.app.Activity;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.WindowInsets;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.Locale;

public final class PrivacyActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        Ui ui = new Ui(this);
        LinearLayout root = ui.col();
        root.setBackground(ui.canvasBackground());
        if (Build.VERSION.SDK_INT >= 35) {
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets bars = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return insets;
            });
        }
        getWindow().setStatusBarColor(ui.t.bgCanvas);
        getWindow().setNavigationBarColor(ui.t.bgCanvas);
        if (Build.VERSION.SDK_INT >= 30) {
            android.view.WindowInsetsController ctrl = getWindow().getDecorView().getWindowInsetsController();
            if (ctrl != null) {
                int mask = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                ctrl.setSystemBarsAppearance(!ui.t.dark ? mask : 0, mask);
            }
        }

        // Compact single-line secondary header
        LinearLayout header = ui.row();
        header.setGravity(Gravity.CENTER_VERTICAL);
        ui.pad(header, 18, 10);
        LinearLayout back = ui.row();
        back.setGravity(Gravity.CENTER);
        back.setBackground(ui.shape(ui.t.bgSurface2, 999));
        back.addView(ui.display("‹", 22, ui.t.ink));
        back.setOnClickListener(v -> finish());
        header.addView(back, ui.dp(36), ui.dp(36));
        ui.gap(header, 12);
        header.addView(ui.display("数据与隐私", 21, ui.t.ink));
        root.addView(header);

        ScrollView scroll = new ScrollView(this);
        LinearLayout body = ui.col();
        body.setPadding(ui.dp(16), ui.dp(6), ui.dp(16), ui.dp(30));

        // Privacy Shield Hero + Live Local Data Inventory
        LinearLayout hero = ui.heroCard();
        LinearLayout hTop = ui.row();
        hTop.addView(new FitnessIconView(this, FitnessIconView.Kind.PRIVACY, ui.t.green), ui.dp(42), ui.dp(42));
        ui.gap(hTop, 12);
        LinearLayout hInfo = ui.col();
        hInfo.addView(ui.display("全部健康数据仅存本机", 18, ui.t.ink));
        ui.gap(hInfo, 2);
        hInfo.addView(ui.text("无云端账号 · 禁用系统云备份 · 密钥硬件加密", 12, ui.t.green, true));
        ui.flex(hTop, hInfo);
        hero.addView(hTop);
        ui.gap(hero, 14);

        final TextView ringCount = ui.tnum("…", 18, ui.t.ink, true);
        final TextView bodyCount = ui.tnum("…", 18, ui.t.ink, true);
        final TextView reportCount = ui.tnum("…", 18, ui.t.ink, true);
        LinearLayout stats = ui.row();
        stats.addView(inventoryCol(ui, "戒指体征样本", ringCount), new LinearLayout.LayoutParams(0, -2, 1));
        stats.addView(inventoryCol(ui, "体脂称重记录", bodyCount), new LinearLayout.LayoutParams(0, -2, 1));
        stats.addView(inventoryCol(ui, "AI 报告归档", reportCount), new LinearLayout.LayoutParams(0, -2, 1));
        hero.addView(stats);
        body.addView(hero);
        ui.gap(body, 12);

        body.addView(sectionCard(ui, "本机 SQLite 优先存储",
                "戒指体征与小米体脂秤记录默认只保存在手机本地 SQLite 数据库中，并已关闭 Android 云备份。未经你明确确认，不会上传至任何服务器。"));
        ui.gap(body, 10);
        body.addView(sectionCard(ui, "AI 助手脱敏透明",
                "发送到 AI 健康助手的融合快照仅包含日期、体征统计与身体成分数据，严格剔除戒指名称、MAC 地址和 API Key。发送前支持完整中文预览与再次确认。"));
        ui.gap(body, 10);
        body.addView(sectionCard(ui, "Android Keystore 硬件加密",
                "你在 AI 助手中配置的 API Key 全部通过 Android Keystore 加密存储在本机，可随时在「AI 助手 → 模型设置」中修改或删除。"));
        ui.gap(body, 10);
        body.addView(sectionCard(ui, "软件更新与下载安全",
                "软件更新默认读取公开的 GitHub Releases，也可切换至局域网 Paperfly NAS。更新无需 GitHub Token；下载后执行 SHA-256、包名、版本号与应用签名证书校验，仅通过只读 FileProvider 移交系统安装器。"));
        ui.gap(body, 10);
        body.addView(sectionCard(ui, "免责与开源说明",
                "本应用用于日常个人健康数据整理与趋势参考，不构成医疗诊断或治疗建议。蓝牙协议与同步基础源于 Apache-2.0 许可的 xLeaptic 项目。"));

        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);

        // Load actual local storage counts off the UI thread
        SyncRuntime.get(this).storage.execute(() -> {
            long r = SyncRuntime.get(this).db.countAllSamples();
            long b = new BodyStore(this).countMeasurements();
            int a = new AssistantStore(this).recentReports(999).size();
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                ringCount.setText(String.format(Locale.CHINA, "%,d 条", r));
                bodyCount.setText(String.format(Locale.CHINA, "%,d 次", b));
                reportCount.setText(a + " 份");
            });
        });
    }

    private LinearLayout inventoryCol(Ui ui, String label, TextView valueView) {
        LinearLayout col = ui.col();
        col.setBackground(ui.shape(ui.t.bgSurface2, 12));
        ui.pad(col, 10, 9);
        col.addView(ui.text(label, 10, ui.t.inkMuted, true));
        ui.gap(col, 3);
        col.addView(valueView);
        LinearLayout wrap = ui.col();
        wrap.setPadding(ui.dp(3), 0, ui.dp(3), 0);
        wrap.addView(col);
        return wrap;
    }

    private LinearLayout sectionCard(Ui ui, String title, String desc) {
        LinearLayout c = ui.card();
        c.addView(ui.display(title, 15, ui.t.ink));
        ui.gap(c, 5);
        c.addView(ui.text(desc, 13, ui.t.inkMuted, false));
        return c;
    }
}
