package io.github.xleaptic;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Orbit Health 2.0 Sheet & Page-Sheet container:
 * - Detail views open as edge-to-edge iOS Page Sheets (100% width, top rounded corners,
 *   safe-area bottom insets, swipe-down-to-dismiss with spring physics).
 * - Bottom sheets / Action sheets / Confirm sheets unify all secondary interactions.
 */
public final class GlassDetailDialog {
    public interface Content { void build(LinearLayout content); }

    private static Dialog activeDialog;
    private static LinearLayout activeContent;
    private static ScrollView activeScroll;
    private static Content activeBody;
    private static Runnable activeClose;
    private static boolean refreshing;

    private GlassDetailDialog() { }

    static boolean isRefreshing() { return refreshing; }

    public static void closeActive() {
        if (activeDialog != null && activeDialog.isShowing() && activeClose != null) activeClose.run();
    }

    public static void refresh() {
        if (activeDialog == null || !activeDialog.isShowing() || activeContent == null) return;
        int position = activeScroll.getScrollY();
        refreshing = true;
        try {
            activeContent.removeAllViews();
            activeBody.build(activeContent);
        } finally {
            refreshing = false;
        }
        activeScroll.post(() -> activeScroll.scrollTo(0, position));
    }

    public static void show(Ui ui, View anchor, String title, Content body) {
        showInternal(ui, anchor, title, null, body, false);
    }

    public static void show(Ui ui, View anchor, String title, String subtitle, Content body) {
        showInternal(ui, anchor, title, subtitle, body, false);
    }

    public static Dialog showBottomSheet(Ui ui, String title, String subtitle, Content body) {
        return showInternal(ui, null, title, subtitle, body, true);
    }

