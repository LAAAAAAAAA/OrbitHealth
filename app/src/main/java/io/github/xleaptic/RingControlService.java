package io.github.xleaptic;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.app.KeyguardManager;
import android.content.Intent;
import android.graphics.Path;
import android.graphics.Point;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.PowerManager;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.Toast;

import java.util.List;

import io.github.xleaptic.GestureActions.Action;

public final class RingControlService extends AccessibilityService {
    private RingSession session;

    @Override protected void onServiceConnected() {
        if (Build.VERSION.SDK_INT >= 33) setCacheEnabled(false);
        session = RingSession.get(this);
        session.attach(this);
    }

    @Override public boolean onUnbind(Intent intent) {
        if (session != null) session.detach(this);
        return super.onUnbind(intent);
    }

    @Override public void onDestroy() {
        if (session != null) session.detach(this);
        super.onDestroy();
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {}
    @Override public void onInterrupt() {}

    void openApp(Intent launch) {
        if (unlocked() && focusedApp(null, null)) startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    @SuppressWarnings("deprecation") // This is an input display, not a layout inside an activity window.
    void touch(Action action, String camera, int x, int y) {
        if (!unlocked() || (action == Action.SHUTTER && camera == null)) return;
        Display display = getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
        if (display == null) return;
        Point size = new Point();
        display.getRealSize(size);
        int startX = x, endX = x, startY = y, endY = y;
        switch (action) {
            case SWIPE_UP: startX = endX = 50; startY = 75; endY = 25; break;
            case SWIPE_DOWN: startX = endX = 50; startY = 25; endY = 75; break;
            case SWIPE_LEFT: startY = endY = 50; startX = 75; endX = 25; break;
            case SWIPE_RIGHT: startY = endY = 50; startX = 25; endX = 75; break;
            default: break;
        }
        startX = (size.x - 1) * startX / 100;
        endX = (size.x - 1) * endX / 100;
        startY = (size.y - 1) * startY / 100;
        endY = (size.y - 1) * endY / 100;
        Rect area = new Rect(Math.min(startX, endX), Math.min(startY, endY),
                Math.max(startX, endX) + 1, Math.max(startY, endY) + 1);
        if (!focusedApp(area, action == Action.SHUTTER ? camera : null)) return;

        Path path = new Path();
        path.moveTo(startX, startY);
        boolean tap = startX == endX && startY == endY;
        if (!tap) path.lineTo(endX, endY);
        GestureDescription.StrokeDescription stroke = new GestureDescription.StrokeDescription(path, 0, tap ? 65 : 320);
        if (!dispatchGesture(new GestureDescription.Builder().addStroke(stroke).build(), null, null)) {
            Toast.makeText(this, "系统未接受戒指触控", Toast.LENGTH_SHORT).show();
        }
    }

    private boolean unlocked() {
        return getSystemService(PowerManager.class).isInteractive()
                && !getSystemService(KeyguardManager.class).isKeyguardLocked();
    }

    @SuppressWarnings("deprecation") // Window and node recycling still applies on older Android releases.
    private boolean focusedApp(Rect area, String requiredPackage) {
        List<AccessibilityWindowInfo> windows = getWindows();
        try {
            // No cached package: evaluate the current input focus and windows above it at dispatch time.
            Rect bounds = new Rect();
            for (AccessibilityWindowInfo window : windows) {
                if (window.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD) return false;
            }
            for (AccessibilityWindowInfo window : windows) {
                window.getBoundsInScreen(bounds);
                if (!window.isFocused()) {
                    if (area != null && Rect.intersects(bounds, area)) return false;
                    continue;
                }
                if (window.getType() != AccessibilityWindowInfo.TYPE_APPLICATION || window.isInPictureInPictureMode()
                        || (area != null && !bounds.contains(area))) return false;
                AccessibilityNodeInfo root = Build.VERSION.SDK_INT >= 33 ? window.getRoot(0) : window.getRoot();
                if (root == null) return false;
                try {
                    CharSequence name = root.getPackageName();
                    if (name == null) return false;
                    String pkg = name.toString();
                    return (requiredPackage == null || requiredPackage.equals(pkg)) && !isProtectedPackage(pkg);
                } finally {
                    root.recycle();
                }
            }
            return false;
        } finally {
            for (AccessibilityWindowInfo window : windows) window.recycle();
        }
    }

    private static boolean isProtectedPackage(String pkg) {
        return pkg.equals("android") || pkg.equals("com.android.settings")
                || pkg.endsWith(".systemui") || pkg.endsWith(".permissioncontroller")
                || pkg.endsWith(".packageinstaller");
    }
}
