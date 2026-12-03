package io.github.xleaptic;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Locale;

/** Per-ring handoff survives activity and process restarts until an explicit connection. */
public final class RingHandoff {
    public static final String PAUSED_MESSAGE = "本机已手动断开此戒指，请在「我的戒指」中重新连接。";

    private RingHandoff() {}

    private static SharedPreferences pausedRings(Context context) {
        return context.getSharedPreferences("paused_ring_connections", Context.MODE_PRIVATE);
    }

    public static boolean isPaused(Context context, String address) {
        return address != null && pausedRings(context).getBoolean(address.toUpperCase(Locale.ROOT), false);
    }

    static void pause(Context context, String address) {
        pausedRings(context).edit().putBoolean(address.toUpperCase(Locale.ROOT), true).apply();
    }

    static void resume(Context context, String address) {
        pausedRings(context).edit().remove(address.toUpperCase(Locale.ROOT)).apply();
    }

    /** Called on the main thread by background GATT owners. Run the return value on close. */
    public static Runnable onPause(Context context, String address, Runnable disconnect) {
        SharedPreferences prefs = pausedRings(context);
        SharedPreferences.OnSharedPreferenceChangeListener listener = (settings, key) -> {
            if (address.equalsIgnoreCase(key) && settings.getBoolean(key, false)) disconnect.run();
        };
        prefs.registerOnSharedPreferenceChangeListener(listener);
        return () -> prefs.unregisterOnSharedPreferenceChangeListener(listener);
    }
}
