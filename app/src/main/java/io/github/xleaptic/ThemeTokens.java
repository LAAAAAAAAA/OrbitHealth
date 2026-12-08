package io.github.xleaptic;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;

/**
 * Dual-theme (Apple Health Light & OLED Dark) design token palette and user UI preferences.
 * Zero external dependencies; pure Android SDK 26+.
 */
public final class ThemeTokens {
    public static final int MODE_SYSTEM = 0;
    public static final int MODE_LIGHT = 1;
    public static final int MODE_DARK = 2;

    private static final String PREFS = "orbit_ui_prefs";

    public final boolean dark;
    public final int bgCanvas;
    public final int bgSurface;
    public final int bgSurface2;
    public final int bgGlass;
    public final int bgSheet;
    public final int borderHairline;
    public final int divider;
    public final int ink;
    public final int inkMuted;
    public final int inkSubtle;
    public final int onAccent;

    // Semantic health domain colors
    public final int red;      // Heart rate, active calories
    public final int orange;   // Steps, temperature
    public final int green;    // Exercise, HRV, optimal status
    public final int indigo;   // Sleep
    public final int cyan;     // SpO2, accent highlight
    public final int blue;     // Light sleep, links, water
    public final int purple;   // Stress, visceral fat
    public final int teal;     // Body composition, scale
    public final int pink;     // AI, workout accent
    public final int yellow;   // Warm warning

    // Editorial report paper palette
    public final int paperBg;
    public final int paperSurface;
    public final int paperInk;
    public final int paperMuted;
    public final int paperDivider;

    private ThemeTokens(boolean dark) {
        this.dark = dark;
        if (dark) {
            bgCanvas = 0xff000000;
            bgSurface = 0xff1c1c1e;
            bgSurface2 = 0xff2c2c2e;
            bgGlass = 0xe01c1c1e;
            bgSheet = 0xff121214;
            borderHairline = 0x1cffffff;
            divider = 0xff2c2c2e;
            ink = 0xfff5f5f7;
            inkMuted = 0xff98989f;
            inkSubtle = 0xff636366;
            onAccent = 0xffffffff;

            red = 0xffff375f;
            orange = 0xffff9f0a;
            green = 0xff30d158;
            indigo = 0xff5e5ce6;
            cyan = 0xff64d2ff;
            blue = 0xff0a84ff;
            purple = 0xffbf5af2;
            teal = 0xff40c8e0;
            pink = 0xffff375f;
            yellow = 0xffffd60a;

            paperBg = 0xff18191d;
            paperSurface = 0xff22242a;
            paperInk = 0xfff2f2f5;
            paperMuted = 0xff9c9ea6;
            paperDivider = 0xff30333b;
        } else {
            bgCanvas = 0xfff2f2f7;
            bgSurface = 0xffffffff;
            bgSurface2 = 0xffebebf0;
            bgGlass = 0xe8ffffff;
            bgSheet = 0xfff2f2f7;
            borderHairline = 0x143c3c43;
            divider = 0xffe5e5ea;
            ink = 0xff000000;
            inkMuted = 0xff6e6e73;
            inkSubtle = 0xffaeaeb2;
            onAccent = 0xffffffff;

            red = 0xffff2d55;
            orange = 0xffff6b00;
            green = 0xff28cd41;
            indigo = 0xff5856d6;
            cyan = 0xff007aff;
            blue = 0xff007aff;
            purple = 0xffaf52de;
            teal = 0xff0096a6;
            pink = 0xffe11d74;
            yellow = 0xffffb800;

            paperBg = 0xfff9f7f2;
            paperSurface = 0xffffffff;
            paperInk = 0xff1d1f24;
            paperMuted = 0xff6b6f76;
            paperDivider = 0xffe5e1d8;
        }
    }

    public static ThemeTokens of(Context ctx) {
        return new ThemeTokens(resolveDark(ctx));
    }

    public static boolean resolveDark(Context ctx) {
        int mode = themeMode(ctx);
        if (mode == MODE_LIGHT) return false;
        if (mode == MODE_DARK) return true;
        int night = ctx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return night == Configuration.UI_MODE_NIGHT_YES;
    }

    public static int themeMode(Context ctx) {
        return prefs(ctx).getInt("theme_mode", MODE_SYSTEM);
    }

    public static void setThemeMode(Context ctx, int mode) {
        prefs(ctx).edit().putInt("theme_mode", mode).apply();
    }

    public static boolean hapticsEnabled(Context ctx) {
        return prefs(ctx).getBoolean("haptics", true);
    }

    public static void setHapticsEnabled(Context ctx, boolean enabled) {
        prefs(ctx).edit().putBoolean("haptics", enabled).apply();
    }

    public static boolean fullScreenPreferred(Context ctx) {
        return prefs(ctx).getBoolean("fullscreen", false);
    }

    public static void setFullScreenPreferred(Context ctx, boolean enabled) {
        prefs(ctx).edit().putBoolean("fullscreen", enabled).apply();
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Soft tinted background matching the current theme. */
    public int tint(int color) {
        return withAlpha(color, dark ? 0x2a : 0x1e);
    }

    public int softTint(int color) {
        return withAlpha(color, dark ? 0x1a : 0x12);
    }

    public static int withAlpha(int color, int alpha) {
        return Color.argb(Math.max(0, Math.min(255, alpha)),
                Color.red(color), Color.green(color), Color.blue(color));
    }
}
