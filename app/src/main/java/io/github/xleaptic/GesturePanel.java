package io.github.xleaptic;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import io.github.xleaptic.GestureActions.Action;
import io.github.xleaptic.ble.RingClient;
import io.github.xleaptic.protocol.Gesture;
import io.github.xleaptic.protocol.RingTouch;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** Unified Glass Bottom Sheet gesture mapper and live ring touch preview. */
final class GesturePanel {
    private final Activity activity;
    private final RingSession session;
    private final RingClient ring;
    private final Supplier<String> activeRing;
    private final BooleanSupplier ready;
    private final SharedPreferences preferences;
    private Ui ui;
    private Dialog panel, editor;
    private TextView stateText, preview;
    private Button modeButton, permissionButton;
    private LinearLayout rows;
    private String editing;
    private Integer observed;
    private long generation;

    GesturePanel(Activity activity, RingSession session, Supplier<String> activeRing, BooleanSupplier ready) {
        this.activity = activity;
        this.session = session;
        ring = session.client;
        this.activeRing = activeRing;
        this.ready = ready;
        ui = new Ui(activity);
        preferences = GestureActions.preferences(activity);
    }

    void close() {
        generation++;
        if (editor != null && editor.isShowing()) editor.dismiss();
        if (panel != null && panel.isShowing()) {
            ring.clearPendingGestures();
            panel.dismiss();
        }
    }

    private void toast(String text) {
        if (!activity.isDestroyed()) Toast.makeText(activity, text, Toast.LENGTH_LONG).show();
    }

    private static String label(Gesture gesture) {
        switch (gesture) {
            case SWIPE_UP: return "上滑";
            case SWIPE_DOWN: return "下滑";
            case SINGLE_TAP: return "单击";
            case DOUBLE_TAP: return "双击";
            case TRIPLE_TAP: return "三击";
            case LONG_PRESS: return "长按";
            default: throw new AssertionError(gesture);
        }
    }

    private Action action(String address, Gesture gesture) {
        return GestureActions.action(preferences, address + "." + gesture);
    }

    private boolean enabled(String address) { return GestureActions.enabled(preferences, address); }

    private boolean visible(long token) {
        return token == generation && panel != null && panel.isShowing() && editing.equals(activeRing.get());
    }

