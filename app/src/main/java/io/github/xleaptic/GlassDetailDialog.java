package io.github.xleaptic;

import android.animation.ValueAnimator;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;

/** A detail surface that spatially expands from, and collapses back to, its source metric card. */
final class GlassDetailDialog {
    interface Content { void build(LinearLayout content); }
    private static Dialog activeDialog;
    private static LinearLayout activeContent;
    private static ScrollView activeScroll;
    private static Content activeBody;
    private static Runnable activeClose;
    private static boolean refreshing;
    private GlassDetailDialog() { }

    static boolean isRefreshing() { return refreshing; }

    static void closeActive() {
        if (activeDialog != null && activeDialog.isShowing() && activeClose != null) activeClose.run();
    }

    static void refresh() {
        if (activeDialog == null || !activeDialog.isShowing() || activeContent == null) return;
        int position = activeScroll.getScrollY();
        refreshing = true;
        try {
            activeContent.removeAllViews(); activeBody.build(activeContent);
        } finally { refreshing = false; }
        activeScroll.post(() -> activeScroll.scrollTo(0, position));
    }

    static void show(Ui ui, View anchor, String title, Content body) {
        final Runnable[] close = new Runnable[1];
        Dialog dialog = new Dialog(ui.ctx) {
            @android.annotation.SuppressLint("GestureBackNavigation")
            @Override public void onBackPressed() { if (close[0] != null) close[0].run(); else dismiss(); }
        };
        close[0] = dialog::dismiss;
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        RectF source = new RectF();
        int[] anchorLocation = new int[2]; anchor.getLocationOnScreen(anchorLocation);
        source.set(anchorLocation[0], anchorLocation[1],
                anchorLocation[0] + anchor.getWidth(), anchorLocation[1] + anchor.getHeight());

        FrameLayout root = new FrameLayout(ui.ctx); root.setBackgroundColor(Color.TRANSPARENT);
        LinearLayout sheet = ui.col();
        sheet.setBackground(ui.shape(Ui.SURFACE, 30)); sheet.setClipToOutline(true);
        sheet.setElevation(ui.dp(28));
        if (Build.VERSION.SDK_INT >= 28) {
            sheet.setOutlineAmbientShadowColor(0x90000000); sheet.setOutlineSpotShadowColor(0xb0000000);
        }
        LinearLayout header = ui.row(); ui.pad(header, 18, 14);
        header.addView(ui.display(title, 29, Ui.INK)); ui.flex(header, new View(ui.ctx));
        LinearLayout closeButton = ui.row();
        closeButton.setGravity(Gravity.CENTER); closeButton.setBackground(ui.shape(Ui.SURFACE_2, 24));
        closeButton.addView(ui.text("×", 23, Ui.INK, false));
        header.addView(closeButton, ui.dp(44), ui.dp(44)); sheet.addView(header);
        View divider = new View(ui.ctx); divider.setBackgroundColor(Ui.LINE);
        sheet.addView(divider, new LinearLayout.LayoutParams(-1, ui.dp(1)));

        ScrollView scroll = new ScrollView(ui.ctx); scroll.setClipToPadding(false);
        LinearLayout content = ui.col(); content.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(24));
        body.build(content); scroll.addView(content);
        activeDialog = dialog; activeContent = content; activeScroll = scroll; activeBody = body;
        activeClose = () -> close[0].run();
        dialog.setOnDismissListener(ignored -> {
            if (activeDialog == dialog) {
                activeDialog = null; activeContent = null; activeScroll = null; activeBody = null; activeClose = null;
            }
        });
        sheet.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        int width = ui.ctx.getResources().getDisplayMetrics().widthPixels - ui.dp(28);
        int height = (int) (ui.ctx.getResources().getDisplayMetrics().heightPixels * .90f);
        FrameLayout.LayoutParams size = new FrameLayout.LayoutParams(width, height, Gravity.CENTER);
        root.addView(sheet, size); dialog.setContentView(root);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams attributes = window.getAttributes(); attributes.dimAmount = .58f;
            window.setAttributes(attributes); window.setWindowAnimations(0);
        }

        final float[] initial = new float[4]; final boolean[] laidOut = {false};
        sheet.setPivotX(0); sheet.setPivotY(0); sheet.setAlpha(0f);
        close[0] = () -> {
            if (!ValueAnimator.areAnimatorsEnabled() || !laidOut[0]) { dialog.dismiss(); return; }
            sheet.animate().cancel();
            sheet.animate().alpha(0f).scaleX(initial[0]).scaleY(initial[1])
                    .translationX(initial[2]).translationY(initial[3]).setDuration(230)
                    .setInterpolator(new PathInterpolator(.4f, 0f, 1f, 1f)).withEndAction(dialog::dismiss).start();
        };
        closeButton.setOnClickListener(v -> close[0].run());
        root.setOnClickListener(v -> close[0].run()); sheet.setOnClickListener(v -> { });

        dialog.show();
        if (Build.VERSION.SDK_INT >= 33) dialog.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, () -> close[0].run());
        if (window != null) window.setLayout(WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT);
        sheet.post(() -> {
            int[] target = new int[2]; sheet.getLocationOnScreen(target);
            float targetWidth = Math.max(1, sheet.getWidth()), targetHeight = Math.max(1, sheet.getHeight());
            initial[0] = Math.max(.04f, source.width() / targetWidth);
            initial[1] = Math.max(.04f, source.height() / targetHeight);
            initial[2] = source.left - target[0]; initial[3] = source.top - target[1];
            laidOut[0] = true;
            if (!ValueAnimator.areAnimatorsEnabled()) { sheet.setAlpha(1f); return; }
            sheet.setScaleX(initial[0]); sheet.setScaleY(initial[1]);
            sheet.setTranslationX(initial[2]); sheet.setTranslationY(initial[3]); sheet.setAlpha(.72f);
            sheet.animate().alpha(1f).scaleX(1f).scaleY(1f).translationX(0f).translationY(0f)
                    .setDuration(360).setInterpolator(new PathInterpolator(.22f, 1f, .36f, 1f)).start();
        });
    }
}
