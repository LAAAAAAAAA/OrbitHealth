package io.github.xleaptic;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.text.InputType;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Orbit Health 2.0 UI factory — Apple Health-inspired Light & OLED Dark surfaces,
 * tabular numerals, restrained tactile motion and hairline depth.
 */
public final class Ui {
    // Legacy dark palette constants kept for cross-package callers
    public static final int PAPER = 0xff000000, INK = 0xfff5f5f7, MUTED = 0xff98989f;
    public static final int GREEN = 0xff30d158, CYAN = 0xff64d2ff, BLUE = 0xff0a84ff;
    public static final int PINK = 0xffff375f, ORANGE = 0xffff9f0a, PURPLE = 0xffbf5af2;
    public static final int FOREST = 0xff1c1c1e, MINT = 0xffd1d1d6, WHITE = 0xffffffff;
    public static final int LINE = 0xff38383a, PALE = 0xff17374a;
    public static final int SURFACE = 0xff1c1c1e, SURFACE_2 = 0xff2c2c2e, DARK = 0xff111113;

    public static final PathInterpolator SPRING_OUT = new PathInterpolator(0.22f, 1f, 0.36f, 1f);

    public final Context ctx;
    public ThemeTokens t;

    public Ui(Context ctx) {
        this.ctx = ctx;
        this.t = ThemeTokens.of(ctx);
    }

    public void reloadTheme() {
        this.t = ThemeTokens.of(ctx);
    }

    public int dp(int n) {
        return Math.round(ctx.getResources().getDisplayMetrics().density * n);
    }

    public float dpf(float n) {
        return ctx.getResources().getDisplayMetrics().density * n;
    }

