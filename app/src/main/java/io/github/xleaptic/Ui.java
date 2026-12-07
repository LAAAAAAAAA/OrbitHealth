package io.github.xleaptic;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Build;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.InputType;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Apple Fitness-inspired dark surfaces, vivid activity colours and restrained motion. */
final class Ui {
    static final int PAPER = 0xff000000, INK = 0xfff5f5f7, MUTED = 0xff98989f;
    static final int GREEN = 0xff30d158, CYAN = 0xff64d2ff, BLUE = 0xff0a84ff;
    static final int PINK = 0xffff375f, ORANGE = 0xffff9f0a, PURPLE = 0xffbf5af2;
    static final int FOREST = 0xff1c1c1e, MINT = 0xffd1d1d6, WHITE = 0xffffffff;
    static final int LINE = 0xff38383a, PALE = 0xff17374a;
    static final int SURFACE = 0xff1c1c1e, SURFACE_2 = 0xff2c2c2e, DARK = 0xff111113;

    final Context ctx;
    Ui(Context ctx) { this.ctx = ctx; }
    int dp(int n) { return Math.round(ctx.getResources().getDisplayMetrics().density * n); }

    GradientDrawable shape(int color, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color); d.setCornerRadius(dp(radius));
        return d;
    }
    GradientDrawable outline(int color, int radius) {
        GradientDrawable d = shape(color, radius); d.setStroke(dp(1), LINE); return d;
    }
    LinearLayout col() { LinearLayout l = new LinearLayout(ctx); l.setOrientation(LinearLayout.VERTICAL); return l; }
    LinearLayout row() { LinearLayout l = new LinearLayout(ctx); l.setGravity(Gravity.CENTER_VERTICAL); return l; }
    LinearLayout card() {
        LinearLayout card = col(); card.setBackground(outline(SURFACE, 26)); pad(card, 20, 18);
        card.setElevation(dp(1)); return card;
    }
    LinearLayout accentCard() {
        LinearLayout card = col();
        GradientDrawable background = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xff3a1222, 0xff251323, 0xff121d29});
        background.setStroke(dp(1), 0x55ff375f);
        background.setCornerRadius(dp(30)); card.setBackground(background); pad(card, 22, 20);
        card.setElevation(dp(8)); return card;
    }
    private LayerDrawable raised(Drawable face, int radius, int depth, int edgeTop, int edgeBottom) {
        GradientDrawable edge = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{edgeTop, edgeBottom});
        edge.setCornerRadius(dp(radius));
        LayerDrawable layers = new LayerDrawable(new Drawable[]{edge, face});
        layers.setLayerInset(1, 0, 0, 0, dp(depth));
        return layers;
    }
    private LayerDrawable raised(int color, int radius) {
        GradientDrawable face = shape(color, radius);
        boolean dark = isDark(color);
        face.setStroke(dp(1), dark ? 0x24ffffff : 0x40ffffff);
        return raised(face, radius, 2, dark ? 0xff343438 : shade(color, .80f),
                dark ? 0xff080809 : shade(color, .58f));
    }
    private static boolean isDark(int color) {
        return (Color.red(color) * .2126f + Color.green(color) * .7152f + Color.blue(color) * .0722f) < 150;
    }
    private static int shade(int color, float factor) {
        return Color.rgb(Math.round(Color.red(color) * factor), Math.round(Color.green(color) * factor),
                Math.round(Color.blue(color) * factor));
    }
    LinearLayout floatingCard() {
        LinearLayout card = col();
        GradientDrawable glass = new GradientDrawable(); glass.setColor(0xf21c1c1e);
        glass.setCornerRadius(dp(28)); glass.setStroke(dp(1), 0x26ffffff);
        card.setBackground(raised(glass, 28, 3, 0xff2c2c2e, 0xff09090a)); pad(card, 20, 18);
        card.setElevation(dp(14)); card.setTranslationZ(dp(4));
        if (Build.VERSION.SDK_INT >= 28) {
            card.setOutlineAmbientShadowColor(0x80000000);
            card.setOutlineSpotShadowColor(0xa0000000);
        }
        return card;
    }
    void pad(View v, int x, int y) { v.setPadding(dp(x), dp(y), dp(x), dp(y)); }
    void gap(LinearLayout parent, int n) { parent.addView(new View(ctx), dp(n), dp(n)); }
    void flex(LinearLayout row, View child) {
        int height = row.getOrientation() == LinearLayout.HORIZONTAL && child.getClass() == View.class ? 1 : -2;
        row.addView(child, new LinearLayout.LayoutParams(0, height, 1));
    }

    TextView text(String value, int sp, int color, boolean bold) {
        TextView v = new TextView(ctx);
        v.setText(value); v.setTextSize(sp); v.setTextColor(color);
        v.setLineSpacing(0, 1.12f);
        if (bold) v.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return v;
    }
    TextView display(String value, int sp, int color) {
        TextView v = text(value, sp, color, true);
        v.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        v.setLineSpacing(0, 1.04f); return v;
    }
    TextView report(String markdown) { return report(markdown, INK); }
    TextView report(String markdown, int color) {
        TextView view = text("", 15, color, false); view.setLineSpacing(0, 1.22f);
        SpannableStringBuilder content = new SpannableStringBuilder();
        String[] lines = markdown == null ? new String[0] : markdown.replace("\r", "").split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            boolean heading = line.startsWith("## ") || line.startsWith("### ");
            if (heading) line = line.replaceFirst("^#{2,3} +", "");
            else if (line.startsWith("- ")) line = "•  " + line.substring(2);
            int start = content.length(); appendInlineBold(content, line);
            if (heading && content.length() > start) {
                content.setSpan(new TypefaceSpan("sans-serif"), start, content.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                content.setSpan(new StyleSpan(Typeface.BOLD), start, content.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                content.setSpan(new RelativeSizeSpan(1.14f), start, content.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                content.setSpan(new ForegroundColorSpan(color), start, content.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (i + 1 < lines.length) content.append('\n');
        }
        view.setText(content); return view;
    }
    private static void appendInlineBold(SpannableStringBuilder content, String line) {
        int cursor = 0;
        while (cursor < line.length()) {
            int open = line.indexOf("**", cursor);
            if (open < 0) { content.append(line.substring(cursor)); return; }
            int close = line.indexOf("**", open + 2);
            if (close < 0) { content.append(line.substring(cursor)); return; }
            content.append(line, cursor, open); int start = content.length();
            content.append(line, open + 2, close);
            content.setSpan(new StyleSpan(Typeface.BOLD), start, content.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            cursor = close + 2;
        }
    }
    TextView eyebrow(String value) {
        TextView v = text(value.toUpperCase(), 11, CYAN, true); v.setLetterSpacing(.14f); return v;
    }
    TextView badge(String value, boolean active) {
        TextView v = text(value, 12, active ? CYAN : MUTED, true);
        v.setGravity(Gravity.CENTER); pad(v, 10, 5);
        v.setBackground(outline(active ? PALE : SURFACE_2, 30));
        return v;
    }
    EditText input(String hint, boolean decimal) {
        EditText field = new EditText(ctx);
        field.setHint(hint); field.setHintTextColor(0xff8e8e93); field.setTextColor(INK);
        field.setTextSize(16); field.setSingleLine(); field.setPadding(dp(14), dp(12), dp(14), dp(12));
        field.setBackground(outline(SURFACE_2, 12));
        field.setInputType(decimal ? InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL
                : InputType.TYPE_CLASS_TEXT);
        return field;
    }

    void section(LinearLayout parent, String title) {
        gap(parent, 22);
        LinearLayout heading = row();
        View accent = new View(ctx); accent.setBackground(shape(CYAN, 2));
        heading.addView(accent, dp(3), dp(16)); gap(heading, 8);
        heading.addView(display(title, 23, INK));
        parent.addView(heading); gap(parent, 10);
    }

    @SuppressLint("ClickableViewAccessibility")
    void click(View v, Runnable action, int color, int radius) {
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(0x3864d2ff), raised(color, radius),
                shape(0xffffffff, radius)));
        v.setElevation(dp(5)); v.setTranslationZ(dp(2));
        if (Build.VERSION.SDK_INT >= 28) {
            v.setOutlineAmbientShadowColor(0x70000000); v.setOutlineSpotShadowColor(0x88000000);
        }
        v.setOnClickListener(w -> action.run());
        v.setOnTouchListener((view, event) -> {
            if (!ValueAnimator.areAnimatorsEnabled()) return false;
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN)
                view.animate().translationY(dp(2)).scaleX(.975f).scaleY(.975f).setDuration(90).start();
            else if (event.getActionMasked() == MotionEvent.ACTION_UP
                    || event.getActionMasked() == MotionEvent.ACTION_CANCEL)
                view.animate().translationY(0f).scaleX(1f).scaleY(1f).setDuration(140).start();
            return false;
        });
    }
    @SuppressLint("ClickableViewAccessibility")
    void floatingClick(View v, Runnable action) {
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(0x3864d2ff), v.getBackground(),
                shape(0xffffffff, 28)));
        v.setOnClickListener(w -> action.run());
        v.setOnTouchListener((view, event) -> {
            if (!ValueAnimator.areAnimatorsEnabled()) return false;
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN)
                view.animate().translationY(dp(3)).scaleX(.982f).scaleY(.982f).setDuration(90).start();
            else if (event.getActionMasked() == MotionEvent.ACTION_UP
                    || event.getActionMasked() == MotionEvent.ACTION_CANCEL)
                view.animate().translationY(0f).scaleX(1f).scaleY(1f).setDuration(150).start();
            return false;
        });
    }
    Button button(String label, boolean primary, Runnable action) {
        Button b = new Button(ctx);
        b.setAllCaps(false); b.setText(label); b.setTextSize(15);
        b.setTextColor(primary ? 0xff000000 : INK); b.setMinHeight(dp(52)); b.setMinimumHeight(dp(52));
        b.setGravity(Gravity.CENTER); pad(b, 13, 7); b.setStateListAnimator(null);
        click(b, action, primary ? GREEN : SURFACE_2, 26);
        return b;
    }
    void enable(View v, boolean on) { v.setEnabled(on); v.setAlpha(on ? 1f : .42f); }

    void animateIn(View view, int direction) {
        if (!ValueAnimator.areAnimatorsEnabled()) return;
        view.setAlpha(0f); view.setTranslationX(dp(direction * 28)); view.setTranslationY(0);
        view.setScaleX(.985f); view.setScaleY(.985f);
        view.animate().alpha(1f).translationX(0f).translationY(0f).scaleX(1f).scaleY(1f).setDuration(320)
                .setInterpolator(new PathInterpolator(.22f, 1f, .36f, 1f)).start();
    }

    static final class TechBackground extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        @Override public void draw(Canvas c) {
            android.graphics.Rect bounds = getBounds();
            int width = bounds.width(), height = bounds.height();
            paint.setShader(new LinearGradient(0, 0, 0, height, 0xff050507, PAPER, Shader.TileMode.CLAMP));
            c.drawRect(bounds, paint);
            paint.setShader(new RadialGradient(width * .95f, 0, width * .9f,
                    new int[]{0x26ff375f, 0x1230d158, 0x00000000}, null, Shader.TileMode.CLAMP));
            c.drawRect(bounds, paint);
            paint.setShader(null);
        }
        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(android.graphics.ColorFilter filter) { paint.setColorFilter(filter); }
        @Override public int getOpacity() { return android.graphics.PixelFormat.OPAQUE; }
    }
}