    public static Dialog showActionSheet(Ui ui, String title, String subtitle, String[] items,
                                         int selectedIndex, java.util.function.IntConsumer onSelect) {
        final Dialog[] holder = new Dialog[1];
        holder[0] = showBottomSheet(ui, title, subtitle, content -> {
            LinearLayout list = ui.card();
            ui.pad(list, 0, 4);
            for (int i = 0; i < items.length; i++) {
                final int idx = i;
                boolean selected = idx == selectedIndex;
                LinearLayout row = ui.row();
                ui.pad(row, 16, 14);
                TextView label = ui.text(items[i], 15, selected ? ui.t.red : ui.t.ink, selected);
                ui.flex(row, label);
                if (selected) row.addView(ui.text("✓", 16, ui.t.red, true));
                row.setOnClickListener(v -> {
                    ui.hapticTick(v);
                    if (holder[0] != null) holder[0].dismiss();
                    onSelect.accept(idx);
                });
                list.addView(row, new LinearLayout.LayoutParams(-1, -2));
                if (i + 1 < items.length) {
                    View div = ui.divider();
                    LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-1, Math.max(1, Math.round(ui.dpf(0.6f))));
                    dlp.setMargins(ui.dp(16), 0, 0, 0);
                    list.addView(div, dlp);
                }
            }
            content.addView(list);
            ui.gap(content, 10);
            content.addView(ui.button("取消", false, () -> {
                if (holder[0] != null) holder[0].dismiss();
            }));
        });
        return holder[0];
    }

    public static Dialog showConfirmSheet(Ui ui, String title, String message, String confirmLabel,
                                          boolean destructive, Runnable onConfirm) {
        final Dialog[] holder = new Dialog[1];
        holder[0] = showBottomSheet(ui, title, null, content -> {
            if (message != null && !message.isEmpty()) {
                LinearLayout box = ui.card();
                box.addView(ui.text(message, 14, ui.t.inkMuted, false));
                content.addView(box);
                ui.gap(content, 14);
            }
            LinearLayout actions = ui.row();
            ui.flex(actions, ui.button("取消", false, () -> {
                if (holder[0] != null) holder[0].dismiss();
            }));
            ui.gap(actions, 10);
            int bg = destructive ? ui.t.red : ui.t.green;
            ui.flex(actions, ui.accentButton(confirmLabel, bg, 0xffffffff, () -> {
                if (holder[0] != null) holder[0].dismiss();
                onConfirm.run();
            }));
            content.addView(actions);
        });
        return holder[0];
    }

    @SuppressLint("ClickableViewAccessibility")
    private static Dialog showInternal(Ui ui, View anchor, String title, String subtitle, Content body, boolean bottomSheet) {
        final Runnable[] close = new Runnable[1];
        Dialog dialog = new Dialog(ui.ctx) {
            @SuppressLint("GestureBackNavigation")
            @Override public void onBackPressed() {
                if (close[0] != null) close[0].run(); else dismiss();
            }
        };
        close[0] = dialog::dismiss;
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        RectF source = new RectF();
        if (anchor != null) {
            int[] loc = new int[2];
            anchor.getLocationOnScreen(loc);
            source.set(loc[0], loc[1], loc[0] + anchor.getWidth(), loc[1] + anchor.getHeight());
        }

        FrameLayout root = new FrameLayout(ui.ctx);
        root.setBackgroundColor(Color.TRANSPARENT);

        LinearLayout sheet = ui.col();
        GradientDrawable sheetBg = new GradientDrawable();
        sheetBg.setColor(ui.t.bgSheet);
        float r = ui.dpf(26);
        sheetBg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        sheetBg.setStroke(Math.max(1, Math.round(ui.dpf(0.5f))), ui.t.borderHairline);
        sheet.setBackground(sheetBg);
        sheet.setClipToOutline(true);
        sheet.setElevation(ui.dp(24));

        // Top drag handle pill
        LinearLayout handleWrap = ui.row();
        handleWrap.setGravity(Gravity.CENTER);
        handleWrap.setPadding(0, ui.dp(10), 0, ui.dp(2));
        View handle = new View(ui.ctx);
        handle.setBackground(ui.shape(ui.t.dark ? 0xff48484a : 0xffc7c7cc, 999));
        handleWrap.addView(handle, ui.dp(40), ui.dp(4));
        sheet.addView(handleWrap);

        // Compact iOS Page-Sheet Header
        LinearLayout header = ui.row();
        ui.pad(header, 18, 10);
        LinearLayout titleCol = ui.col();
        titleCol.addView(ui.display(title, bottomSheet ? 20 : 22, ui.t.ink));
        if (subtitle != null && !subtitle.isEmpty()) {
            ui.gap(titleCol, 2);
            titleCol.addView(ui.text(subtitle, 12, ui.t.inkMuted, false));
        }
        ui.flex(header, titleCol);

        LinearLayout closeButton = ui.row();
        closeButton.setGravity(Gravity.CENTER);
        closeButton.setBackground(ui.shape(ui.t.bgSurface2, 999));
        closeButton.addView(ui.text("✕", 13, ui.t.inkMuted, true));
        closeButton.setContentDescription("关闭");
        header.addView(closeButton, ui.dp(32), ui.dp(32));
        sheet.addView(header);

        sheet.addView(ui.divider());

        ScrollView scroll = new ScrollView(ui.ctx);
        scroll.setClipToPadding(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_ALWAYS);
        final LinearLayout content = ui.col();
        final int baseBottomPad = ui.dp(28);
        content.setPadding(ui.dp(16), ui.dp(14), ui.dp(16), baseBottomPad);
        body.build(content);
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));

        // Apply bottom navigation-bar safe-area insets cleanly on Android 11+
        if (Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
                content.setPadding(ui.dp(16), ui.dp(14), ui.dp(16), baseBottomPad + bars.bottom);
                if (!bottomSheet) {
                    FrameLayout.LayoutParams slp = (FrameLayout.LayoutParams) sheet.getLayoutParams();
                    int topMargin = Math.max(ui.dp(18), bars.top + ui.dp(8));
                    if (slp != null && slp.topMargin != topMargin) {
                        slp.topMargin = topMargin;
                        sheet.setLayoutParams(slp);
                    }
                }
                return insets;
            });
        }

        if (!bottomSheet) {
            activeDialog = dialog;
            activeContent = content;
            activeScroll = scroll;
            activeBody = body;
            activeClose = () -> close[0].run();
            dialog.setOnDismissListener(ignored -> {
                if (activeDialog == dialog) {
                    activeDialog = null; activeContent = null; activeScroll = null;
                    activeBody = null; activeClose = null;
                }
            });
            sheet.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        } else {
            sheet.addView(scroll, new LinearLayout.LayoutParams(-1, -2));
        }

        int screenH = ui.ctx.getResources().getDisplayMetrics().heightPixels;
        FrameLayout.LayoutParams lp;
        if (bottomSheet) {
            lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
            scroll.post(() -> {
                int maxH = (int) (screenH * 0.80f);
                if (scroll.getHeight() > maxH) {
                    ViewGroup.LayoutParams slp = scroll.getLayoutParams();
                    slp.height = maxH;
                    scroll.setLayoutParams(slp);
                }
            });
        } else {
            // Edge-to-edge full-width iOS Page Sheet
            lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT, Gravity.BOTTOM);
            lp.topMargin = ui.dp(34);
        }
        root.addView(sheet, lp);
        dialog.setContentView(root);

        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams attrs = window.getAttributes();
            attrs.dimAmount = ui.t.dark ? 0.56f : 0.36f;
            window.setAttributes(attrs);
            window.setWindowAnimations(0);
        }

        sheet.setAlpha(0f);
        close[0] = () -> {
            if (!ValueAnimator.areAnimatorsEnabled()) { dialog.dismiss(); return; }
            sheet.animate().cancel();
            float targetY = bottomSheet ? Math.max(ui.dp(180), sheet.getHeight() * 0.45f) : screenH * 0.25f;
            sheet.animate().alpha(0f).translationY(targetY).setDuration(200)
                    .setInterpolator(new PathInterpolator(0.4f, 0f, 1f, 1f))
                    .withEndAction(dialog::dismiss).start();
        };

        // Smooth swipe-down-to-dismiss on drag handle & header
        View.OnTouchListener dragDismiss = new View.OnTouchListener() {
            float downY;
            @Override public boolean onTouch(View v, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downY = event.getRawY();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dy = Math.max(0, event.getRawY() - downY);
                        sheet.setTranslationY(dy);
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        float total = Math.max(0, event.getRawY() - downY);
                        if (total > ui.dp(92)) {
                            close[0].run();
                        } else {
                            sheet.animate().translationY(0f).setDuration(200)
                                    .setInterpolator(Ui.SPRING_OUT).start();
                        }
                        return true;
                    default:
                        return false;
                }
            }
        };
        handleWrap.setOnTouchListener(dragDismiss);
        header.setOnTouchListener(dragDismiss);

        closeButton.setOnClickListener(v -> { ui.hapticTick(v); close[0].run(); });
        root.setOnClickListener(v -> close[0].run());
        sheet.setOnClickListener(v -> { });

        dialog.show();
        if (Build.VERSION.SDK_INT >= 33) {
            dialog.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, () -> close[0].run());
        }
        if (window != null) {
            window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
        }

        sheet.post(() -> {
            if (!ValueAnimator.areAnimatorsEnabled()) {
                sheet.setAlpha(1f); sheet.setTranslationY(0f); return;
            }
            float startY = bottomSheet
                    ? Math.max(ui.dp(120), sheet.getHeight() * 0.35f)
                    : Math.max(ui.dp(160), source.height() > 0 ? Math.min(screenH * 0.28f, source.top * 0.35f + ui.dp(80)) : screenH * 0.22f);
            sheet.setTranslationY(startY);
            sheet.setAlpha(0.15f);
            sheet.animate().alpha(1f).translationY(0f).setDuration(290)
                    .setInterpolator(Ui.SPRING_OUT).start();
        });
        return dialog;
    }
}
