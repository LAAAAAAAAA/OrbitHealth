package io.github.xleaptic;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.widget.TextView;

public final class PrivacyActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        TextView text = new TextView(this);
        int p = Math.round(28 * getResources().getDisplayMetrics().density);
        text.setPadding(p, p * 2, p, p); text.setTextSize(16); text.setLineSpacing(0, 1.2f);
        text.setTextColor(Color.rgb(36, 37, 33)); setContentView(text);
        getWindow().getDecorView().setBackgroundColor(Color.rgb(247, 245, 238));
        text.setText("健康数据与隐私\n\n戒指和体脂记录默认只保存在本机。发送给 AI 健康助手或使用系统分享前均需你确认。"
                + "\n\n融合快照包含日期、健康指标和身体成分，不包含戒指名称、MAC 地址。在线分析由你配置的第三方服务处理，请仅在信任该服务时发送。"
                + "\n\n健康助手的 API Key 使用 Android Keystore 加密保存在本机，可随时在健康助手页删除。"
                + "\n\n后台采集默认关闭。应用不提供 Health Connect 或 Intervals.icu 导出。"
                + "\n\n本应用用于日常健康数据整理，不提供医疗诊断。\n\n蓝牙协议与同步基础来源于 Apache-2.0 许可的 xLeaptic 项目。");
    }
}
