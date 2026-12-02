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
        text.setText("健康数据的使用\n\n戒指记录保存在本机。选择写入 Health Connect 后，xleaptic 会把当天获得授权的心率、分段步数、血氧和睡眠分期写入系统健康数据。\n\n选择 Intervals.icu 并输入 API key 后，当天的健康汇总会发送至该服务。API key 仅用于当次上传。");
        setContentView(text);
    }
}
