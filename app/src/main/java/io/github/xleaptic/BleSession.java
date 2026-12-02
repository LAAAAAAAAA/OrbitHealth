package io.github.xleaptic;

import java.util.function.BooleanSupplier;

/** Process-wide lease. RingClient and both owners use the main thread. */
final class BleSession {
    private static Runnable background;
    private static Object foreground;
    private static Runnable foregroundCancel;
    private static BooleanSupplier foregroundIdle;

    static void claimForeground(Object owner, Runnable cancel, BooleanSupplier idle) {
        if (foreground == owner) return;
        if (foregroundCancel != null) foregroundCancel.run();
        if (background != null) background.run();
        foreground = owner;
        foregroundCancel = cancel;
        foregroundIdle = idle;
    }

    static void releaseForeground(Object owner) {
        if (foreground == owner) {
            foreground = null;
            foregroundCancel = null;
            foregroundIdle = null;
        }
    }

    static boolean claimBackground(Runnable cancel) {
        if (foregroundIdle != null && foregroundIdle.getAsBoolean()) foregroundCancel.run();
        if (foreground != null || background != null) return false;
        background = cancel;
        return true;
    }

    static void releaseBackground(Runnable cancel) {
        if (background == cancel) background = null;
    }
}
