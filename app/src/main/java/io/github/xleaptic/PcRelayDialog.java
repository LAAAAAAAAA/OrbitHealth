package io.github.xleaptic;

import android.Manifest;
import android.app.AlertDialog;
import android.content.pm.PackageManager;
import android.os.Build;
import android.text.InputType;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

final class PcRelayDialog {
    static final int NETWORK_PERMISSION = 15;
    private final MainActivity activity;
    private final Ui ui;
    private final RingSession session;
    private AlertDialog dialog;
    private EditText host, code;
    private TextView status;
    private Button stop;

    PcRelayDialog(MainActivity activity, Ui ui, RingSession session) {
        this.activity = activity;
        this.ui = ui;
        this.session = session;
    }

    void show(String lastHost) {
        LinearLayout form = ui.col();
        ui.pad(form, 20, 8);
        form.addView(ui.text("手机和电脑接入同一局域网。在 桌面客户端开启手机接收，填写它显示的电脑地址和配对码。", 14, Ui.MUTED, false));
        host = field(form, "电脑 IPv4 地址（端口 " + PcRelay.PORT + "）", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        host.setText(lastHost);
        code = field(form, "配对码", InputType.TYPE_CLASS_NUMBER);
        status = ui.text("", 15, Ui.INK, true);
        form.addView(status);
        ui.gap(form, 6);
        form.addView(ui.button("连接电脑", true, this::connect));
        stop = ui.button("停止转发，恢复手机动作", false, session::stopPcRelay);
        form.addView(stop);
        form.addView(ui.text("在「手势与动作」启用自定义手势并关闭预览。转发期间，六种手势由电脑执行。要切到其他手机应用，请先开启「跨应用控制」。", 14, Ui.MUTED, false));
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(form);
        dialog = new AlertDialog.Builder(activity).setTitle("转发手势到电脑").setView(scroll)
                .setPositiveButton("关闭设置", null).show();
        update();
    }

    private EditText field(LinearLayout form, String label, int type) {
        form.addView(ui.text(label, 14, Ui.INK, false));
        EditText input = new EditText(activity);
        input.setSingleLine();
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
            host.setError("请输入 桌面客户端显示的 IPv4 地址");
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
        else status.setText("连接电脑需要「本地网络」权限，可在系统的应用权限中开启。");
    }

    void update() {
        if (dialog == null || !dialog.isShowing()) return;
        status.setText(session.relayStatus());
        ui.enable(stop, session.forwardsToPc());
    }

    void close() {
        if (dialog != null) dialog.dismiss();
    }
}