    void open() {
        ui = new Ui(activity);
        ring.clearPendingGestures();
        editing = activeRing.get();
        final long token = ++generation;
        observed = null;

        panel = GlassDetailDialog.showBottomSheet(ui, "手势与动作",
                "此页实时预览触控手势，关闭后在任意界面执行绑定动作", content -> {
            LinearLayout statusCard = ui.card();
            stateText = ui.text("正在读取戒指触控模式…", 13, ui.t.inkMuted, false);
            statusCard.addView(stateText);
            ui.gap(statusCard, 10);
            modeButton = ui.accentButton("启用自定义手势", ui.t.purple, 0xffffffff, this::toggle);
            ui.enable(modeButton, false);
            statusCard.addView(modeButton);
            ui.gap(statusCard, 8);
            permissionButton = ui.button("", false,
                    () -> activity.startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
            updatePermission();
            statusCard.addView(permissionButton);
            content.addView(statusCard);
            ui.gap(content, 10);

            // Live gesture preview indicator
            LinearLayout liveBox = ui.card();
            LinearLayout liveRow = ui.row();
            liveRow.addView(new FitnessIconView(activity, FitnessIconView.Kind.GESTURE, ui.t.purple), ui.dp(32), ui.dp(32));
            ui.gap(liveRow, 10);
            preview = ui.text("等待戒指手势触发…", 13, ui.t.inkMuted, true);
            ui.flex(liveRow, preview);
            liveBox.addView(liveRow);
            content.addView(liveBox);
            ui.gap(content, 12);

            rows = ui.card();
            ui.pad(rows, 0, 4);
            renderRows();
            content.addView(rows);
            ui.gap(content, 8);
            content.addView(ui.text("跨应用控制需在系统无障碍中开启「"
                    + activity.getString(R.string.ring_control_label) + "」。", 11, ui.t.inkSubtle, false));
        });
        panel.setOnDismissListener(dialog -> { if (generation == token) ring.clearPendingGestures(); });
        ring.readGestureMode(mode -> {
            if (!visible(token)) return;
            observed = mode;
            updateMode();
        });
    }

    void updatePermission() {
        if (permissionButton != null) {
            permissionButton.setText(session.canControlOtherApps()
                    ? "跨应用控制已开启 · 系统设置" : "开启跨应用无障碍控制");
        }
    }

    private void updateMode() {
        boolean claimed = enabled(editing);
        boolean recovery = preferences.contains(editing + ".previous") && !claimed;
        if (observed == null) {
            stateText.setText("无法读取戒指模式，请重新连接后再试。");
            ui.enable(modeButton, false);
            return;
        }
        if (claimed && observed != RingTouch.EVENT_MODE) {
            preferences.edit().remove(editing + ".enabled").remove(editing + ".previous").apply();
            session.setChangingMode(false);
            claimed = false;
        }
        stateText.setText(claimed
                ? "自定义手势已启用。连续 5 分钟无触控会自动休眠，双击触控区即可唤醒。"
                : recovery ? "上次切换未确认，可恢复先前模式。"
                : "启用后戒指将发送手势事件；停用可随时恢复原触控模式。");
        modeButton.setText(claimed || recovery ? "停用并恢复原模式" : "启用自定义手势");
        ui.enable(modeButton, true);
    }

    private void toggle() {
        if (!ready.getAsBoolean() || observed == null || !editing.equals(activeRing.get())) {
            toast("请重新连接戒指"); return;
        }
        final String address = editing;
        final long token = generation;
        ui.enable(modeButton, false);
        ring.readGestureMode(current -> {
            if (!visible(token)) return;
            if (current == null) { observed = null; updateMode(); return; }
            boolean enabling = !preferences.contains(address + ".previous") && !enabled(address);
            int target;
            if (enabling) {
                preferences.edit().putInt(address + ".previous", current).apply();
                target = RingTouch.EVENT_MODE;
            } else {
                target = preferences.getInt(address + ".previous", current);
                if (current != RingTouch.EVENT_MODE && current != 0) target = current;
            }
            final int requested = target;
            session.setChangingMode(true);
            java.util.function.Consumer<Boolean> done = ok -> {
                if (ok) {
                    SharedPreferences.Editor edit = preferences.edit();
                    if (enabling) edit.putBoolean(address + ".enabled", true)
                            .putBoolean(address + ".user_disabled", false);
                    else edit.remove(address + ".enabled").remove(address + ".previous")
                            .putBoolean(address + ".user_disabled", true);
                    edit.apply();
                }
                session.setChangingMode(false);
                if (visible(token)) {
                    observed = ok ? requested : null;
                    updateMode();
                    if (!ok) stateText.setText("戒指未确认切换，请重新打开此页恢复。");
                }
            };
            if (current == requested) done.accept(true);
            else ring.writeGestureMode(requested, done);
        });
    }

    private void renderRows() {
        rows.removeAllViews();
        Gesture[] all = Gesture.values();
        for (int i = 0; i < all.length; i++) {
            final Gesture gesture = all[i];
            Action selected = action(editing, gesture);
            String key = editing + "." + gesture;
            String value = selected.label;
            if (selected == Action.LAUNCH || selected == Action.BROADCAST
                    || selected == Action.SHUTTER || selected == Action.TAP) {
                value = preferences.getString(key + ".label", value);
            }
            LinearLayout row = ui.row();
            ui.pad(row, 16, 13);
            row.addView(ui.text(label(gesture), 15, ui.t.ink, true));
            ui.flex(row, new View(activity));
            row.addView(ui.text(value, 13, ui.t.inkMuted, false));
            ui.gap(row, 6);
            row.addView(ui.text("›", 16, ui.t.inkSubtle, false));
            row.setOnClickListener(v -> { ui.hapticTick(v); pickAction(gesture); });
            rows.addView(row);
            if (i + 1 < all.length) rows.addView(ui.divider());
        }
    }

    private void pickAction(Gesture gesture) {
        Action[] values = Action.values();
        String[] options = new String[values.length];
        for (int i = 0; i < values.length; i++) options[i] = values[i].label;
        editor = GlassDetailDialog.showActionSheet(ui, label(gesture) + "触发动作", null,
                options, action(editing, gesture).ordinal(), i -> {
                    if (values[i] == Action.LAUNCH || values[i] == Action.SHUTTER) pickApp(gesture, values[i]);
                    else if (values[i] == Action.TAP) pickPosition(gesture, Action.TAP, null, null);
                    else if (values[i] == Action.BROADCAST) pickAutomation(gesture);
                    else save(gesture, values[i], null, null);
                });
    }

    private void save(Gesture gesture, Action selected, String argument, String title) {
        save(gesture, selected, argument, title, null, null);
    }

    private void save(Gesture gesture, Action selected, String argument, String title, Integer x, Integer y) {
        String key = editing + "." + gesture;
        SharedPreferences.Editor change = preferences.edit().putString(key, selected.name())
                .putString(key + ".argument", argument).putString(key + ".label", title);
        if (x != null) change.putInt(key + ".x", x).putInt(key + ".y", y);
        else change.remove(key + ".x").remove(key + ".y");
        change.apply();
        renderRows();
    }

    private void pickApp(Gesture gesture, Action selected) {
        boolean camera = selected == Action.SHUTTER;
        Intent intent = camera ? new Intent(MediaStore.ACTION_IMAGE_CAPTURE)
                : new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        PackageManager pm = activity.getPackageManager();
        Map<String, String> apps = new LinkedHashMap<>();
        pm.queryIntentActivities(intent, camera ? PackageManager.MATCH_DEFAULT_ONLY : 0).stream()
                .sorted(new ResolveInfo.DisplayNameComparator(pm)).forEachOrdered(app ->
                        apps.putIfAbsent(app.activityInfo.packageName, app.loadLabel(pm).toString()));
        if (apps.isEmpty()) {
            toast(camera ? "未找到支持系统拍照的相机应用" : "未找到可打开的应用");
            return;
        }
        String[] packages = apps.keySet().toArray(new String[0]);
        String[] names = apps.values().toArray(new String[0]);
        editor = GlassDetailDialog.showActionSheet(ui, camera ? "选择相机应用" : "选择要打开的应用",
                null, names, -1, i -> {
                    if (camera) pickPosition(gesture, selected, packages[i], names[i]);
                    else save(gesture, selected, packages[i], "打开 " + names[i]);
                });
    }

    private void pickPosition(Gesture gesture, Action selected, String cameraPackage, String cameraName) {
        String key = editing + "." + gesture;
        boolean sameTarget = action(editing, gesture) == selected
                && java.util.Objects.equals(cameraPackage, preferences.getString(key + ".argument", null));
        final Dialog[] holder = new Dialog[1];
        holder[0] = GlassDetailDialog.showBottomSheet(ui,
                cameraPackage == null ? "设置点按位置" : "设置快门位置",
                "坐标从屏幕左上角起算（0–100%）", content -> {
            LinearLayout card = ui.card();
            EditText x = coordinate(card, "横向位置（%）", sameTarget ? preferences.getInt(key + ".x", 50) : 50);
            ui.gap(card, 10);
            EditText y = coordinate(card, "纵向位置（%）", sameTarget ? preferences.getInt(key + ".y", 50) : 50);
            content.addView(card);
            ui.gap(content, 12);
            content.addView(ui.accentButton("保存位置", ui.t.purple, 0xffffffff, () -> {
                Integer h = percent(x), v = percent(y);
                if (h == null || v == null) return;
                String lbl = cameraPackage == null ? selected.label : "快门 · " + cameraName;
                save(gesture, selected, cameraPackage, lbl + "（" + h + "%，" + v + "%）", h, v);
                if (holder[0] != null) holder[0].dismiss();
            }));
        });
        editor = holder[0];
    }

    private EditText coordinate(LinearLayout form, String label, int value) {
        form.addView(ui.text(label, 12, ui.t.inkMuted, true));
        ui.gap(form, 4);
        EditText input = ui.input("0–100", false);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setText(String.format(Locale.getDefault(), "%d", value));
        input.setContentDescription(label);
        form.addView(input);
        return input;
    }

    private static Integer percent(EditText input) {
        try {
            int value = Integer.parseInt(input.getText().toString().trim());
            if (value >= 0 && value <= 100) return value;
        } catch (NumberFormatException ignored) { }
        input.setError("请输入 0–100 的整数");
        return null;
    }

    private void pickAutomation(Gesture gesture) {
        String key = editing + "." + gesture;
        final Dialog[] holder = new Dialog[1];
        holder[0] = GlassDetailDialog.showBottomSheet(ui, "定向发送手势广播",
                "Action: io.github.xleaptic.action.RING_GESTURE (" + gesture.name() + ")", content -> {
            LinearLayout card = ui.card();
            EditText input = ui.input("接收应用包名", false);
            if (action(editing, gesture) == Action.BROADCAST) {
                input.setText(preferences.getString(key + ".argument", ""));
            }
            card.addView(input);
            content.addView(card);
            ui.gap(content, 12);
            content.addView(ui.accentButton("保存", ui.t.purple, 0xffffffff, () -> {
                String pkg = input.getText().toString().trim();
                if (!pkg.matches("[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+")) {
                    input.setError("请输入完整的 Android 包名");
                    return;
                }
                save(gesture, Action.BROADCAST, pkg, "通知 " + pkg);
                if (holder[0] != null) holder[0].dismiss();
            }));
        });
        editor = holder[0];
    }

    boolean preview(String address, Gesture gesture) {
        if (panel != null && panel.isShowing() && editing.equals(address)) {
            preview.setTextColor(ui.t.purple);
            preview.setText("✦ 刚刚识别到「" + label(gesture) + "」  "
                    + LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss")));
            return true;
        }
        return false;
    }
}
