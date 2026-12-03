package io.github.xleaptic;

import android.app.Activity;
import android.os.Bundle;
import android.widget.TextView;

public final class PrivacyActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        TextView text = new TextView(this);
        int p = Math.round(28 * getResources().getDisplayMetrics().density);
        text.setPadding(p, p * 2, p, p);
        text.setTextSize(17);
        text.setText("健康数据的使用\n\n戒指记录保存在本机。选择写入 Health Connect 后，"
                + getString(R.string.app_name) + " 会把当天获得授权的心率、分段步数、血氧和睡眠分期写入系统健康数据。"
                + "\n\n手动上传 Intervals.icu 时，当天可用的日步数、HRV SDNN、睡眠时长和睡眠心率会发送至该服务。手动输入的 API key 仅用于当次上传。"
                + "\n\n后台采集默认关闭。开启后，应用可定期连接已确认的戒指，并将读取到的记录保存在本机。自动导出须分别开启 Health Connect 或 Intervals.icu。自动上传所用的 Intervals.icu API key 使用 Android Keystore 加密保存在本机，可以随时在后台同步设置中停用上传、替换密钥或忘记密钥。");
        setContentView(text);
    }
}
