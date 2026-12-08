package io.github.xleaptic;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.widget.Toast;

import io.github.xleaptic.ble.RingClient;
import io.github.xleaptic.protocol.Gesture;

final class GestureActions {
    enum Action {
        NONE("不执行动作"), PLAY("播放 / 暂停"), NEXT("下一首"), PREVIOUS("上一首"),
        LOUDER("增大媒体音量"), QUIETER("减小媒体音量"), SOUND("让手机响一声"),
        START_WALK("开始步行运动"), TOGGLE_GESTURES("激活 / 关闭其他手势"),
        VIBRATE_RING("让戒指震动"), SYNC("同步今天"), LAUNCH("打开指定应用"), BROADCAST("通知自动化应用"),
        SHUTTER("相机快门"), TAP("点按屏幕"), SWIPE_UP("向上滑屏"), SWIPE_DOWN("向下滑屏"),
        SWIPE_LEFT("向左滑屏"), SWIPE_RIGHT("向右滑屏");

        final String label;
        Action(String label) { this.label = label; }
    }

    static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences("gesture_actions", Context.MODE_PRIVATE);
    }

    static boolean enabled(SharedPreferences prefs, String address) {
        return prefs.getBoolean(address + ".enabled", false);
    }

    static Action action(SharedPreferences prefs, String key) {
        Action fallback = Action.NONE;
        int separator = key.lastIndexOf('.');
        if (separator >= 0) {
            try { fallback = defaultAction(Gesture.valueOf(key.substring(separator + 1))); }
            catch (IllegalArgumentException ignored) { }
        }
        return Action.valueOf(prefs.getString(key, fallback.name()));
    }
    static Action defaultAction(Gesture gesture) {
        switch (gesture) {
            case LONG_PRESS: return Action.START_WALK;
            case TRIPLE_TAP: return Action.TOGGLE_GESTURES;
            case SINGLE_TAP: return Action.PLAY;
            case DOUBLE_TAP: return Action.NEXT;
            case SWIPE_UP: return Action.LOUDER;
            case SWIPE_DOWN: return Action.QUIETER;
            default: return Action.NONE;
        }
    }

    static void run(Context context, RingClient ring, boolean ready, RingControlService service,
                    Activity foreground, String address, Gesture gesture) {
        SharedPreferences prefs = preferences(context);
        String key = address + "." + gesture;
        Action selected = action(prefs, key);
        if (selected == Action.TOGGLE_GESTURES) {
            boolean suspended = !prefs.getBoolean(address + ".actions_suspended", false);
            prefs.edit().putBoolean(address + ".actions_suspended", suspended).apply();
            vibrate(ring, ready);
            Toast.makeText(context, suspended ? "其他手势已关闭 · 三击可重新激活" : "其他手势已激活", Toast.LENGTH_SHORT).show();
            return;
        }
        if (prefs.getBoolean(address + ".actions_suspended", false)) return;
        String arg = prefs.getString(key + ".argument", null);
        try {
            switch (selected) {
                case NONE: break;
                case PLAY: media(context, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE); break;
                case NEXT: media(context, KeyEvent.KEYCODE_MEDIA_NEXT); break;
                case START_WALK: if (startWalk(context, foreground)) vibrate(ring, ready); break;
                case PREVIOUS: media(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS); break;
                case LOUDER: case QUIETER:
                    context.getSystemService(AudioManager.class).adjustStreamVolume(AudioManager.STREAM_MUSIC,
                            selected == Action.LOUDER ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER,
                            AudioManager.FLAG_SHOW_UI);
                    break;
                case SOUND:
                    ToneGenerator tone = new ToneGenerator(AudioManager.STREAM_MUSIC, 80);
                    tone.startTone(ToneGenerator.TONE_PROP_BEEP2, 600);
                    new Handler(Looper.getMainLooper()).postDelayed(tone::release, 700);
                    break;
                case VIBRATE_RING: case SYNC:
                    if (!ready) Toast.makeText(context, "戒指正忙，请稍后再试", Toast.LENGTH_SHORT).show();
                    else if (selected == Action.SYNC) ring.sync(1);
                    else ring.findRing();
                    break;
                case LAUNCH:
                    boolean canLaunchFromUi = foreground != null && foreground.hasWindowFocus();
                    if (!canLaunchFromUi && service == null) {
                        Toast.makeText(context, "请返回 " + context.getString(R.string.app_name)
                                        + " 或开启 " + context.getString(R.string.ring_control_label),
                                Toast.LENGTH_SHORT).show();
                        break;
                    }
                    Intent launch = arg == null ? null : context.getPackageManager().getLaunchIntentForPackage(arg);
                    if (launch == null) Toast.makeText(context, "找不到所选应用", Toast.LENGTH_SHORT).show();
                    else if (canLaunchFromUi) foreground.startActivity(launch);
                    else service.openApp(launch);
                    break;
                case BROADCAST:
                    if (arg != null) context.sendBroadcast(new Intent("io.github.xleaptic.action.RING_GESTURE")
                            .setPackage(arg).putExtra("gesture", gesture.name()));
                    break;
                case SHUTTER: case TAP: case SWIPE_UP: case SWIPE_DOWN: case SWIPE_LEFT: case SWIPE_RIGHT:
                    if (service != null) service.touch(selected, arg, prefs.getInt(key + ".x", 50), prefs.getInt(key + ".y", 50));
                    else if (foreground != null) Toast.makeText(context,
                            "请先在系统设置中开启 " + context.getString(R.string.ring_control_label),
                            Toast.LENGTH_SHORT).show();
                    break;
            }
            if (selected != Action.NONE && selected != Action.VIBRATE_RING && selected != Action.START_WALK)
                vibrate(ring, ready);
        } catch (RuntimeException e) {
            Toast.makeText(context, "手势动作失败 · " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }
    private static void vibrate(RingClient ring, boolean ready) {
        if (ready) ring.remindRing();
    }
    private static boolean startWalk(Context context, Activity foreground) {
        if (WorkoutStore.hasActive(context)) {
            Toast.makeText(context, "已有运动记录，请先结束当前运动", Toast.LENGTH_SHORT).show();
            return false;
        }
        RingSession session = RingSession.get(context);
        BodyMetrics latest = new BodyStore(context).latest();
        new WorkoutStore(context).start("健走", System.currentTimeMillis(), latest == null ? null : latest.weightKg);
        WorkoutTracker.get(context).restore();
        session.startWorkout();
        if (foreground instanceof MainActivity) ((MainActivity) foreground).onWorkoutGestureStarted();
        Toast.makeText(context, "健走已开始 · 健康页已更新，再次打开运动可查看或结束", Toast.LENGTH_SHORT).show();
        return true;
    }

    private static void media(Context context, int key) {
        AudioManager audio = context.getSystemService(AudioManager.class);
        long now = SystemClock.uptimeMillis();
        audio.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, key, 0));
        audio.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, key, 0));
    }
}
