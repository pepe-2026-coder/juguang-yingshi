package family.libretv.tv;

import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.os.*;
import android.text.Html;
import android.text.InputType;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

public final class MainActivity extends com.pico.spatial.ui.platform.stub.SpatialLaunchActivity {
    private static final String PLAYER_PACKAGE = "com.picoxr.videoplayer";
    private enum Screen { SEARCH, DETAIL, SOURCES, CONFIG, HISTORY }
    private Screen screen = Screen.SEARCH;
    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private final ExecutorService searches = Executors.newSingleThreadExecutor();
    private final ExecutorService historyWrites = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private Future<?> searchFuture;
    private int searchToken, searchCompleted, searchTotal, searchFailed;
    private boolean searching, busy, gridScrolled;
    private int generation;
    private TextView searchSummary, emptyTitle, emptyCaption;
    private ProgressBar searchProgress;
    private View emptyView;
    private Button stopSearchButton;
    private LinearLayout root, content;
    private TextView message;
    private LocalRepository local;
    private PlaybackHistory history;
    private JSONArray sources = new JSONArray(), results = new JSONArray(), episodes = new JSONArray();
    private JSONArray episodeGroups = new JSONArray();
    private JSONObject selected, detailSource, detailInfo = new JSONObject();
    private final Set<String> enabledSources = new HashSet<>();
    private final PosterLoader posters = new PosterLoader();
    private RecyclerView resultsView;
    private GridLayoutManager resultsLayout;
    private int resultColumns, resultIndex, resultFocusTicket, episodeIndex, episodeLine;
    private boolean detailFromHistory;
    private Button resumeButton;
    private String query = "", title = "", focusedKey = "";

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN, WindowManager.LayoutParams.FLAG_FULLSCREEN);
        try {
            history = new PlaybackHistory(getApplicationContext().getSharedPreferences(PlaybackHistory.PREFS, 0));
            // Drop playlist grants left over from an earlier launch before handing out a new one.
            try { revokeUriPermission(android.net.Uri.parse("content://" + PlaylistProvider.AUTHORITY), Intent.FLAG_GRANT_READ_URI_PERMISSION); }
            catch (Exception ignored) { }
            local = new LocalRepository(this); sources = local.sources(); loadSourceSelection(); showSearch();
        } catch (Exception e) { showSearch(); setNotice("来源读取失败：" + e.getMessage()); }
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private TextView text(CharSequence value, float size, int color) {
        TextView v = new TextView(this); v.setText(value); v.setTextSize(size); v.setTextColor(color);
        v.setIncludeFontPadding(false); return v;
    }
    private TextView caption(String value) { return text(value, 14, PiankeUi.TEXT_3); }
    private LinearLayout row() {
        LinearLayout v = new LinearLayout(this); v.setOrientation(LinearLayout.HORIZONTAL); return v;
    }
    private LinearLayout column() {
        LinearLayout v = new LinearLayout(this); v.setOrientation(LinearLayout.VERTICAL); return v;
    }
    private LinearLayout.LayoutParams spaced(int width, int height, int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(width, height); params.topMargin = dp(top); return params;
    }
    private LinearLayout.LayoutParams weighted(int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, 0, 1); params.topMargin = dp(top); return params;
    }

    /** Top bar, hairline, notice line and the scrolling body every screen shares. */
    private void page(Screen next, String heading) {
        generation++; busy = false; screen = next;
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN);
        FrameLayout stage = new FrameLayout(this);
        stage.setBackground(PiankeUi.stage(this));
        root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(44), dp(22), dp(44), dp(20));
        stage.addView(root, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout bar = row(); bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.addView(PiankeUi.brand(this, 38));
        TextView wordmark = text("聚光影视", 18, PiankeUi.TEXT); wordmark.setTypeface(PiankeUi.MEDIUM);
        LinearLayout.LayoutParams wordmarkParams = new LinearLayout.LayoutParams(-2, -2); wordmarkParams.setMarginStart(dp(12));
        bar.addView(wordmark, wordmarkParams);
        View divider = new View(this); divider.setBackgroundColor(0x40FFFFFF);
        LinearLayout.LayoutParams dividerParams = new LinearLayout.LayoutParams(dp(1), dp(16)); dividerParams.setMargins(dp(16), 0, dp(16), 0);
        bar.addView(divider, dividerParams);
        bar.addView(text(heading, 16, PiankeUi.TEXT_2));
        bar.addView(new Space(this), new LinearLayout.LayoutParams(0, 1, 1));
        String active = next == Screen.SOURCES || next == Screen.CONFIG ? "来源" : next == Screen.HISTORY ? "历史" : "搜索";
        nav(bar, "搜索", R.drawable.ic_search, active.contentEquals("搜索"), this::showSearch);
        nav(bar, "历史", R.drawable.ic_history, active.contentEquals("历史"), this::showHistory);
        nav(bar, "来源", R.drawable.ic_sources, active.contentEquals("来源"), this::showSources);
        root.addView(bar);

        View hairline = new View(this); hairline.setBackgroundColor(0x1FFFFFFF);
        root.addView(hairline, spaced(-1, dp(1), 16));
        message = text("", 14, PiankeUi.WARN); message.setVisibility(View.GONE);
        message.setPadding(dp(2), dp(12), dp(2), 0);
        message.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE); root.addView(message);
        ScrollView scroll = new ScrollView(this); scroll.setFillViewport(true); scroll.setVerticalScrollBarEnabled(false);
        content = new LinearLayout(this); content.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(content); root.addView(scroll, weighted(18));
        setContentView(stage);
    }
    private void nav(LinearLayout bar, String title, int icon, boolean active, Runnable action) {
        Button b = button(bar, title, action, active ? PiankeUi.primary(this) : PiankeUi.ghost(this), active ? PiankeUi.INK : PiankeUi.TEXT_2, icon);
        b.setContentDescription("顶部导航 · " + title);
        b.setMinWidth(dp(104));
    }
    private void setNotice(String text) {
        message.setText(text);
        message.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
    }
    private void hideKeyboard() {
        View focused = getCurrentFocus();
        if (focused != null) ((InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(focused.getWindowToken(), 0);
    }
    private void focusLink(View from, int key, View target) {
        from.setOnKeyListener((v, code, event) -> {
            if (code == key && event.getAction() == KeyEvent.ACTION_DOWN) { target.requestFocus(); return true; }
            return false;
        });
    }
    private Button button(LinearLayout parent, String text, Runnable action) {
        return button(parent, text, action, PiankeUi.glass(this), PiankeUi.TEXT, 0);
    }
    private Button primary(LinearLayout parent, String text, int icon, Runnable action) {
        return button(parent, text, action, PiankeUi.primary(this), PiankeUi.INK, icon);
    }
    private Button ghost(LinearLayout parent, String text, int icon, Runnable action) {
        return button(parent, text, action, PiankeUi.ghost(this), PiankeUi.TEXT_2, icon);
    }
    private Button button(LinearLayout parent, String text, Runnable action, Drawable background, int color, int icon) {
        Button b = PiankeUi.button(this, text, background, color, icon);
        b.setOnFocusChangeListener((v, focused) -> {
            PiankeUi.lift(v, focused);
            if (focused) { if (screen == Screen.SEARCH) resultFocusTicket++; hideKeyboard(); }
        });
        b.setOnClickListener(v -> { if (!busy) action.run(); });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(46));
        lp.setMargins(dp(4), dp(4), dp(4), dp(4)); parent.addView(b, lp);
        return b;
    }
    private EditText input(LinearLayout parent, String hint, String value, int type) {
        EditText edit = new EditText(this); edit.setHint(hint); edit.setText(value); edit.setSingleLine(true);
        edit.setTextSize(17); edit.setInputType(type); edit.setSaveEnabled(false); edit.setIncludeFontPadding(false);
        edit.setTextColor(PiankeUi.TEXT); edit.setHintTextColor(PiankeUi.TEXT_3); edit.setHighlightColor(0x554FE0FF);
        edit.setBackground(PiankeUi.field(this)); edit.setPadding(dp(22), 0, dp(22), 0);
        PiankeUi.roundOutline(edit, -1);
        parent.addView(edit, new LinearLayout.LayoutParams(-1, dp(56))); return edit;
    }
    private TextView chip(String value) {
        TextView v = text(value, 13, PiankeUi.TEXT_2);
        v.setBackground(PiankeUi.chip(this)); v.setPadding(dp(12), dp(5), dp(12), dp(5));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2); params.setMarginEnd(dp(8));
        v.setLayoutParams(params); return v;
    }
    private LinearLayout sectionTitle(String title, String note) {
        LinearLayout line = row(); line.setGravity(Gravity.CENTER_VERTICAL);
        TextView label = text(title, 18, PiankeUi.TEXT); label.setTypeface(PiankeUi.MEDIUM);
        line.addView(label);
        if (!note.isEmpty()) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2); params.setMarginStart(dp(12));
            line.addView(caption(note), params);
        }
        return line;
    }
    /** A name over a quieter second line, both inside one focus target. */
    private CharSequence twoLine(String head, String note, int noteColor) {
        if (note.isEmpty()) return head;
        SpannableString label = new SpannableString(head + "\n" + note);
        label.setSpan(new ForegroundColorSpan(noteColor), head.length() + 1, label.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        label.setSpan(new RelativeSizeSpan(0.8f), head.length() + 1, label.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return label;
    }
    private static String hostOf(String url) {
        try { String host = java.net.URI.create(url).getHost(); return host == null ? "" : host; }
        catch (Exception ignored) { return ""; }
    }
    /** Centered glyph, headline and hint for a screen with nothing to show yet. */
    private LinearLayout emptyState(int icon, String title, String hint) {
        LinearLayout box = column(); box.setGravity(Gravity.CENTER);
        ImageView glyph = new ImageView(this);
        glyph.setImageDrawable(PiankeUi.icon(this, icon, PiankeUi.ACCENT)); glyph.setScaleType(ImageView.ScaleType.FIT_CENTER);
        glyph.setBackground(PiankeUi.glass(this)); glyph.setPadding(dp(26), dp(26), dp(26), dp(26));
        PiankeUi.roundOutline(glyph, -1);
        box.addView(glyph, new LinearLayout.LayoutParams(dp(92), dp(92)));
        emptyTitle = text(title, 21, PiankeUi.TEXT); emptyTitle.setTypeface(PiankeUi.MEDIUM); emptyTitle.setGravity(Gravity.CENTER);
        emptyCaption = text(hint, 14, PiankeUi.TEXT_3); emptyCaption.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams titleParams = spaced(-2, -2, 20); titleParams.gravity = Gravity.CENTER_HORIZONTAL;
        LinearLayout.LayoutParams hintParams = spaced(-2, -2, 8); hintParams.gravity = Gravity.CENTER_HORIZONTAL;
        box.addView(emptyTitle, titleParams); box.addView(emptyCaption, hintParams);
        return box;
    }
    /** Elevated slab that groups one row of related controls. */
    private LinearLayout cardRow() {
        LinearLayout card = row(); card.setGravity(Gravity.CENTER_VERTICAL); card.setPadding(dp(6), dp(6), dp(6), dp(6));
        card.setBackground(PiankeUi.panel(this)); card.setElevation(dp(3)); card.setOutlineSpotShadowColor(0x80000000);
        PiankeUi.roundOutline(card, PiankeUi.RADIUS);
        return card;
    }
    private interface Work<T> { T run() throws Exception; }
    private interface Done<T> { void accept(T value) throws Exception; }
    private <T> void task(String hint, Work<T> work, Done<T> done) {
        if (busy) return;
        busy = true; setNotice(hint + " · 返回键可退出等待"); int ticket = generation;
        network.execute(() -> {
            try {
                T value = work.run();
                main.post(() -> {
                    if (ticket != generation || isFinishing() || isDestroyed()) return;
                    busy = false;
                    try { setNotice(""); done.accept(value); }
                    catch (Exception ex) { error(ex); }
                });
            } catch (Exception ex) {
                main.post(() -> {
                    if (ticket != generation || isFinishing() || isDestroyed()) return;
                    busy = false; error(ex);
                });
            }
        });
    }
    private void error(Exception ex) {
        setNotice("操作失败：" + (ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage()));
    }

    private void showSearch() {
        page(Screen.SEARCH, "搜索");
        root.removeViewAt(root.getChildCount() - 1);
        content = new LinearLayout(this); content.setOrientation(LinearLayout.VERTICAL);
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout searchRow = row(); searchRow.setGravity(Gravity.CENTER_VERTICAL);
        content.addView(searchRow, spaced(-1, dp(60), 6));
        EditText keywords = input(searchRow, "搜索电影、剧集…", query, InputType.TYPE_CLASS_TEXT);
        keywords.setId(View.generateViewId()); keywords.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        keywords.setCompoundDrawablesWithIntrinsicBounds(PiankeUi.icon(this, R.drawable.ic_search, PiankeUi.TEXT_3), null, null, null);
        keywords.setCompoundDrawablePadding(dp(12));
        keywords.setPadding(dp(20), 0, dp(20), 0);
        LinearLayout.LayoutParams inputParams = new LinearLayout.LayoutParams(0, dp(56), 1);
        inputParams.setMargins(dp(4), 0, dp(8), 0); keywords.setLayoutParams(inputParams);
        Button search = primary(searchRow, "搜索", 0, () -> performSearch(keywords));
        search.setId(View.generateViewId()); search.setMinWidth(dp(112)); search.setHeight(dp(56));
        stopSearchButton = ghost(searchRow, "停止搜索", 0, () -> { cancelSearch(); updateSearchSummary(); });
        stopSearchButton.setEnabled(searching);
        // EditText's built-in caret navigation and FocusFinder disagree on this TV layout.
        // Define both axes explicitly: UP from Search always reaches the search field.
        search.setNextFocusUpId(keywords.getId()); search.setNextFocusLeftId(keywords.getId());
        keywords.setNextFocusDownId(search.getId());
        focusLink(keywords, KeyEvent.KEYCODE_DPAD_DOWN, search);
        search.setOnKeyListener((v, code, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_LEFT) { keywords.requestFocus(); return true; }
            if (code == KeyEvent.KEYCODE_DPAD_RIGHT) { if (searching) stopSearchButton.requestFocus(); return true; }
            if (code == KeyEvent.KEYCODE_DPAD_DOWN) {
                if (resumeButton != null) resumeButton.requestFocus();
                else if (results.length() > 0) focusResult(0, 0);
                return true;
            }
            return false;
        });
        stopSearchButton.setOnKeyListener((v, code, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (code == KeyEvent.KEYCODE_DPAD_LEFT) { search.requestFocus(); return true; }
            if (code == KeyEvent.KEYCODE_DPAD_DOWN) {
                if (resumeButton != null) resumeButton.requestFocus();
                else if (results.length() > 0) focusResult(0, 0);
                return true;
            }
            return false;
        });
        keywords.setOnEditorActionListener((v, action, event) -> {
            if (action == EditorInfo.IME_ACTION_SEARCH || action == EditorInfo.IME_ACTION_DONE
                    || event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER && event.getAction() == KeyEvent.ACTION_DOWN) {
                search.performClick(); return true;
            }
            return false;
        });

        // A hairline under the field carries the search's progress.
        searchProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        searchProgress.setIndeterminate(true);
        searchProgress.setIndeterminateTintList(ColorStateList.valueOf(PiankeUi.ACCENT));
        searchProgress.setBackgroundTintList(ColorStateList.valueOf(0x1FFFFFFF));
        content.addView(searchProgress, spaced(-1, dp(2), 8));

        LinearLayout statusRow = row(); statusRow.setGravity(Gravity.CENTER_VERTICAL);
        content.addView(statusRow, spaced(-1, dp(52), 6));
        searchSummary = caption(""); searchSummary.setMaxLines(2);
        statusRow.addView(searchSummary, new LinearLayout.LayoutParams(0, -2, 1));
        resumeButton = null;
        JSONObject recent = history == null ? null : history.latest();
        if (recent != null) {
            resumeButton = button(statusRow, "", () -> {
                JSONObject entry = history == null ? null : history.latest();
                if (entry == null) { setNotice("没有可继续播放的记录"); return; }
                resumeEntry(entry);
            });
            resumeButton.setContentDescription("继续播放 " + recent.optString("title"));
            resumeButton.setMaxWidth(dp(560));
            resumeButton.setCompoundDrawablesWithIntrinsicBounds(PiankeUi.icon(this, R.drawable.ic_play, PiankeUi.ACCENT), null, null, null);
            resumeButton.setText(resumeText(recent));
            resumeButton.setOnKeyListener((v, code, event) -> {
                if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                if (code == KeyEvent.KEYCODE_DPAD_UP) { search.requestFocus(); return true; }
                if (code == KeyEvent.KEYCODE_DPAD_DOWN) { if (results.length() > 0) focusResult(0, 0); return true; }
                return false;
            });
        }

        // The empty state sits over the grid, so the first results land on an already measured body.
        FrameLayout body = new FrameLayout(this);
        emptyView = emptyState(R.drawable.ic_search, "搜索想看的影片", "输入片名，同时向所有已启用的来源发起检索");
        body.addView(emptyView, new FrameLayout.LayoutParams(-1, -1));
        int width = getResources().getConfiguration().screenWidthDp;
        resultColumns = width >= 1000 ? 6 : width >= 800 ? 5 : width >= 600 ? 4 : 3;
        int posterHeight = dp((int) (((width - 88f) / resultColumns - 24) * 1.5f));
        resultsView = new RecyclerView(this); resultsView.setFocusable(false); resultsView.setClipToPadding(false);
        resultsView.setPadding(0, 0, 0, dp(8)); resultsView.setItemAnimator(null);
        resultsView.setVerticalScrollBarEnabled(false);
        resultsLayout = new GridLayoutManager(this, resultColumns); resultsView.setLayoutManager(resultsLayout);
        resultsView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override public void onScrollStateChanged(RecyclerView view, int state) {
                if (state != RecyclerView.SCROLL_STATE_IDLE) gridScrolled = true;
            }
        });
        resultsView.setAdapter(new RecyclerView.Adapter<PosterHolder>() {
            @Override public PosterHolder onCreateViewHolder(ViewGroup parent, int type) {
                PosterCard card = new PosterCard(MainActivity.this, fitPosterHeight(posterHeight));
                RecyclerView.LayoutParams params = new RecyclerView.LayoutParams(-1, -2);
                params.setMargins(dp(6), dp(4), dp(6), dp(12)); card.setLayoutParams(params);
                return new PosterHolder(card);
            }
            @Override public void onBindViewHolder(PosterHolder holder, int position) {
                JSONObject item = results.optJSONObject(position); PosterCard card = holder.card;
                card.title.setText(item.optString("name")); card.source.setText(item.optString("sourceName"));
                String remarks = item.optString("remarks"); String speed = speedText(item.optLong("latency", 0));
                card.metadata.setText(item.optString("year"));
                card.setBadge(remarks); card.setTag(""); card.setSpeed(speed, speedColor(item.optLong("latency", 0))); card.setProgress(0);
                card.setContentDescription(item.optString("name") + "，" + item.optString("sourceName") + "，" + remarks
                        + (speed.isEmpty() ? "" : "，" + speed));
                posters.load(card.image, item.optString("pic"));
                card.onFocused = () -> {
                    int current = holder.getBindingAdapterPosition();
                    if (current != RecyclerView.NO_POSITION) { resultIndex = current; focusedKey = resultKey(item); }
                };
                card.setOnClickListener(v -> {
                    int current = holder.getBindingAdapterPosition();
                    if (!busy && current != RecyclerView.NO_POSITION) loadDetail(results.optJSONObject(current), current);
                });
                card.setOnKeyListener((v, key, event) -> {
                    if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                    int index = holder.getBindingAdapterPosition();
                    if (index == RecyclerView.NO_POSITION) return false;
                    if (key == KeyEvent.KEYCODE_DPAD_UP) {
                        if (index < resultColumns) { if (resumeButton != null) resumeButton.requestFocus(); else search.requestFocus(); }
                        else focusResult(index - resultColumns, 0);
                        return true;
                    }
                    if (key == KeyEvent.KEYCODE_DPAD_DOWN) { if (index + resultColumns < results.length()) focusResult(index + resultColumns, 0); return true; }
                    if (key == KeyEvent.KEYCODE_DPAD_LEFT) { if (index % resultColumns > 0) focusResult(index - 1, 0); return true; }
                    if (key == KeyEvent.KEYCODE_DPAD_RIGHT) { if (index % resultColumns < resultColumns - 1 && index + 1 < results.length()) focusResult(index + 1, 0); return true; }
                    return false;
                });
            }
            @Override public int getItemCount() { return results.length(); }
        });
        resultsView.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if (bottom - top == oldBottom - oldTop) return;
            int height = fitPosterHeight(posterHeight);
            for (int i = 0; i < resultsView.getChildCount(); i++) {
                View child = resultsView.getChildAt(i);
                if (child instanceof PosterCard) {
                    ImageView image = ((PosterCard) child).image;
                    if (image.getLayoutParams().height != height) { ViewGroup.LayoutParams params = image.getLayoutParams(); params.height = height; image.setLayoutParams(params); }
                }
            }
        });
        body.addView(resultsView, new FrameLayout.LayoutParams(-1, -1));
        content.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        updateSearchSummary();
        if (results.length() > 0) {
            // Results are ranked, so the card that had focus may have moved while they arrived.
            int restore = indexOf(focusedKey);
            focusResult(restore < 0 ? Math.min(resultIndex, results.length() - 1) : restore, 0);
        } else search.requestFocus();
    }
    private static String resultKey(JSONObject item) { return item.optString("sourceKey") + ":" + item.optString("vodId"); }
    private int indexOf(String key) {
        if (key == null || key.isEmpty()) return -1;
        for (int i = 0; i < results.length(); i++) {
            JSONObject item = results.optJSONObject(i);
            if (item != null && key.equals(resultKey(item))) return i;
        }
        return -1;
    }
    /** How long the source took to answer, as shown on the poster. */
    private static String speedText(long latencyMs) {
        if (latencyMs <= 0) return "";
        return latencyMs < 1000 ? latencyMs + "ms" : String.format(Locale.getDefault(), "%.1fs", latencyMs / 1000f);
    }
    private static int speedColor(long latencyMs) {
        return latencyMs < 600 ? 0xFF7CE8B5 : latencyMs < 1800 ? PiankeUi.WARN : 0xFFFF9C8A;
    }

    private int fitPosterHeight(int preferred) {
        return fitGridPosterHeight(resultsView, preferred);
    }
    /** Keeps the poster height inside the visible area of a grid. */
    private int fitGridPosterHeight(RecyclerView view, int preferred) {
        if (view == null || view.getHeight() == 0) return preferred;
        android.graphics.Paint paint = new android.graphics.Paint(); int labels = 0;
        for (int size : new int[]{16, 12}) {
            paint.setTextSize(size * getResources().getDisplayMetrics().scaledDensity);
            android.graphics.Paint.FontMetricsInt metrics = paint.getFontMetricsInt(); labels += metrics.bottom - metrics.top;
        }
        int available = view.getHeight() - view.getPaddingTop() - view.getPaddingBottom() - labels - dp(6 + 10 + 8 + 16);
        return Math.min(preferred, Math.max(dp(48), available));
    }
    private void loadSourceSelection() throws Exception {
        enabledSources.clear();
        for (int i = 0; i < sources.length(); i++) if (sources.getJSONObject(i).optBoolean("enabled", true)) enabledSources.add(sources.getJSONObject(i).getString("key"));
    }
    private void saveSourceSelection() {
        try {
            synchronized (LocalRepository.DEFAULTS_LOCK) {
                JSONArray latest = local.sources();
                Set<String> shown = new HashSet<>();
                for (int i = 0; i < sources.length(); i++) shown.add(sources.getJSONObject(i).getString("key"));
                for (int i = 0; i < latest.length(); i++) {
                    JSONObject item = latest.getJSONObject(i);
                    if (shown.contains(item.getString("key"))) item.put("enabled", enabledSources.contains(item.getString("key")));
                }
                local.saveSources(latest); sources = latest; loadSourceSelection();
            }
        } catch (Exception e) { error(e); }
    }

    private static final class PosterHolder extends RecyclerView.ViewHolder {
        final PosterCard card;
        PosterHolder(PosterCard card) { super(card); this.card = card; }
    }
    private void focusResult(int index, int attempt) {
        if (screen != Screen.SEARCH || resultsView == null || index < 0 || index >= results.length()) return;
        if (attempt == 0) { resultIndex = index; resultFocusTicket++; }
        View item = resultsLayout.findViewByPosition(index);
        if (item != null) { item.requestFocus(); return; }
        if (attempt >= 8) return;
        resultsView.scrollToPosition(index); int ticket = generation, focusTicket = resultFocusTicket;
        resultsView.postDelayed(() -> { if (ticket == generation && resultIndex == index && focusTicket == resultFocusTicket) focusResult(index, attempt + 1); }, 40);
    }
    private void cancelSearch() {
        searchToken++; searching = false;
        if (searchFuture != null) searchFuture.cancel(true);
    }
    private void updateSearchSummary() {
        if (screen != Screen.SEARCH || searchSummary == null) return;
        boolean none = results.length() == 0;
        searchProgress.setVisibility(searching ? View.VISIBLE : View.INVISIBLE);
        emptyView.setVisibility(none ? View.VISIBLE : View.GONE);
        if (query.isEmpty()) {
            searchSummary.setText("输入片名开始搜索");
            emptyTitle.setText("搜索想看的影片");
            emptyCaption.setText("输入片名，同时向所有已启用的来源发起检索");
        } else {
            searchSummary.setText("「" + query + "」 · " + results.length() + " 个结果 · " + searchCompleted + " / " + searchTotal + " 个来源完成 · " + searchFailed + " 个不可用" + (searching ? " · 正在搜索…" : " · 已结束") + " · 按画质与响应速度排序");
            if (none) {
                emptyTitle.setText(searching ? "正在检索…" : "没有找到「" + query + "」");
                emptyCaption.setText(searching ? "已收到 " + searchCompleted + " / " + searchTotal + " 个来源的回应" : "换个片名，或在「来源」里启用更多来源");
            }
        }
        if (stopSearchButton != null) { stopSearchButton.setEnabled(searching); stopSearchButton.setAlpha(searching ? 1f : 0.45f); }
    }
    private void performSearch(EditText keywords) {
        String keyword = keywords.getText().toString().trim();
        if (keyword.isEmpty() || keyword.length() > 100) { setNotice("请输入 1–100 字的片名"); return; }
        try {
            sources = local.sources(); loadSourceSelection();
            JSONArray chosen = new JSONArray();
            for (int i = 0; i < sources.length(); i++) if (enabledSources.contains(sources.getJSONObject(i).getString("key"))) chosen.put(new JSONObject(sources.getJSONObject(i).toString()));
            if (chosen.length() == 0) { setNotice("请先在「来源」中启用至少一个来源"); return; }
            hideKeyboard(); cancelSearch(); final int token = searchToken;
            query = keyword; results = new JSONArray(); resultIndex = 0; focusedKey = ""; searchCompleted = 0; searchFailed = 0; searchTotal = chosen.length(); searching = true; gridScrolled = false;
            showSearch();
            searchFuture = searches.submit(() -> {
                try {
                    local.search(keyword, chosen, (added, completed, total, failed) -> main.post(() -> {
                        if (token != searchToken || isDestroyed()) return;
                        // Each result lands where its ranking puts it, so the best ones stay on top
                        // while the remaining sources are still answering.
                        try {
                            for (int i = 0; i < added.length(); i++) {
                                JSONObject item = added.optJSONObject(i);
                                if (item == null) continue;
                                int index = LocalRepository.positionFor(results, item.optInt("score"));
                                results = LocalRepository.insertSorted(results, item);
                                if (screen == Screen.SEARCH) {
                                    resultsView.getAdapter().notifyItemInserted(index);
                                    // Until the viewer takes the grid over, the best results stay in view.
                                    if (!gridScrolled && !resultsView.hasFocus()) resultsLayout.scrollToPositionWithOffset(0, 0);
                                }
                            }
                        } catch (Exception e) { if (screen == Screen.SEARCH) error(e); }
                        searchCompleted = completed; searchTotal = total; searchFailed = failed;
                        if (screen == Screen.SEARCH) updateSearchSummary();
                    }));
                } catch (Exception e) { main.post(() -> { if (token == searchToken && screen == Screen.SEARCH) error(e); }); }
                finally { main.post(() -> { if (token == searchToken) { searching = false; updateSearchSummary(); } }); }
            });
        } catch (Exception e) { error(e); }
    }

    private void loadDetail(JSONObject item, int index) {
        JSONObject source = null;
        for (int i = 0; i < sources.length(); i++) {
            JSONObject candidate = sources.optJSONObject(i);
            if (candidate.optString("key").equals(item.optString("sourceKey"))) { source = candidate; break; }
        }
        if (source == null) { setNotice("源配置已失效，请重新搜索"); return; }
        final JSONObject savedSource = source;
        task("正在获取详情和剧集", () -> local.detail(item.optString("vodId"), savedSource), detail -> {
            selected = item; resultIndex = index; detailSource = savedSource; detailFromHistory = false;
            episodeGroups = detail.optJSONArray("episodeGroups");
            if (episodeGroups == null) episodeGroups = new JSONArray();
            episodeLine = Math.max(0, Math.min(detail.optInt("line", 0), episodeGroups.length() - 1));
            episodes = LocalRepository.lineEpisodes(episodeGroups, episodeLine);
            if (episodes.length() == 0) throw new Exception("此来源没有可播放集数");
            JSONObject info = detail.optJSONObject("videoInfo");
            detailInfo = info == null ? new JSONObject() : info;
            title = info == null ? item.optString("name") : info.optString("title", item.optString("name"));
            episodeIndex = 0;
            // A title played before opens on the episode the viewer stopped at.
            JSONObject record = history == null ? null : history.find(historyId());
            if (record != null) {
                int storedLine = record.optInt("line", 0);
                if (storedLine >= 0 && storedLine < episodeGroups.length()) {
                    episodeLine = storedLine;
                    episodes = LocalRepository.lineEpisodes(episodeGroups, episodeLine);
                }
                episodeIndex = Math.max(0, Math.min(record.optInt("index", 0), episodes.length() - 1));
            }
            showDetail();
        });
    }
    private void showDetail() {
        page(Screen.DETAIL, "影片详情");
        Button back = ghost(content, detailFromHistory ? "返回播放历史" : "返回搜索结果", R.drawable.ic_back, detailFromHistory ? this::showHistory : this::showSearch);
        back.setContentDescription(detailFromHistory ? "返回播放历史" : "返回搜索结果");

        LinearLayout hero = row(); hero.setPadding(0, dp(14), 0, dp(26)); content.addView(hero);
        FrameLayout poster = new FrameLayout(this);
        poster.setBackground(PiankeUi.surface(this, 0xFF14283C, 16)); poster.setElevation(dp(12));
        poster.setOutlineSpotShadowColor(0xB3000000); poster.setOutlineAmbientShadowColor(0x66000000);
        PiankeUi.roundOutline(poster, 16);
        ImageView cover = new ImageView(this); cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setClipToOutline(true); cover.setOutlineProvider(poster.getOutlineProvider());
        poster.addView(cover, new FrameLayout.LayoutParams(-1, -1));
        poster.setForeground(PiankeUi.hairline(this, 16));
        hero.addView(poster, new LinearLayout.LayoutParams(dp(196), dp(274)));
        String coverUrl = detailInfo.optString("cover");
        posters.load(cover, coverUrl.isEmpty() ? selected.optString("pic") : coverUrl);

        LinearLayout info = column(); info.setPadding(dp(30), dp(6), 0, 0);
        hero.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
        TextView name = text(title, 30, PiankeUi.TEXT); name.setTypeface(PiankeUi.MEDIUM);
        name.setMaxLines(2); name.setEllipsize(TextUtils.TruncateAt.END); info.addView(name);
        LinearLayout chips = row();
        for (String value : new String[]{ detailInfo.optString("year"), detailInfo.optString("area"), detailInfo.optString("typeName") })
            if (!value.trim().isEmpty()) chips.addView(chip(value.trim()));
        if (chips.getChildCount() > 0) info.addView(chips, spaced(-1, -2, 14));
        TextView source = text(selected.optString("sourceName") + "   ·   共 " + episodes.length() + " 集"
                + (episodeGroups.length() > 1 ? "   ·   " + episodeGroups.length() + " 条线路" : ""), 14, PiankeUi.ACCENT);
        info.addView(source, spaced(-1, -2, 14));
        TextView description = text("", 15, PiankeUi.TEXT_2); description.setMaxLines(3); description.setEllipsize(TextUtils.TruncateAt.END);
        description.setLineSpacing(dp(5), 1f);
        String desc = detailInfo.optString("desc");
        description.setText(desc.isEmpty() ? "选好剧集，开始观看。" : Html.fromHtml(desc));
        info.addView(description, spaced(-1, -2, 12));
        boolean played = history != null && history.find(historyId()) != null;
        LinearLayout actions = row(); actions.setGravity(Gravity.CENTER_VERTICAL);
        if (played && episodeIndex < episodes.length())
            primary(actions, "继续播放 · " + episodeLabel(episodeIndex), R.drawable.ic_play, () -> { if (!busy) preparePlayback(episodeIndex); });
        if (detailFromHistory)
            ghost(actions, "删除这条记录", R.drawable.ic_trash, () -> new android.app.AlertDialog.Builder(this).setMessage("删除这条播放记录？")
                    .setNegativeButton("取消", null).setPositiveButton("删除", (d, w) -> {
                        try { history.remove(historyId()); showHistory(); }
                        catch (Exception e) { error(e); }
                    }).show());
        if (actions.getChildCount() > 0) info.addView(actions, spaced(-1, dp(54), 16));

        if (episodeGroups.length() > 1) {
            LinearLayout lines = row(); lines.setGravity(Gravity.CENTER_VERTICAL);
            lines.addView(sectionTitle("播放线路", ""));
            for (int i = 0; i < episodeGroups.length(); i++) {
                final int line = i;
                button(lines, "线路 " + (i + 1), () -> {
                    if (episodeLine == line) return;
                    episodeLine = line; episodeIndex = 0;
                    episodes = LocalRepository.lineEpisodes(episodeGroups, line);
                    showDetail();
                }, line == episodeLine ? PiankeUi.primary(this) : PiankeUi.ghost(this), line == episodeLine ? PiankeUi.INK : PiankeUi.TEXT_2, 0);
            }
            HorizontalScrollView strip = new HorizontalScrollView(this); strip.setHorizontalScrollBarEnabled(false);
            strip.addView(lines); content.addView(strip, spaced(-1, dp(54), 2));
        }
        content.addView(sectionTitle("选择剧集", episodes.length() + " 集"), spaced(-1, -2, 12));
        int columns = getResources().getConfiguration().screenWidthDp >= 900 ? 8 : 6;
        GridLayout grid = new GridLayout(this); grid.setColumnCount(columns); content.addView(grid);
        ArrayList<Button> buttons = new ArrayList<>();
        for (int i = 0; i < episodes.length(); i++) {
            final int index = i;
            boolean current = played && index == episodeIndex;
            Button episode = PiankeUi.button(this, episodeLabel(index), current ? PiankeUi.primary(this) : PiankeUi.glass(this),
                    current ? PiankeUi.INK : PiankeUi.TEXT, current ? R.drawable.ic_play : 0);
            episode.setTextSize(14); episode.setMaxLines(1); episode.setEllipsize(TextUtils.TruncateAt.END);
            episode.setOnFocusChangeListener((v, focused) -> { PiankeUi.lift(v, focused); if (focused) hideKeyboard(); });
            episode.setOnClickListener(v -> { if (!busy) preparePlayback(index); });
            int width = (getResources().getConfiguration().screenWidthDp - 88) / columns;
            GridLayout.LayoutParams params = new GridLayout.LayoutParams(); params.width = dp(width - 8); params.height = dp(46);
            params.setMargins(dp(4), dp(4), dp(4), dp(4)); grid.addView(episode, params);
            buttons.add(episode);
        }
        if (!buttons.isEmpty()) buttons.get(Math.min(episodeIndex, buttons.size() - 1)).requestFocus();
    }
    /** Episode name as the source provides it, falling back to the running number. */
    private String episodeLabel(int index) {
        JSONObject episode = episodes.optJSONObject(index);
        String name = episode == null ? "" : episode.optString("name");
        return name.isEmpty() ? "第 " + (index + 1) + " 集" : name;
    }
    /** Playback is handed to PICO's own player; nothing is decoded in-process. */
    private void preparePlayback(int index) {
        JSONObject episode = episodes.optJSONObject(index);
        String upstream = episode == null ? "" : episode.optString("url");
        if (upstream.isEmpty()) { setNotice("这一集没有可播放地址"); return; }
        episodeIndex = index;
        saveHistory();
        String id = historyId();
        launchPlayer(upstream, title + " · " + episodeLabel(index), id, episodes);
    }
    /**
     * Starts the system player on one episode and hands it the whole list through
     * {@code files_list_uri}, so its playlist holds every episode of the line, not just this one.
     */
    private void launchPlayer(String upstream, String name, String historyId, JSONArray list) {
        try {
            Intent launch = new Intent(Intent.ACTION_VIEW);
            launch.setData(android.net.Uri.parse(upstream));
            launch.setComponent(new android.content.ComponentName(PLAYER_PACKAGE, PLAYER_PACKAGE + ".platform.MainActivity"));
            if (name != null) launch.putExtra("name", name);
            if (historyId != null && !historyId.isEmpty() && list != null && list.length() > 0) {
                android.net.Uri uri = PlaylistProvider.uriFor(historyId);
                PlaylistProvider.publish(historyId, list);
                grantUriPermission(PLAYER_PACKAGE, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                launch.putExtra("files_list_uri", uri.toString());
            }
            startActivity(launch);
        } catch (Exception e) { setNotice("无法调起 PICO 播放器：" + e.getMessage()); }
    }
    /** Stores the complete episode list of every line together with the resume point. */
    private void saveHistory() {
        if (history == null || detailSource == null || selected == null) return;
        try {
            JSONObject info = new JSONObject();
            for (String field : new String[]{"title", "cover", "year", "area", "typeName", "remarks"}) info.put(field, detailInfo.optString(field));
            String desc = detailInfo.optString("desc");
            if (!desc.isEmpty()) info.put("desc", desc.length() > 300 ? desc.substring(0, 300) : desc);
            final JSONObject entry = new JSONObject()
                    .put("id", historyId())
                    .put("title", title)
                    .put("sourceKey", detailSource.optString("key"))
                    .put("sourceName", detailSource.optString("name"))
                    .put("sourceUrl", detailSource.optString("url"))
                    .put("vodId", selected.optString("vodId"))
                    .put("pic", detailInfo.optString("cover").isEmpty() ? selected.optString("pic") : detailInfo.optString("cover"))
                    .put("remarks", selected.optString("remarks"))
                    .put("info", info)
                    .put("groups", new JSONArray(episodeGroups.toString()))
                    .put("line", episodeLine)
                    .put("index", episodeIndex)
                    .put("updatedAt", System.currentTimeMillis());
            // The complete list can be large, so the disk write never blocks the player launch.
            historyWrites.execute(() -> { try { history.record(entry); } catch (Exception ignored) { } });
        } catch (Exception e) { /* History is a convenience; it must never block playback. */ }
    }
    private String historyId() {
        return PlaybackHistory.identity(detailSource == null ? "" : detailSource.optString("key"),
                selected == null ? "" : selected.optString("vodId"));
    }
    /** Continues a history entry at the episode that was watched last. */
    private void resumeEntry(JSONObject entry) {
        JSONArray groups = entry.optJSONArray("groups");
        JSONArray eps = groups == null ? new JSONArray() : LocalRepository.lineEpisodes(groups, entry.optInt("line", 0));
        if (eps.length() == 0) { setNotice("这条记录没有保存剧集列表，请重新搜索该影片"); return; }
        int index = Math.max(0, Math.min(entry.optInt("index", 0), eps.length() - 1));
        JSONObject episode = eps.optJSONObject(index);
        String upstream = episode == null ? "" : episode.optString("url");
        if (upstream.isEmpty()) { setNotice("这一集没有可播放地址"); return; }
        String name = episode.optString("name");
        launchPlayer(upstream, entry.optString("title") + " · " + (name.isEmpty() ? "第 " + (index + 1) + " 集" : name),
                entry.optString("id"), eps);
    }
    private CharSequence resumeText(JSONObject entry) {
        String head = "继续播放", tail = entry.optString("title") + "  ·  第 " + (entry.optInt("index", 0) + 1) + " 集";
        SpannableString text = new SpannableString(head + "  ·  " + tail);
        text.setSpan(new ForegroundColorSpan(PiankeUi.ACCENT), 0, head.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return text;
    }

    private void showHistory() {
        page(Screen.HISTORY, "播放历史");
        JSONArray entries = history == null ? new JSONArray() : history.all();
        if (entries.length() == 0) {
            content.addView(emptyState(R.drawable.ic_history, "还没有播放记录", "播放影片后会自动保存完整剧集列表，随时可以回来继续"),
                    new LinearLayout.LayoutParams(-1, 0, 1));
            return;
        }
        LinearLayout head = row(); head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(caption(entries.length() + " 条记录 · 点开即可用已保存的剧集继续播放"), new LinearLayout.LayoutParams(0, -2, 1));
        ghost(head, "清空记录", R.drawable.ic_trash, () -> new android.app.AlertDialog.Builder(this).setMessage("清空全部播放历史？清空后无法继续播放。")
                .setNegativeButton("取消", null).setPositiveButton("清空", (d, w) -> {
                    try { history.clear(); showHistory(); }
                    catch (Exception e) { error(e); }
                }).show());
        content.addView(head, spaced(-1, dp(54), 0));
        int width = getResources().getConfiguration().screenWidthDp;
        int columns = width >= 1000 ? 6 : width >= 800 ? 5 : width >= 600 ? 4 : 3;
        int posterHeight = dp((int) (((width - 88f) / columns - 24) * 1.5f));
        RecyclerView view = new RecyclerView(this); view.setFocusable(false); view.setClipToPadding(false);
        view.setPadding(0, 0, 0, dp(8)); view.setItemAnimator(null); view.setVerticalScrollBarEnabled(false);
        GridLayoutManager layout = new GridLayoutManager(this, columns); view.setLayoutManager(layout);
        view.setAdapter(new RecyclerView.Adapter<PosterHolder>() {
            @Override public PosterHolder onCreateViewHolder(ViewGroup parent, int type) {
                PosterCard card = new PosterCard(MainActivity.this, posterHeight);
                RecyclerView.LayoutParams params = new RecyclerView.LayoutParams(-1, -2);
                params.setMargins(dp(6), dp(4), dp(6), dp(12)); card.setLayoutParams(params);
                return new PosterHolder(card);
            }
            @Override public void onBindViewHolder(PosterHolder holder, int position) {
                JSONObject entry = entries.optJSONObject(position); PosterCard card = holder.card;
                String name = entry.optString("title");
                card.title.setText(name); card.source.setText("");
                card.metadata.setText(historyMeta(entry));
                card.setBadge(entry.optString("remarks")); card.setTag(entry.optString("sourceName")); card.setSpeed("", 0);
                int total = historyCount(entry);
                card.setProgress(total > 0 ? (entry.optInt("index", 0) + 1f) / total : 0f);
                card.setContentDescription(name + "，" + entry.optString("sourceName") + "，" + card.metadata.getText());
                posters.load(card.image, entry.optString("pic"));
                card.setOnClickListener(v -> { if (!busy) openHistoryEntry(entry); });
            }
            @Override public int getItemCount() { return entries.length(); }
        });
        content.addView(view, weighted(6));
        view.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if (bottom - top == oldBottom - oldTop) return;
            int height = fitGridPosterHeight(view, posterHeight);
            for (int i = 0; i < view.getChildCount(); i++) {
                View child = view.getChildAt(i);
                if (child instanceof PosterCard) {
                    ImageView image = ((PosterCard) child).image;
                    if (image.getLayoutParams().height != height) { ViewGroup.LayoutParams params = image.getLayoutParams(); params.height = height; image.setLayoutParams(params); }
                }
            }
        });
        view.post(() -> focusHistoryItem(layout, 0, 0));
    }
    /** Moves focus onto a history card, scrolling it into view when needed. */
    private void focusHistoryItem(GridLayoutManager layout, int index, int attempt) {
        View item = layout.findViewByPosition(index);
        if (item != null) { item.requestFocus(); return; }
        if (attempt >= 8) return;
        layout.scrollToPosition(index);
        main.postDelayed(() -> focusHistoryItem(layout, index, attempt + 1), 40);
    }
    /** Episodes saved for the line a history entry was last watched on. */
    private int historyCount(JSONObject entry) {
        JSONArray groups = entry.optJSONArray("groups");
        return groups == null ? 0 : LocalRepository.lineEpisodes(groups, entry.optInt("line", 0)).length();
    }
    /** Progress line of a history entry: episode reached, total episodes and the last play time. */
    private String historyMeta(JSONObject entry) {
        int count = historyCount(entry);
        String progress = "第 " + (entry.optInt("index", 0) + 1) + " 集" + (count > 0 ? " / 共 " + count + " 集" : "");
        long updated = entry.optLong("updatedAt", 0);
        if (updated <= 0) return progress;
        return progress + " · " + new java.text.SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(new Date(updated));
    }
    /** Opens a stored title again; the complete episode list comes from the history, not the network. */
    private void openHistoryEntry(JSONObject entry) {
        try {
            JSONArray groups = entry.optJSONArray("groups");
            if (groups == null || groups.length() == 0) { setNotice("这条记录没有保存剧集列表，请重新搜索该影片"); return; }
            JSONObject source = null;
            for (int i = 0; i < sources.length(); i++) {
                JSONObject candidate = sources.optJSONObject(i);
                if (candidate != null && candidate.optString("key").equals(entry.optString("sourceKey"))) { source = candidate; break; }
            }
            if (source == null)
                source = new JSONObject().put("key", entry.optString("sourceKey")).put("name", entry.optString("sourceName"))
                        .put("url", entry.optString("sourceUrl")).put("enabled", true);
            detailSource = source;
            selected = new JSONObject().put("sourceKey", entry.optString("sourceKey")).put("sourceName", entry.optString("sourceName"))
                    .put("vodId", entry.optString("vodId")).put("name", entry.optString("title"))
                    .put("pic", entry.optString("pic")).put("remarks", entry.optString("remarks"));
            JSONObject info = entry.optJSONObject("info");
            detailInfo = info == null ? new JSONObject() : info;
            title = entry.optString("title", detailInfo.optString("title"));
            episodeGroups = groups;
            episodeLine = Math.max(0, Math.min(entry.optInt("line", 0), groups.length() - 1));
            episodes = LocalRepository.lineEpisodes(episodeGroups, episodeLine);
            episodeIndex = Math.max(0, Math.min(entry.optInt("index", 0), episodes.length() - 1));
            detailFromHistory = true;
            showDetail();
        } catch (Exception e) { error(e); }
    }

    private void showSources() {
        try { sources = local.sources(); loadSourceSelection(); } catch (Exception e) { error(e); return; }
        page(Screen.SOURCES, "视频来源");
        SourceSubscriptions subscriptions = new SourceSubscriptions(local);
        LinearLayout actions = row(); actions.setGravity(Gravity.CENTER_VERTICAL);
        content.addView(actions, spaced(-1, dp(54), 0));
        Button add = primary(actions, "添加来源", R.drawable.ic_plus, this::showConfig);
        ghost(actions, "立即更新订阅", R.drawable.ic_refresh, () -> task("正在更新影视订阅…", () -> subscriptions.refresh(true), result -> { sources = local.sources(); loadSourceSelection(); showSources(); setNotice(result.message()); }));
        ghost(actions, "更新频率 · " + SourceSubscriptions.FREQUENCIES[subscriptions.frequency()], R.drawable.ic_clock, () -> new android.app.AlertDialog.Builder(this)
                .setTitle("影视订阅更新频率").setSingleChoiceItems(SourceSubscriptions.FREQUENCIES, subscriptions.frequency(), (d, w) -> { subscriptions.setFrequency(w); d.dismiss(); showSources(); }).setNegativeButton("取消", null).show());
        content.addView(caption("打开 App 时按频率检查订阅，关闭后不运行定时任务。"), spaced(-1, -2, 10));
        try {
            JSONArray entries = subscriptions.entries();
            if (entries.length() > 0) content.addView(sectionTitle("影视订阅", entries.length() + " 条"), spaced(-1, -2, 20));
            for (int i = 0; i < entries.length(); i++) {
                JSONObject entry = entries.getJSONObject(i); String entryTitle = "影视订阅 " + (i + 1);
                LinearLayout card = cardRow(); content.addView(card, spaced(-1, -2, 8));
                Button info = button(card, entryTitle, () -> showSubscription(subscriptions, entry, entryTitle),
                        PiankeUi.ghost(this), PiankeUi.TEXT, R.drawable.ic_sources);
                info.setText(twoLine(entryTitle, SourceSubscriptions.status(entry), entry.optString("error").isEmpty() ? PiankeUi.TEXT_3 : PiankeUi.WARN));
                info.setGravity(Gravity.START | Gravity.CENTER_VERTICAL); info.setMaxLines(2); info.setEllipsize(TextUtils.TruncateAt.END);
                info.setLineSpacing(dp(4), 1f); info.setLayoutParams(new LinearLayout.LayoutParams(0, dp(58), 1));
            }
        } catch (Exception e) { error(e); }
        if (sources.length() == 0) {
            content.addView(emptyState(R.drawable.ic_sources, "还没有视频来源", "添加订阅地址或 CMS JSON 后即可搜索影片"), weighted(24));
            add.requestFocus();
            return;
        }
        content.addView(sectionTitle("点播源", enabledSources.size() + " / " + sources.length() + " 已启用"), spaced(-1, -2, 20));
        for (int i = 0; i < sources.length(); i++) {
            JSONObject source = sources.optJSONObject(i); String key = source.optString("key");
            LinearLayout card = cardRow(); content.addView(card, spaced(-1, -2, 8));
            final String name = source.optString("name"), host = hostOf(source.optString("url"));
            final boolean[] on = { enabledSources.contains(key) };
            final Button[] choice = new Button[1];
            choice[0] = button(card, name, () -> {
                on[0] = !on[0];
                if (on[0]) enabledSources.add(key); else enabledSources.remove(key);
                saveSourceSelection();
                styleSource(choice[0], name, host, on[0]);
            }, PiankeUi.ghost(this), PiankeUi.TEXT, 0);
            styleSource(choice[0], name, host, on[0]);
            choice[0].setGravity(Gravity.START | Gravity.CENTER_VERTICAL); choice[0].setMaxLines(2); choice[0].setLineSpacing(dp(4), 1f);
            choice[0].setLayoutParams(new LinearLayout.LayoutParams(0, dp(58), 1));
            Button more = button(card, "", () -> showSourceMenu(key, name), PiankeUi.ghost(this), PiankeUi.TEXT_2, R.drawable.ic_more);
            more.setContentDescription("更多 · " + name);
            more.setPadding(dp(13), 0, dp(13), 0);
        }
        add.requestFocus();
    }
    /** Enabled sources wear a lit check and full-contrast name; disabled ones recede. */
    private void styleSource(Button choice, String name, String host, boolean on) {
        choice.setText(twoLine(name, host, PiankeUi.TEXT_3)); choice.setTextColor(on ? PiankeUi.TEXT : PiankeUi.TEXT_3);
        choice.setCompoundDrawablesWithIntrinsicBounds(PiankeUi.icon(this, on ? R.drawable.ic_check_circle : R.drawable.ic_circle,
                on ? PiankeUi.ACCENT : PiankeUi.TEXT_3), null, null, null);
        choice.setCompoundDrawablePadding(dp(12));
    }
    private LinearLayout hintLine(String title, String note) {
        LinearLayout line = row();
        TextView label = text(title, 14, PiankeUi.TEXT); label.setTypeface(PiankeUi.MEDIUM);
        line.addView(label, new LinearLayout.LayoutParams(dp(96), -2));
        line.addView(caption(note), new LinearLayout.LayoutParams(0, -2, 1));
        return line;
    }
    private void showSubscription(SourceSubscriptions subscriptions, JSONObject entry, String entryTitle) {
        new android.app.AlertDialog.Builder(this).setTitle(entryTitle).setMessage(SourceSubscriptions.status(entry))
                .setPositiveButton("关闭", null).setNeutralButton("取消订阅", (d, w) -> new android.app.AlertDialog.Builder(this)
                        .setMessage("停止更新这个订阅？已保存的来源会保留。")
                        .setNegativeButton("返回", null).setPositiveButton("停止更新", (confirm, index) -> {
                            try { subscriptions.remove(entry.getString("url")); showSources(); }
                            catch (Exception e) { error(e); }
                        }).show()).show();
    }
    private void showSourceMenu(String key, String name) {
        new android.app.AlertDialog.Builder(this).setTitle(name).setItems(new String[]{"删除来源"}, (d, w) -> new android.app.AlertDialog.Builder(this)
                .setMessage("删除后不会在重启时补回，是否删除？")
                .setNegativeButton("取消", null).setPositiveButton("删除", (dialog, which) -> task("正在删除…", () -> { local.removeSource(key); return local.sources(); },
                        list -> { sources = list; results = new JSONArray(); loadSourceSelection(); showSources(); })).show())
                .setNegativeButton("取消", null).show();
    }
    private void showConfig() {
        page(Screen.CONFIG, "添加来源");
        content.addView(caption("支持粘贴订阅地址或 CMS JSON。"), spaced(-1, -2, 0));
        EditText value = input(content, "订阅地址或 JSON", "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        value.setSingleLine(false); value.setGravity(Gravity.TOP | Gravity.START); value.setBackground(PiankeUi.field(this, 22));
        value.setPadding(dp(22), dp(16), dp(22), dp(16)); value.setLayoutParams(spaced(-1, dp(132), 14));
        LinearLayout actions = row(); content.addView(actions, spaced(-1, dp(54), 14));
        Button confirm = primary(actions, "导入", 0, () -> {
            if (value.getText().toString().trim().isEmpty()) { setNotice("请先粘贴订阅地址或 CMS JSON"); return; }
            task("正在导入…", () -> local.importSources(value.getText().toString()), count -> {
                sources = local.sources(); loadSourceSelection(); showSources(); setNotice("已新增 " + count + " 个来源");
            });
        });
        ghost(actions, "返回", R.drawable.ic_back, this::showSources);
        // With the caret at the end of a long link, FocusFinder drops onto 返回; down always means 导入.
        confirm.setId(View.generateViewId()); value.setNextFocusDownId(confirm.getId());
        LinearLayout hints = column(); hints.setPadding(dp(22), dp(18), dp(22), dp(18));
        hints.setBackground(PiankeUi.panel(this)); PiankeUi.roundOutline(hints, PiankeUi.RADIUS);
        hints.addView(hintLine("订阅地址", "以 http:// 或 https:// 开头的链接，来源会按设定的频率自动更新"));
        hints.addView(hintLine("CMS JSON", "包含 sources 或 sites 数组的 JSON，一次可以粘贴多个来源"), spaced(-1, -2, 12));
        content.addView(hints, spaced(-1, -2, 22));
        value.requestFocus();
    }

    @SuppressWarnings("deprecation") @Override public void onBackPressed() {
        if (busy) { generation++; busy = false; setNotice("已取消等待，可重试"); return; }
        switch (screen) {
            case DETAIL: if (detailFromHistory) showHistory(); else showSearch(); break;
            case SOURCES: case CONFIG: case HISTORY: showSearch(); break;
            case SEARCH: if (searching) { cancelSearch(); updateSearchSummary(); } else super.onBackPressed(); break;
            default: super.onBackPressed();
        }
    }
    @Override protected void onResume() { super.onResume(); refreshResume(); }
    /** Keeps the quick resume action in step with the newest history entry. */
    private void refreshResume() {
        if (screen != Screen.SEARCH || resumeButton == null || history == null) return;
        JSONObject entry = history.latest();
        if (entry == null) { resumeButton.setVisibility(View.GONE); return; }
        resumeButton.setVisibility(View.VISIBLE);
        resumeButton.setText(resumeText(entry));
        resumeButton.setContentDescription("继续播放 " + entry.optString("title"));
    }
    @Override protected void onDestroy() { cancelSearch(); searches.shutdownNow(); historyWrites.shutdown(); generation++; network.shutdownNow(); posters.close(); main.removeCallbacksAndMessages(null); super.onDestroy(); }
}
