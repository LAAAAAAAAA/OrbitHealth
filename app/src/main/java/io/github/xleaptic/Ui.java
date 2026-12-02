package io.github.xleaptic;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

final class Ui {
    static final int PAPER = 0xfff5f5ef, INK = 0xff17392e, MUTED = 0xff53665c, GREEN = 0xff1b694e,
            FOREST = 0xff173f33, MINT = 0xffd7ecb5, WHITE = 0xffffffff, LINE = 0xffd3dcd1, PALE = 0xffe8eee5;
    final Context ctx;
    Ui(Context ctx) { this.ctx = ctx; }
    int dp(int n) { return Math.round(ctx.getResources().getDisplayMetrics().density * n); }
    GradientDrawable shape(int color, int radius) {
        GradientDrawable d = new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(radius)); return d;
    }
    LinearLayout col() { LinearLayout l = new LinearLayout(ctx); l.setOrientation(LinearLayout.VERTICAL); return l; }
    LinearLayout row() { LinearLayout l = new LinearLayout(ctx); l.setGravity(Gravity.CENTER_VERTICAL); return l; }
    void pad(View v, int x, int y) { v.setPadding(dp(x), dp(y), dp(x), dp(y)); }
    void gap(LinearLayout parent, int n) {
        View v = new View(ctx);
        parent.addView(v, dp(n), dp(n));
    }
    TextView text(String value, int sp, int color, boolean bold) {
        TextView v = new TextView(ctx); v.setText(value); v.setTextSize(sp); v.setTextColor(color);
        if (bold) v.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return v;
    }
    void flex(LinearLayout row, View child) { row.addView(child, new LinearLayout.LayoutParams(0,-2,1)); }
    void section(LinearLayout parent, String title) {
        gap(parent, 20); parent.addView(text(title, 19, INK, true)); gap(parent, 8);
    }
    void click(View v, Runnable action, int color, int radius) {
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(0x267f947f), shape(color,radius), null));
        v.setOnClickListener(w -> action.run());
    }
    Button button(String label, boolean primary, Runnable action) {
        Button b = new Button(ctx); b.setAllCaps(false); b.setText(label); b.setTextSize(15);
        b.setTextColor(primary ? WHITE : INK); b.setMinHeight(dp(48)); b.setMinimumHeight(dp(48));
        pad(b, 12, 6); b.setStateListAnimator(null); click(b, action, primary ? GREEN : PALE, 12);
        return b;
    }
    void enable(View v, boolean on) { v.setEnabled(on); v.setAlpha(on ? 1f : .48f); }
}
