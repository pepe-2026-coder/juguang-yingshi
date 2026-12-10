package family.libretv.tv;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.animation.DecelerateInterpolator;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;

/** Shared native presentation; no data, navigation or playback state lives here. */
final class PiankeUi {
    static final int ACCENT = 0xFF4FE0FF, INK = 0xFF041622;
    static final int TEXT = 0xFFF3F8FC, TEXT_2 = 0xFFB4C6D6, TEXT_3 = 0xFF7E94A7, WARN = 0xFFFFD58A;
    static final int RADIUS = 16;
    static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);

    // PICO draws its own rectangular hover highlight on the view's render node; the SDK only exposes
    // a Compose-side opt-out. Turn it off per view so the rounded glass states below own the highlight.
    private static final java.lang.reflect.Field RENDER_NODE;
    private static final java.lang.reflect.Method HOVER_OFF;
    static {
        java.lang.reflect.Field field = null; java.lang.reflect.Method method = null;
        try {
            field = View.class.getDeclaredField("mRenderNode"); field.setAccessible(true);
            method = Class.forName("android.graphics.SpaceRenderNode")
                    .getDeclaredMethod("setSpatialHoverDisabled", android.graphics.RenderNode.class, boolean.class);
            method.setAccessible(true);
        } catch (Throwable ignored) { }
        RENDER_NODE = field; HOVER_OFF = method;
        android.util.Log.i("PiankeUi", "system hover opt-out " + (method == null ? "unavailable" : "ready"));
    }
    private static boolean hoverLogged;
    private static void disableSystemHover(View view) {
        if (RENDER_NODE == null || HOVER_OFF == null) return;
        try {
            Object node = RENDER_NODE.get(view);
            if (node != null) HOVER_OFF.invoke(null, node, true);
            if (!hoverLogged) { hoverLogged = true; android.util.Log.i("PiankeUi", "system hover disabled on " + view.getClass().getSimpleName()); }
        } catch (Throwable t) {
            if (!hoverLogged) { hoverLogged = true; android.util.Log.w("PiankeUi", "system hover opt-out failed: " + t); }
        }
    }

    static int dp(Context c, float n) { return Math.round(n * c.getResources().getDisplayMetrics().density); }

    private static int mix(int a, int b, float t) {
        if (t <= 0f) return a;
        if (t >= 1f) return b;
        return (Math.round(Color.alpha(a) + (Color.alpha(b) - Color.alpha(a)) * t) << 24)
                | (Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * t) << 16)
                | (Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * t) << 8)
                | Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t);
    }
    private static int fade(int color, float k) {
        return (Math.round(Color.alpha(color) * Math.max(0f, Math.min(1f, k))) << 24) | (color & 0xFFFFFF);
    }

    /**
     * One stateful material: gradient body, top sheen, hairline edge and a focus glow, all drawn to
     * the rounded shape. Hover and focus cross-fade instead of snapping.
     */
    static final class Surface extends Drawable {
        private final float radius, stroke, ring, glow, idleSheen;
        private final int[] body, hoverBody, activeBody, edge, hoverEdge;
        private final int activeEdge, glowColor;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        private final RectF rect = new RectF();
        private ValueAnimator animator;
        private int alpha = 255;
        private float focus, hover;
        private boolean focused, hovered, pressed, enabled = true;

        /**
         * {@code radius} below zero makes a capsule; colors are {top, bottom} pairs; {@code idleSheen}
         * is how much of the top sheen shows before hover or focus, so clear materials stay clear.
         */
        Surface(Context c, float radius, int[] body, int[] hoverBody, int[] activeBody, int[] edge, int[] hoverEdge, int activeEdge, int glowColor, float idleSheen) {
            this.idleSheen = idleSheen;
            this.radius = radius < 0 ? -1f : dp(c, radius);
            this.stroke = dp(c, 1); this.ring = dp(c, 2); this.glow = dp(c, 9);
            this.body = body; this.hoverBody = hoverBody; this.activeBody = activeBody;
            this.edge = edge; this.hoverEdge = hoverEdge; this.activeEdge = activeEdge; this.glowColor = glowColor;
        }

        @Override public boolean isStateful() { return true; }
        // Owns the focused look, so the framework must not add its rectangular highlight on top.
        @Override public boolean hasFocusStateSpecified() { return true; }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        @Override public void setAlpha(int value) { alpha = value; invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }

        @Override protected boolean onStateChange(int[] state) {
            boolean f = has(state, android.R.attr.state_focused), h = has(state, android.R.attr.state_hovered),
                    p = has(state, android.R.attr.state_pressed), e = has(state, android.R.attr.state_enabled);
            if (f == focused && h == hovered && p == pressed && e == enabled) return false;
            focused = f; hovered = h; pressed = p; enabled = e;
            final float toFocus = f || p ? 1f : 0f, toHover = h ? 1f : 0f;
            if (animator != null) animator.cancel();
            if (getCallback() == null) { focus = toFocus; hover = toHover; return true; }
            final float fromFocus = focus, fromHover = hover;
            animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(150);
            animator.setInterpolator(new DecelerateInterpolator());
            animator.addUpdateListener(a -> {
                float k = (float) a.getAnimatedValue();
                focus = fromFocus + (toFocus - fromFocus) * k; hover = fromHover + (toHover - fromHover) * k;
                invalidateSelf();
            });
            animator.start();
            return true;
        }
        @Override public void jumpToCurrentState() {
            if (animator != null) { animator.cancel(); animator = null; }
            focus = focused || pressed ? 1f : 0f; hover = hovered ? 1f : 0f;
            invalidateSelf();
        }
        private static boolean has(int[] state, int attr) {
            for (int value : state) if (value == attr) return true;
            return false;
        }

        @Override public void draw(Canvas canvas) {
            Rect b = getBounds();
            if (b.width() <= 0 || b.height() <= 0) return;
            float h = b.height(), r = radius < 0 ? h / 2f : Math.min(radius, h / 2f);
            float t = Math.max(focus, pressed ? 1f : 0f), hv = hover * (1f - t), dim = enabled ? 1f : 0.4f;
            float inset = stroke / 2f;
            rect.set(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset);
            Paint p = paint;
            p.setAlpha(alpha);
            p.setStyle(Paint.Style.FILL);
            p.setShader(new LinearGradient(0, b.top, 0, b.bottom, new int[]{
                    fade(mix(mix(body[0], hoverBody[0], hv), activeBody[0], t), dim),
                    fade(mix(mix(body[1], hoverBody[1], hv), activeBody[1], t), dim) }, null, Shader.TileMode.CLAMP));
            canvas.drawRoundRect(rect, r, r, p);
            // Light caught by the upper half, the way a lit pane of glass reads.
            p.setShader(new LinearGradient(0, b.top, 0, b.top + h * 0.6f, new int[]{
                    fade(0x24FFFFFF, dim * (idleSheen + (1f - idleSheen) * Math.max(hv, t))), 0x00FFFFFF }, null, Shader.TileMode.CLAMP));
            canvas.drawRoundRect(rect, r, r, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(stroke);
            p.setShader(new LinearGradient(0, b.top, 0, b.bottom, new int[]{
                    fade(mix(mix(edge[0], hoverEdge[0], hv), activeEdge, t), dim),
                    fade(mix(mix(edge[1], hoverEdge[1], hv), activeEdge, t), dim) }, null, Shader.TileMode.CLAMP));
            canvas.drawRoundRect(rect, r, r, p);
            if (t <= 0.01f || glowColor == 0) return;
            p.setShader(null);
            p.setStrokeWidth(ring);
            p.setColor(fade(activeEdge, t * dim));
            canvas.drawRoundRect(rect, r, r, p);
            // The glow stays inside the bounds: a blur that spills past them is cut into a hard rectangle.
            float halo = glow * 0.35f;
            rect.inset(glow / 2f + halo, glow / 2f + halo);
            p.setStrokeWidth(glow);
            p.setColor(fade(glowColor, 0.6f * t * dim));
            p.setMaskFilter(new BlurMaskFilter(halo, BlurMaskFilter.Blur.NORMAL));
            canvas.drawRoundRect(rect, Math.max(0f, r - glow / 2f - halo), Math.max(0f, r - glow / 2f - halo), p);
            p.setMaskFilter(null);
        }
    }

    /** Frosted capsule for secondary actions. */
    static Drawable glass(Context c) {
        return new Surface(c, -1,
                new int[]{ 0x24FFFFFF, 0x0EFFFFFF }, new int[]{ 0x38FFFFFF, 0x18FFFFFF }, new int[]{ 0x44FFFFFF, 0x20FFFFFF },
                new int[]{ 0x70FFFFFF, 0x18FFFFFF }, new int[]{ 0xA0FFFFFF, 0x30FFFFFF }, 0xFFEFFBFF, ACCENT, 1f);
    }
    /** Lit accent capsule for the one action that matters on a screen. */
    static Drawable primary(Context c) {
        return new Surface(c, -1,
                new int[]{ 0xFF45D9F9, 0xFF0E8DB6 }, new int[]{ 0xFF66E3FF, 0xFF1AA2CE }, new int[]{ 0xFF80EBFF, 0xFF2BB4DD },
                new int[]{ 0xCCFFFFFF, 0x33FFFFFF }, new int[]{ 0xE6FFFFFF, 0x4DFFFFFF }, 0xFFFFFFFF, 0xFF9BEFFF, 1f);
    }
    /** Borderless capsule that only shows its shape under gaze or focus. */
    static Drawable ghost(Context c) {
        return new Surface(c, -1,
                new int[]{ 0x00FFFFFF, 0x00FFFFFF }, new int[]{ 0x1FFFFFFF, 0x0CFFFFFF }, new int[]{ 0x33FFFFFF, 0x14FFFFFF },
                new int[]{ 0x00FFFFFF, 0x00FFFFFF }, new int[]{ 0x40FFFFFF, 0x10FFFFFF }, 0xFFEFFBFF, ACCENT, 0f);
    }
    /** Inset well for text entry; the accent ring marks the caret's home. */
    static Drawable field(Context c) { return field(c, -1); }
    static Drawable field(Context c, float radius) {
        return new Surface(c, radius,
                new int[]{ 0x66000000, 0x40000000 }, new int[]{ 0x73000000, 0x4D000000 }, new int[]{ 0x80000000, 0x59000000 },
                new int[]{ 0x55FFFFFF, 0x14FFFFFF }, new int[]{ 0x80FFFFFF, 0x24FFFFFF }, ACCENT, ACCENT, 0f);
    }
    /** Rounded slab for list rows and poster cards. */
    static Drawable card(Context c) {
        return new Surface(c, RADIUS,
                new int[]{ 0x00FFFFFF, 0x00FFFFFF }, new int[]{ 0x1AFFFFFF, 0x0AFFFFFF }, new int[]{ 0x2BFFFFFF, 0x12FFFFFF },
                new int[]{ 0x00FFFFFF, 0x00FFFFFF }, new int[]{ 0x55FFFFFF, 0x18FFFFFF }, 0xFFEFFBFF, ACCENT, 0f);
    }
    /** Solid slab that still owns a rounded outline, for panels that cast a shadow. */
    static Drawable panel(Context c) {
        return new Surface(c, RADIUS,
                new int[]{ 0x1FFFFFFF, 0x0DFFFFFF }, new int[]{ 0x29FFFFFF, 0x12FFFFFF }, new int[]{ 0x33FFFFFF, 0x18FFFFFF },
                new int[]{ 0x4DFFFFFF, 0x10FFFFFF }, new int[]{ 0x70FFFFFF, 0x20FFFFFF }, 0xFFEFFBFF, ACCENT, 1f);
    }
    /** Quiet capsule for metadata: year, region, genre. */
    static Drawable chip(Context c) {
        return new Surface(c, -1,
                new int[]{ 0x12FFFFFF, 0x06FFFFFF }, new int[]{ 0x12FFFFFF, 0x06FFFFFF }, new int[]{ 0x12FFFFFF, 0x06FFFFFF },
                new int[]{ 0x4DFFFFFF, 0x14FFFFFF }, new int[]{ 0x4DFFFFFF, 0x14FFFFFF }, 0x4DFFFFFF, 0, 0.5f);
    }

    static GradientDrawable surface(Context c, int color, int radius) {
        GradientDrawable d = new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(c, radius)); return d;
    }
    /** Hairline drawn over rounded content so dark posters keep a crisp edge. */
    static Drawable hairline(Context c, int radius) {
        GradientDrawable d = new GradientDrawable(); d.setColor(0x00000000); d.setCornerRadius(dp(c, radius));
        d.setStroke(dp(c, 1), 0x30FFFFFF); return d;
    }

    /** Gaze hover and d-pad focus both follow the rounded shape, including the system-drawn highlight. */
    static void roundOutline(View view, float radius) {
        final Context c = view.getContext();
        view.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View target, Outline outline) {
                float r = radius < 0 ? target.getHeight() / 2f : dp(c, radius);
                outline.setRoundRect(0, 0, target.getWidth(), target.getHeight(), r);
            }
        });
        view.invalidateOutline();
        disableSystemHover(view);
    }

    /** Capsule action with a tinted leading icon; the caller owns click and focus side effects. */
    static Button button(Context c, CharSequence text, Drawable background, int textColor, int icon) {
        Button b = new Button(c);
        b.setText(text); b.setTextSize(15); b.setTextColor(textColor); b.setTypeface(MEDIUM);
        b.setAllCaps(false); b.setIncludeFontPadding(false); b.setLetterSpacing(0.02f);
        b.setFocusableInTouchMode(true);
        b.setGravity(Gravity.CENTER); b.setMinHeight(dp(c, 46)); b.setMinWidth(0); b.setMinimumWidth(0);
        b.setPadding(dp(c, 20), 0, dp(c, 20), 0);
        b.setStateListAnimator(null);
        b.setBackground(background);
        if (icon != 0) {
            b.setCompoundDrawablesWithIntrinsicBounds(icon(c, icon, textColor), null, null, null);
            b.setCompoundDrawablePadding(dp(c, 8));
        }
        roundOutline(b, -1);
        return b;
    }
    /** Lifts and enlarges a target a little while it holds focus. */
    static void lift(View view, boolean focused) {
        view.animate().scaleX(focused ? 1.04f : 1f).scaleY(focused ? 1.04f : 1f)
                .translationZ(focused ? dp(view.getContext(), 6) : 0)
                .setDuration(140).setInterpolator(new DecelerateInterpolator()).start();
    }
    static Drawable icon(Context c, int resource, int color) {
        Drawable d = c.getDrawable(resource).mutate();
        d.setColorFilter(color, PorterDuff.Mode.SRC_IN);
        return d;
    }

    /**
     * Full-screen stage: deep blue wash, a cyan spotlight from above, a cool bloom from the corner,
     * a soft vignette and fine grain, so the large gradients never band.
     *
     * <p>It is a plain background drawable on purpose: the window format is translucent, and on a
     * headset a wash painted by a child view left the window see-through.
     */
    static Drawable stage(Context c) {
        GradientDrawable base = new GradientDrawable();
        base.setColors(new int[]{ 0xFF133656, 0xFF0C2439, 0xFF07141F }, new float[]{ 0f, 0.55f, 1f });
        GradientDrawable bloom = radial(0.5f, -0.12f, dp(c, 790), new int[]{ 0x662AD6FA, 0x262AD6FA, 0x002AD6FA }, new float[]{ 0f, 0.4f, 1f });
        GradientDrawable corner = radial(0.06f, 1.04f, dp(c, 640), new int[]{ 0x386B8CFF, 0x006B8CFF }, null);
        GradientDrawable vignette = radial(0.5f, 0.5f, dp(c, 735), new int[]{ 0x00000000, 0x00000000, 0x59000000 }, new float[]{ 0f, 0.6f, 1f });
        return new LayerDrawable(new Drawable[]{ base, bloom, corner, vignette, new Grain() });
    }
    private static GradientDrawable radial(float centerX, float centerY, int radius, int[] colors, float[] offsets) {
        GradientDrawable d = new GradientDrawable();
        d.setGradientType(GradientDrawable.RADIAL_GRADIENT); d.setGradientCenter(centerX, centerY); d.setGradientRadius(radius);
        d.setColors(colors, offsets); return d;
    }
    /** Fine grain laid over the wash. */
    private static final class Grain extends Drawable {
        private final Paint paint = new Paint();
        Grain() {
            int size = 128;
            int[] pixels = new int[size * size];
            java.util.Random random = new java.util.Random(7);
            for (int i = 0; i < pixels.length; i++) pixels[i] = (random.nextInt(20) << 24) | (random.nextBoolean() ? 0xFFFFFF : 0);
            paint.setShader(new BitmapShader(Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT));
        }
        @Override public void draw(Canvas canvas) { canvas.drawRect(getBounds(), paint); }
        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    static ImageView brand(Context c, int size) {
        ImageView v = new ImageView(c); v.setImageResource(R.drawable.juguang_mark); v.setScaleType(ImageView.ScaleType.FIT_CENTER);
        v.setContentDescription("聚光影视");
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(c, size), dp(c, size)));
        return v;
    }
    private PiankeUi() { }
}
