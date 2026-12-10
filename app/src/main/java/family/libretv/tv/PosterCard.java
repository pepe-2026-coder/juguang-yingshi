package family.libretv.tv;

import android.content.Context;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** One remote focus target per poster; child labels/images never intercept D-pad navigation. */
final class PosterCard extends LinearLayout {
    Runnable onFocused;
    final ImageView image;
    final TextView title, source, metadata;
    private final TextView badge, tag, speed;
    private final Progress progress;

    PosterCard(Context context, int posterHeight) {
        super(context);
        setOrientation(VERTICAL); setPadding(dp(6), dp(6), dp(6), dp(8));
        setFocusable(true); setFocusableInTouchMode(true); setClickable(true);
        setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
        setBackground(PiankeUi.card(context));
        PiankeUi.roundOutline(this, PiankeUi.RADIUS);

        // Art, badges and progress share one rounded clip so nothing squares off the corners.
        FrameLayout art = new FrameLayout(context);
        art.setClipToOutline(true); PiankeUi.roundOutline(art, 12);
        image = new ImageView(context); image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setBackgroundResource(R.drawable.poster_placeholder);
        art.addView(image, new FrameLayout.LayoutParams(-1, posterHeight));
        badge = tag(context); art.addView(badge, corner(Gravity.TOP | Gravity.START, 8, 8));
        tag = tag(context); art.addView(tag, corner(Gravity.BOTTOM | Gravity.START, 8, 14));
        speed = tag(context); art.addView(speed, corner(Gravity.BOTTOM | Gravity.END, 8, 8));
        progress = new Progress(context);
        art.addView(progress, new FrameLayout.LayoutParams(-1, dp(4), Gravity.BOTTOM));
        addView(art, new LayoutParams(-1, posterHeight));

        title = text(16, PiankeUi.TEXT); title.setTypeface(PiankeUi.MEDIUM);
        title.setMaxLines(1); title.setEllipsize(TextUtils.TruncateAt.END);
        LayoutParams titleParams = new LayoutParams(-1, -2); titleParams.topMargin = dp(10);
        addView(title, titleParams);
        LinearLayout meta = new LinearLayout(context); meta.setOrientation(HORIZONTAL);
        // The source name gives way first; whatever it leaves goes to the trailing note.
        source = text(13, PiankeUi.ACCENT); source.setMaxLines(1); source.setEllipsize(TextUtils.TruncateAt.END);
        source.setMaxWidth(dp(112));
        metadata = text(12, PiankeUi.TEXT_2); metadata.setMaxLines(1); metadata.setEllipsize(TextUtils.TruncateAt.END);
        LayoutParams sourceParams = new LayoutParams(-2, -2); sourceParams.setMarginEnd(dp(8));
        meta.addView(source, sourceParams); meta.addView(metadata, new LayoutParams(0, -2, 1));
        addView(meta, new LayoutParams(-1, -2));

        setOnFocusChangeListener((v, focused) -> {
            animate().scaleX(focused ? 1.03f : 1f).scaleY(focused ? 1.03f : 1f)
                    .translationZ(focused ? dp(10) : 0).setDuration(140).start();
            if (focused && onFocused != null) onFocused.run();
        });
    }

    /** Quality or update note shown on the poster; hidden when there is none. */
    void setBadge(String value) { badge.setText(value); badge.setVisibility(value.isEmpty() ? GONE : VISIBLE); }
    /** Name shown on the poster when the line under the title is already full. */
    void setTag(String value) { tag.setText(value); tag.setVisibility(value.isEmpty() ? GONE : VISIBLE); }
    /** Measured answer time of the source, tinted by how fast it was. */
    void setSpeed(String value, int color) {
        speed.setText(value); speed.setTextColor(color);
        speed.setVisibility(value.isEmpty() ? GONE : VISIBLE);
    }
    /** Watched share of the title, 0–1; hidden at zero. */
    void setProgress(float fraction) { progress.set(fraction); }

    /** Thin watched-share bar along the bottom edge of the poster. */
    private static final class Progress extends View {
        private final android.graphics.Paint track = new android.graphics.Paint(), fill = new android.graphics.Paint();
        private float fraction;
        Progress(Context context) {
            super(context);
            track.setColor(0x73000000); fill.setColor(PiankeUi.ACCENT);
            setVisibility(GONE);
        }
        void set(float value) {
            fraction = Math.max(0f, Math.min(1f, value));
            setVisibility(fraction > 0f ? VISIBLE : GONE); invalidate();
        }
        @Override protected void onDraw(android.graphics.Canvas canvas) {
            canvas.drawRect(0, 0, getWidth(), getHeight(), track);
            canvas.drawRect(0, 0, getWidth() * fraction, getHeight(), fill);
        }
    }

    private int dp(int value) { return PiankeUi.dp(getContext(), value); }
    private TextView text(int size, int color) {
        TextView label = new TextView(getContext()); label.setTextSize(size); label.setTextColor(color);
        label.setIncludeFontPadding(false); label.setGravity(Gravity.START);
        return label;
    }
    private TextView tag(Context context) {
        TextView label = text(11, PiankeUi.TEXT);
        label.setBackground(PiankeUi.surface(context, 0xB3061018, 99));
        label.setPadding(dp(8), dp(3), dp(8), dp(3));
        label.setMaxLines(1); label.setEllipsize(TextUtils.TruncateAt.END);
        label.setVisibility(GONE);
        return label;
    }
    private FrameLayout.LayoutParams corner(int gravity, int horizontal, int vertical) {
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(-2, -2, gravity);
        params.setMargins(dp(horizontal), dp(vertical), dp(horizontal), dp(vertical));
        return params;
    }
}
