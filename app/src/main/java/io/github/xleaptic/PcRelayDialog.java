package io.github.xleaptic;

import android.app.Dialog;
import android.content.pm.PackageManager;
import android.os.Build;
import android.text.InputType;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Unified Glass Bottom Sheet for LAN PC gesture relay. */
final class PcRelayDialog {
    static final int NETWORK_PERMISSION = 15;
    private final MainActivity activity;
    private final Ui ui;
    private final RingSession session;
    private Dialog dialog;
    private EditText host, code;
    private TextView status;
    private Button stop;

    PcRelayDialog(MainActivity activity, Ui ui, RingSession session) {
        this.activity = activity;
        this.ui = ui;
        this.session = session;
    }

    void show(String lastHost) {
        dialog = GlassDetailDialog.showBottomSheet(ui, "转发手势到电脑",
                "同一局域网下将戒指手势转发给桌面客户端", content -> {
            LinearLayout card = ui.card();
            host = field(card, "电脑 IPv4 地址（端口 " + PcRelay.PORT + "）",
                    InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
            host.setText(lastHost);
            ui.gap(card, 10);
            code = field(card, "8 位配对码", InputType.TYPE_CLASS_NUMBER);
            ui.gap(card, 10);
            status = ui.text("", 13, ui.t.inkMuted, true);
            card.addView(status);
            content.addView(card);
            ui.gap(content, 12);
            content.addView(ui.accentButton("连接电脑", ui.t.blue, 0xffffffff, this::connect));
            ui.gap(content, 8);
            stop = ui.button("停止转发，恢复手机动作", false, session::stopPcRelay);
            content.addView(stop);
        });
        update();
    }

    private EditText field(LinearLayout form, String label, int type) {
        form.addView(ui.text(label, 12, ui.t.inkMuted, true));
        ui.gap(form, 4);
        EditText input = ui.input(label, false);
        input.setInputType(type);
        input.setContentDescription(label);
        form.addView(input);
        return input;
    }

    private void connect() {
        String address = host.getText().toString().trim();
        String port = ":" + PcRelay.PORT;
        if (address.endsWith(port)) address = address.substring(0, address.length() - port.length());
        if (!validAddress(address)) {
            host.setError("请输入桌面客户端显示的 IPv4 地址");
            return;
        }
        String pairing = code.getText().toString().trim();
        if (!pairing.matches("[0-9]{8}")) {
            code.setError("请输入电脑显示的 8 位数字配对码");
            return;
        }
        if (Build.VERSION.SDK_INT >= 37 && activity.checkSelfPermission("android.permission.ACCESS_LOCAL_NETWORK")
                != PackageManager.PERMISSION_GRANTED) {
            activity.requestPermissions(new String[]{"android.permission.ACCESS_LOCAL_NETWORK"}, NETWORK_PERMISSION);
            return;
        }
        session.startPcRelay(address, pairing);
    }

    private static boolean validAddress(String address) {
        String[] parts = address.split("\\.", -1);
        if (parts.length != 4) return false;
        for (String part : parts) {
            if (!part.matches("[0-9]{1,3}") || Integer.parseInt(part) > 255) return false;
        }
        return true;
    }

    void onPermissionResult(boolean granted) {
        if (dialog == null || !dialog.isShowing()) return;
        if (granted) connect();
        else status.setText("连接电脑需要「本地网络」权限，可在系统应用权限中开启。");
    }

    void update() {
        if (dialog == null || !dialog.isShowing()) return;
        status.setText(session.relayStatus());
        ui.enable(stop, session.forwardsToPc());
    }

    void close() {
        if (dialog != null && dialog.isShowing()) dialog.dismiss();
    }
}