    public GradientDrawable shape(int color, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dpf(radius));
        return d;
    }

    public GradientDrawable outline(int color, int radius) {
        GradientDrawable d = shape(color, radius);
        d.setStroke(Math.max(1, dp(1) / 2), t.borderHairline);
        return d;
    }

    public GradientDrawable outline(int color, int strokeColor, int radius) {
        GradientDrawable d = shape(color, radius);
        d.setStroke(Math.max(1, Math.round(dpf(0.8f))), strokeColor);
        return d;
    }

    public LinearLayout col() {
        LinearLayout l = new LinearLayout(ctx);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    public LinearLayout row() {
        LinearLayout l = new LinearLayout(ctx);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    /** Primary surface card: pure white with whisper shadow in Light, #1C1C1E hairline in Dark. */
    public LinearLayout card() {
        LinearLayout card = col();
        card.setBackground(outline(t.bgSurface, 20));
        pad(card, 16, 14);
        applyCardElevation(card, 2);
        return card;
    }

    /** Slightly larger hero surface card for Activity Rings / Weight / AI highlights. */
    public LinearLayout heroCard() {
        LinearLayout card = col();
        card.setBackground(outline(t.bgSurface, 24));
        pad(card, 18, 16);
        applyCardElevation(card, 3);
        return card;
    }

    /** Floating interactive card (replaces heavy 1.0 raised pseudo-3D card). */
    public LinearLayout floatingCard() {
        return card();
    }

    /** Soft aurora/health-tinted accent card for Workout & AI Hero. */
    public LinearLayout accentCard() {
        return gradientCard(
                t.dark ? new int[]{0xff2d1322, 0xff1e162e, 0xff141e2e}
                       : new int[]{0xfffff0f4, 0xfff5f1ff, 0xffeef7ff},
                ThemeTokens.withAlpha(t.pink, t.dark ? 0x4a : 0x2e),
                24);
    }

    public LinearLayout gradientCard(int[] colors, int strokeColor, int radius) {
        LinearLayout card = col();
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, colors);
        bg.setCornerRadius(dpf(radius));
        bg.setStroke(Math.max(1, Math.round(dpf(0.8f))), strokeColor);
        card.setBackground(bg);
        pad(card, 18, 16);
        applyCardElevation(card, 3);
        return card;
    }

    private void applyCardElevation(View card, int dpValue) {
        if (!t.dark) {
            card.setElevation(dp(dpValue));
            if (Build.VERSION.SDK_INT >= 28) {
                card.setOutlineAmbientShadowColor(0x14000000);
                card.setOutlineSpotShadowColor(0x1c000000);
            }
        } else {
            card.setElevation(0);
        }
    }

    public void pad(View v, int x, int y) {
        v.setPadding(dp(x), dp(y), dp(x), dp(y));
    }

    public void gap(LinearLayout parent, int n) {
        parent.addView(new View(ctx), dp(n), dp(n));
    }

    public View divider() {
        View v = new View(ctx);
        v.setBackgroundColor(t.divider);
        v.setLayoutParams(new LinearLayout.LayoutParams(-1, Math.max(1, Math.round(dpf(0.6f)))));
        return v;
    }

    public void flex(LinearLayout row, View child) {
        int height = row.getOrientation() == LinearLayout.HORIZONTAL && child.getClass() == View.class ? 1 : -2;
        row.addView(child, new LinearLayout.LayoutParams(0, height, 1));
    }

    public TextView text(String value, int sp, int color, boolean bold) {
        TextView v = new TextView(ctx);
        v.setText(value);
        v.setTextSize(sp);
        v.setTextColor(color);
        v.setLineSpacing(0, 1.18f);
        if (bold) v.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return v;
    }

    public TextView display(String value, int sp, int color) {
        TextView v = text(value, sp, color, true);
        v.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        v.setLineSpacing(0, 1.06f);
        v.setLetterSpacing(-0.02f);
        return v;
    }

    /** Display text with tabular numerals so ticking values never jitter. */
    public TextView tnum(String value, int sp, int color, boolean bold) {
        TextView v = bold ? display(value, sp, color) : text(value, sp, color, false);
        v.setFontFeatureSettings("tnum");
        return v;
    }

    /** Apple Health signature baseline-aligned big value + muted unit (e.g. "72 bpm"). */
    public TextView metricValue(String value, String unit, int valueSp, int valueColor) {
        TextView v = tnum("", valueSp, valueColor, true);
        SpannableStringBuilder sb = new SpannableStringBuilder(value == null ? "—" : value);
        if (unit != null && !unit.isEmpty() && value != null && !"—".equals(value) && !"暂无数据".equals(value)) {
            int start = sb.length();
            sb.append(" ").append(unit);
            sb.setSpan(new RelativeSizeSpan(0.46f), start, sb.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.setSpan(new StyleSpan(Typeface.NORMAL), start, sb.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.setSpan(new ForegroundColorSpan(t.inkMuted), start, sb.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        v.setText(sb);
        return v;
    }

    /** Soft rounded status pill (e.g. "标准", "2/3 闭合", "已脱敏"). */
    public TextView pill(String value, int accentColor) {
        TextView v = text(value, 11, accentColor, true);
        v.setGravity(Gravity.CENTER);
        pad(v, 9, 4);
        v.setBackground(shape(t.tint(accentColor), 999));
        return v;
    }

    public TextView badge(String value, boolean active) {
        return pill(value, active ? t.cyan : t.inkMuted);
    }

    public TextView eyebrow(String value) {
        TextView v = text(value.toUpperCase(), 11, t.inkMuted, true);
        v.setLetterSpacing(0.10f);
        return v;
    }

    public TextView eyebrow(String value, int color) {
        TextView v = text(value.toUpperCase(), 11, color, true);
        v.setLetterSpacing(0.10f);
        return v;
    }

    public void section(LinearLayout parent, String title) {
        section(parent, title, null, null);
    }

    public void section(LinearLayout parent, String title, String actionLabel, Runnable onAction) {
        gap(parent, 18);
        LinearLayout heading = row();
        heading.setPadding(dp(2), 0, dp(2), 0);
        flex(heading, display(title, 20, t.ink));
        if (actionLabel != null && onAction != null) {
            TextView more = text(actionLabel, 13, t.blue, true);
            pad(more, 6, 4);
            more.setOnClickListener(v -> { hapticTick(v); onAction.run(); });
            heading.addView(more);
        }
        parent.addView(heading);
        gap(parent, 10);
    }

    /** Apple Health segmented pill control (e.g. 日 / 周 / 月 / 6月). */
    public LinearLayout segmentedControl(String[] labels, int selectedIndex, java.util.function.IntConsumer onSelect) {
        LinearLayout track = row();
        track.setBackground(shape(t.bgSurface2, 14));
        track.setPadding(dp(3), dp(3), dp(3), dp(3));
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            boolean active = i == selectedIndex;
            TextView item = text(labels[i], 13, active ? t.ink : t.inkMuted, active);
            item.setGravity(Gravity.CENTER);
            pad(item, 6, 7);
            if (active) {
                item.setBackground(outline(t.bgSurface, 11));
                if (!t.dark) item.setElevation(dp(1));
            }
            item.setOnClickListener(v -> {
                if (idx != selectedIndex) {
                    hapticTick(v);
                    onSelect.accept(idx);
                }
            });
            track.addView(item, new LinearLayout.LayoutParams(0, -2, 1));
        }
        return track;
    }

    /** Clean Apple-style inline toggle switch row. */
    public LinearLayout toggleRow(String title, String subtitle, boolean checked, java.util.function.Consumer<Boolean> onToggle) {
        LinearLayout r = row();
        pad(r, 2, 6);
        LinearLayout labels = col();
        labels.addView(text(title, 15, t.ink, true));
        if (subtitle != null && !subtitle.isEmpty()) {
            gap(labels, 2);
            labels.addView(text(subtitle, 12, t.inkMuted, false));
        }
        flex(r, labels);
        gap(r, 12);
        View pill = toggleSwitch(checked);
        r.addView(pill);
        r.setOnClickListener(v -> {
            hapticTick(v);
            onToggle.accept(!checked);
        });
        return r;
    }

    /** Custom drawn sleek iOS-style switch indicator (zero Material dependency). */
    public View toggleSwitch(boolean checked) {
        android.widget.FrameLayout frame = new android.widget.FrameLayout(ctx);
        int w = dp(48), h = dp(28);
        frame.setLayoutParams(new LinearLayout.LayoutParams(w, h));
        frame.setBackground(shape(checked ? t.green : (t.dark ? 0xff3a3a3c : 0xffd1d1d6), 999));
        View thumb = new View(ctx);
        thumb.setBackground(shape(0xffffffff, 999));
        thumb.setElevation(dp(2));
        android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(
                dp(24), dp(24), Gravity.CENTER_VERTICAL | (checked ? Gravity.END : Gravity.START));
        lp.setMargins(dp(2), 0, dp(2), 0);
        frame.addView(thumb, lp);
        return frame;
    }

    public TextView report(String markdown) {
        return report(markdown, t.ink);
    }

    public TextView report(String markdown, int color) {
        TextView view = text("", 15, color, false);
        view.setLineSpacing(0, 1.32f);
        SpannableStringBuilder content = new SpannableStringBuilder();
        String[] lines = markdown == null ? new String[0] : markdown.replace("\r", "").split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            boolean heading = line.startsWith("## ") || line.startsWith("### ");
            if (heading) line = line.replaceFirst("^#{2,3} +", "");
            else if (line.startsWith("- ")) line = "•  " + line.substring(2);
            int start = content.length();
            appendInlineBold(content, line);
            if (heading && content.length() > start) {
                content.setSpan(new TypefaceSpan("sans-serif"), start, content.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                content.setSpan(new StyleSpan(Typeface.BOLD), start, content.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                content.setSpan(new RelativeSizeSpan(1.14f), start, content.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                content.setSpan(new ForegroundColorSpan(color), start, content.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (i + 1 < lines.length) content.append('\n');
        }
        view.setText(content);
        return view;
    }

    private static void appendInlineBold(SpannableStringBuilder content, String line) {
        int cursor = 0;
        while (cursor < line.length()) {
            int open = line.indexOf("**", cursor);
            if (open < 0) { content.append(line.substring(cursor)); return; }
            int close = line.indexOf("**", open + 2);
            if (close < 0) { content.append(line.substring(cursor)); return; }
            content.append(line, cursor, open);
            int start = content.length();
            content.append(line, open + 2, close);
            content.setSpan(new StyleSpan(Typeface.BOLD), start, content.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            cursor = close + 2;
        }
    }

    public EditText input(String hint, boolean decimal) {
        EditText field = new EditText(ctx);
        field.setHint(hint);
        field.setHintTextColor(t.inkSubtle);
        field.setTextColor(t.ink);
        field.setTextSize(15);
        field.setSingleLine();
        field.setPadding(dp(14), dp(12), dp(14), dp(12));
        field.setBackground(outline(t.bgSurface2, 14));
        field.setInputType(decimal ? InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL
                : InputType.TYPE_CLASS_TEXT);
        return field;
    }

    @SuppressLint("ClickableViewAccessibility")
    public void click(View v, Runnable action, int color, int radius) {
        int rippleColor = t.dark ? 0x28ffffff : 0x1a000000;
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(rippleColor), outline(color, radius),
                shape(0xffffffff, radius)));
        v.setOnClickListener(w -> action.run());
        attachPressMotion(v, 0.975f);
    }

    @SuppressLint("ClickableViewAccessibility")
    public void floatingClick(View v, Runnable action) {
        int rippleColor = t.dark ? 0x22ffffff : 0x16000000;
        Drawable bg = v.getBackground();
        if (bg != null) {
            v.setBackground(new RippleDrawable(ColorStateList.valueOf(rippleColor), bg, shape(0xffffffff, 22)));
        }
        v.setOnClickListener(w -> action.run());
        attachPressMotion(v, 0.98f);
    }

    @SuppressLint("ClickableViewAccessibility")
    public void attachPressMotion(View v, float pressedScale) {
        v.setOnTouchListener((view, event) -> {
            if (!ValueAnimator.areAnimatorsEnabled()) return false;
            int a = event.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) {
                view.animate().scaleX(pressedScale).scaleY(pressedScale).setDuration(85)
                        .setInterpolator(SPRING_OUT).start();
            } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                view.animate().scaleX(1f).scaleY(1f).setDuration(170)
                        .setInterpolator(SPRING_OUT).start();
            }
            return false;
        });
    }

    public Button button(String label, boolean primary, Runnable action) {
        return accentButton(label, primary ? t.red : t.bgSurface2, primary ? t.onAccent : t.ink, action);
    }

    public Button accentButton(String label, int bgColor, int textColor, Runnable action) {
        Button b = new Button(ctx);
        b.setAllCaps(false);
        b.setText(label);
        b.setTextSize(15);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setTextColor(textColor);
        b.setMinHeight(dp(48));
        b.setMinimumHeight(dp(48));
        b.setGravity(Gravity.CENTER);
        pad(b, 16, 10);
        b.setStateListAnimator(null);
        int ripple = isDarkColor(bgColor) ? 0x30ffffff : 0x1a000000;
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), shape(bgColor, 16), shape(0xffffffff, 16)));
        b.setOnClickListener(v -> {
            hapticTick(v);
            action.run();
        });
        attachPressMotion(b, 0.97f);
        return b;
    }

    private static boolean isDarkColor(int color) {
        return (Color.red(color) * 0.2126f + Color.green(color) * 0.7152f + Color.blue(color) * 0.0722f) < 155;
    }

    public void enable(View v, boolean on) {
        v.setEnabled(on);
        v.setAlpha(on ? 1f : 0.42f);
    }

    public void hapticTick(View v) {
        if (v != null && ThemeTokens.hapticsEnabled(ctx)) {
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        }
    }

    public void hapticConfirm(View v) {
        if (v != null && ThemeTokens.hapticsEnabled(ctx)) {
            int code = Build.VERSION.SDK_INT >= 30 ? HapticFeedbackConstants.CONFIRM
                    : HapticFeedbackConstants.VIRTUAL_KEY;
            v.performHapticFeedback(code);
        }
    }

    public void animateIn(View view, int direction) {
        if (!ValueAnimator.areAnimatorsEnabled()) return;
        view.setAlpha(0f);
        view.setTranslationX(dp(direction * 22));
        view.setTranslationY(0);
        view.animate().alpha(1f).translationX(0f).setDuration(240)
                .setInterpolator(SPRING_OUT).start();
    }

    public Drawable canvasBackground() {
        return new TechBackground(t);
    }

    static final class TechBackground extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final ThemeTokens tokens;

        TechBackground() {
            this(null);
        }

        TechBackground(ThemeTokens tokens) {
            this.tokens = tokens;
        }

        @Override public void draw(Canvas c) {
            Rect bounds = getBounds();
            int width = bounds.width(), height = bounds.height();
            boolean dark = tokens == null || tokens.dark;
            if (dark) {
                paint.setShader(new LinearGradient(0, 0, 0, height, 0xff050508, 0xff000000, Shader.TileMode.CLAMP));
                c.drawRect(bounds, paint);
                paint.setShader(new RadialGradient(width * 0.92f, 0, Math.max(1f, width * 0.85f),
                        new int[]{0x1cff375f, 0x0e5e5ce6, 0x00000000}, null, Shader.TileMode.CLAMP));
                c.drawRect(bounds, paint);
            } else {
                paint.setShader(null);
                paint.setColor(tokens.bgCanvas);
                c.drawRect(bounds, paint);
                paint.setShader(new RadialGradient(width * 0.88f, 0, Math.max(1f, width * 0.75f),
                        new int[]{0x0dff2d55, 0x085856d6, 0x00f2f2f7}, null, Shader.TileMode.CLAMP));
                c.drawRect(bounds, paint);
            }
            paint.setShader(null);
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); }
        @Override public int getOpacity() { return PixelFormat.OPAQUE; }
    }
}
