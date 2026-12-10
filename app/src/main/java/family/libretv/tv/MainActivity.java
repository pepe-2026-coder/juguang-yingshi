package family.libretv.tv;

import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.os.*;
import android.text.Html;
import android.text.InputType;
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
    private boolean searching, busy;
    private int generation;
    private TextView searchSummary;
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
    private TextView label(String text, int size) {
        TextView v = new TextView(this); v.setText(text); v.setTextSize(size); v.setTextColor(Color.rgb(228, 238, 246));
        v.setPadding(dp(6), dp(6), dp(6), dp(6)); return v;
    }
    private LinearLayout row() {
        LinearLayout v = new LinearLayout(this); v.setOrientation(LinearLayout.HORIZONTAL); return v;
    }
    private void page(Screen next, String heading) {
        generation++; busy = false; screen = next;
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN);
        root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(40), dp(18), dp(40), dp(18)); root.setBackground(PiankeUi.backdrop(this));
        LinearLayout navigation = row(); navigation.setGravity(Gravity.CENTER_VERTICAL); root.addView(navigation);
        navigation.addView(PiankeUi.brand(this, 48, 48));
        button(navigation, "搜索", this::showSearch);
        button(navigation, "历史", this::showHistory);
        button(navigation, "来源", this::showSources);
        String active = next == Screen.SOURCES || next == Screen.CONFIG ? "来源" : next == Screen.HISTORY ? "历史" : "搜索";
        for (int i = 0; i < navigation.getChildCount(); i++) {
            View child = navigation.getChildAt(i);
            if (child instanceof Button) {
                Button nav = (Button) child; nav.setContentDescription("顶部导航 · " + nav.getText());
                if (active.contentEquals(nav.getText())) nav.setBackground(PiankeUi.focus(this, true));
            }
        }
        root.addView(label(heading, 24));
        message = label("", 15); message.setVisibility(View.GONE);
        message.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE); root.addView(message);
        ScrollView scroll = new ScrollView(this); scroll.setFillViewport(true);
        content = new LinearLayout(this); content.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(content); root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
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
        Button b = new Button(this); b.setText(text); b.setTextSize(17); b.setTextColor(Color.WHITE);
        b.setFocusableInTouchMode(true);
        b.setOnFocusChangeListener((v, focused) -> { if (focused) { if (screen == Screen.SEARCH) resultFocusTicket++; hideKeyboard(); } });
        b.setAllCaps(false); b.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        b.setPadding(dp(18), dp(10), dp(18), dp(10)); b.setMinHeight(dp(50));
        b.setBackground(PiankeUi.glassStates(this, PiankeUi.RADIUS)); b.setForeground(PiankeUi.ring(this, PiankeUi.RADIUS)); PiankeUi.roundOutline(b, PiankeUi.RADIUS);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(parent.getOrientation() == LinearLayout.HORIZONTAL ? -2 : -1, -2);
        lp.setMargins(dp(4), dp(4), dp(4), dp(4)); parent.addView(b, lp);
        b.setOnClickListener(v -> { if (!busy) action.run(); }); return b;
    }
    private EditText input(LinearLayout parent, String hint, String value, int type) {
        EditText edit = new EditText(this); edit.setHint(hint); edit.setText(value); edit.setSingleLine(true);
        edit.setTextSize(19); edit.setInputType(type); edit.setSaveEnabled(false);
        parent.addView(edit, new LinearLayout.LayoutParams(-1, dp(58))); return edit;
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
        LinearLayout searchRow = row(); searchRow.setGravity(Gravity.CENTER_VERTICAL); content.addView(searchRow);
        resumeButton = null;
        JSONObject recent = history == null ? null : history.latest();
        if (recent != null) {
            LinearLayout resumeRow = row(); resumeRow.setGravity(Gravity.CENTER_VERTICAL);
            resumeButton = button(resumeRow, resumeText(recent), () -> {
                JSONObject entry = history == null ? null : history.latest();
                if (entry == null) { setNotice("没有可继续播放的记录"); return; }
                resumeEntry(entry);
            });
            resumeButton.setContentDescription("继续播放 " + recent.optString("title"));
            resumeButton.setMaxWidth(dp(560));
            content.addView(resumeRow);
        }
        EditText keywords = input(searchRow, "搜索电影、剧集…", query, InputType.TYPE_CLASS_TEXT);
        keywords.setId(View.generateViewId()); keywords.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        keywords.setPadding(dp(18), 0, dp(18), 0);
        keywords.setBackground(PiankeUi.glassStates(this, PiankeUi.RADIUS)); keywords.setForeground(PiankeUi.ring(this, PiankeUi.RADIUS)); PiankeUi.roundOutline(keywords, PiankeUi.RADIUS);
        LinearLayout.LayoutParams inputParams = new LinearLayout.LayoutParams(0, dp(56), 1);
        inputParams.setMargins(dp(4), dp(8), dp(12), dp(8)); keywords.setLayoutParams(inputParams);
        Button search = button(searchRow, "搜索", () -> performSearch(keywords));
        search.setId(View.generateViewId()); search.setMinWidth(dp(124)); search.setHeight(dp(56));
        stopSearchButton = button(searchRow, "停止搜索", () -> { cancelSearch(); updateSearchSummary(); });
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
        if (resumeButton != null) resumeButton.setOnKeyListener((v, code, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (code == KeyEvent.KEYCODE_DPAD_UP) { search.requestFocus(); return true; }
            if (code == KeyEvent.KEYCODE_DPAD_DOWN) { if (results.length() > 0) focusResult(0, 0); return true; }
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
        searchSummary = label("", 17); content.addView(searchSummary); updateSearchSummary();
        int width = getResources().getConfiguration().screenWidthDp;
        resultColumns = width >= 1000 ? 6 : width >= 800 ? 5 : width >= 600 ? 4 : 3;
        int posterHeight = dp((int) (((width - 80f) / resultColumns - 22) * 1.5f));
        resultsView = new RecyclerView(this); resultsView.setFocusable(false); resultsView.setClipToPadding(false);
        resultsView.setPadding(0, dp(8), 0, dp(10)); resultsView.setItemAnimator(null);
        resultsLayout = new GridLayoutManager(this, resultColumns); resultsView.setLayoutManager(resultsLayout);
        resultsView.setAdapter(new RecyclerView.Adapter<PosterHolder>() {
            @Override public PosterHolder onCreateViewHolder(ViewGroup parent, int type) {
                PosterCard card = new PosterCard(MainActivity.this, fitPosterHeight(posterHeight));
                RecyclerView.LayoutParams params = new RecyclerView.LayoutParams(-1, -2);
                params.setMargins(dp(5), dp(5), dp(5), dp(12)); card.setLayoutParams(params);
                return new PosterHolder(card);
            }
            @Override public void onBindViewHolder(PosterHolder holder, int position) {
                JSONObject item = results.optJSONObject(position); PosterCard card = holder.card;
                card.title.setText(item.optString("name")); card.source.setText(item.optString("sourceName"));
                String remarks = item.optString("remarks"); String speed = speedText(item.optLong("latency", 0));
                card.metadata.setText(metadata(item.optString("year"), remarks, speed));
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
        content.addView(resultsView, new LinearLayout.LayoutParams(-1, 0, 1));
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
    /** How long the source took to answer, as shown under the poster. */
    private static String speedText(long latencyMs) {
        if (latencyMs <= 0) return "";
        return latencyMs < 1000 ? latencyMs + "ms" : String.format(Locale.getDefault(), "%.1fs", latencyMs / 1000f);
    }
    private static String metadata(String... parts) {
        StringBuilder text = new StringBuilder();
        for (String part : parts) if (part != null && !part.isEmpty()) { if (text.length() > 0) text.append("  ·  "); text.append(part); }
        return text.toString();
    }

    private int fitPosterHeight(int preferred) {
        return fitGridPosterHeight(resultsView, preferred);
    }
    /** Keeps the poster height inside the visible area of a grid. */
    private int fitGridPosterHeight(RecyclerView view, int preferred) {
        if (view == null || view.getHeight() == 0) return preferred;
        android.graphics.Paint paint = new android.graphics.Paint(); int labels = 0;
        for (int size : new int[]{18, 14, 13}) {
            paint.setTextSize(size * getResources().getDisplayMetrics().scaledDensity);
            android.graphics.Paint.FontMetricsInt metrics = paint.getFontMetricsInt(); labels += metrics.bottom - metrics.top;
        }
        int available = view.getHeight() - view.getPaddingTop() - view.getPaddingBottom() - labels - dp(15 + 12 + 17 + 8);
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
        searchSummary.setText(query.isEmpty() ? "输入片名开始搜索" :
                "「" + query + "」 · " + results.length() + " 个结果 · " + searchCompleted + " / " + searchTotal + " 个来源完成 · " + searchFailed + " 个不可用" + (searching ? " · 正在搜索…" : " · 已结束") + " · 按画质与响应速度排序");
        if (stopSearchButton != null) stopSearchButton.setEnabled(searching);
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
            query = keyword; results = new JSONArray(); resultIndex = 0; focusedKey = ""; searchCompleted = 0; searchFailed = 0; searchTotal = chosen.length(); searching = true;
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
                                if (screen == Screen.SEARCH) resultsView.getAdapter().notifyItemInserted(index);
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
        button(content, detailFromHistory ? "‹ 返回播放历史" : "‹ 返回搜索结果", detailFromHistory ? this::showHistory : this::showSearch);
        LinearLayout hero = row(); hero.setPadding(dp(4), dp(16), dp(4), dp(20)); content.addView(hero);
        ImageView cover = new ImageView(this); cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        hero.addView(cover, new LinearLayout.LayoutParams(dp(146), dp(204)));
        String coverUrl = detailInfo.optString("cover");
        posters.load(cover, coverUrl.isEmpty() ? selected.optString("pic") : coverUrl);
        LinearLayout info = new LinearLayout(this); info.setOrientation(LinearLayout.VERTICAL); info.setPadding(dp(22), 0, 0, 0);
        hero.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
        TextView name = label(title, 29); name.setMaxLines(2); info.addView(name);
        String summary = detailInfo.optString("year") + "  " + detailInfo.optString("area") + "  " + detailInfo.optString("typeName");
        if (!summary.trim().isEmpty()) info.addView(label(summary.trim(), 16));
        TextView source = label(selected.optString("sourceName") + "   ·   共 " + episodes.length() + " 集"
                + (episodeGroups.length() > 1 ? "   ·   " + episodeGroups.length() + " 条线路" : ""), 16);
        source.setTextColor(PiankeUi.CYAN); info.addView(source);
        TextView description = label("", 16); description.setMaxLines(3);
        String desc = detailInfo.optString("desc");
        description.setText(desc.isEmpty() ? "选好剧集，开始观看。" : Html.fromHtml(desc));
        description.setTextColor(Color.rgb(175, 190, 207)); info.addView(description);
        boolean played = history != null && history.find(historyId()) != null;
        if (played && episodeIndex < episodes.length())
            button(info, "▶ 继续播放 · " + episodeLabel(episodeIndex), () -> { if (!busy) preparePlayback(episodeIndex); });
        if (detailFromHistory)
            button(info, "删除这条播放记录", () -> new android.app.AlertDialog.Builder(this).setMessage("删除这条播放记录？")
                    .setNegativeButton("取消", null).setPositiveButton("删除", (d, w) -> {
                        try { history.remove(historyId()); showHistory(); }
                        catch (Exception e) { error(e); }
                    }).show());
        if (episodeGroups.length() > 1) {
            LinearLayout lines = row(); lines.setGravity(Gravity.CENTER_VERTICAL); lines.addView(label("播放线路", 16));
            for (int i = 0; i < episodeGroups.length(); i++) {
                final int line = i;
                Button pick = button(lines, "线路 " + (i + 1), () -> {
                    if (episodeLine == line) return;
                    episodeLine = line; episodeIndex = 0;
                    episodes = LocalRepository.lineEpisodes(episodeGroups, line);
                    showDetail();
                });
                pick.setBackground(PiankeUi.focus(this, line == episodeLine));
            }
            content.addView(lines);
        }
        content.addView(label("选择剧集", 21));
        int columns = getResources().getConfiguration().screenWidthDp >= 900 ? 8 : 6;
        GridLayout grid = new GridLayout(this); grid.setColumnCount(columns); content.addView(grid);
        ArrayList<Button> buttons = new ArrayList<>();
        for (int i = 0; i < episodes.length(); i++) {
            final int index = i;
            Button episode = new Button(this);
            episode.setText((played && index == episodeIndex ? "▶ " : "") + episodeLabel(index));
            episode.setTextSize(17); episode.setMaxLines(1); episode.setEllipsize(android.text.TextUtils.TruncateAt.END);
            episode.setFocusableInTouchMode(true); episode.setAllCaps(false); episode.setTextColor(Color.WHITE);
            episode.setBackground(PiankeUi.focus(this, played && index == episodeIndex)); PiankeUi.roundOutline(episode, PiankeUi.RADIUS);
            int width = (getResources().getConfiguration().screenWidthDp - 80) / columns;
            GridLayout.LayoutParams params = new GridLayout.LayoutParams(); params.width = dp(width - 10); params.height = dp(50);
            params.setMargins(dp(4), dp(5), dp(4), dp(5)); grid.addView(episode, params);
            episode.setOnClickListener(v -> { if (!busy) preparePlayback(index); }); buttons.add(episode);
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
    private String resumeText(JSONObject entry) {
        return "继续播放 · " + entry.optString("title") + " 第 " + (entry.optInt("index", 0) + 1) + " 集";
    }

    private void showHistory() {
        page(Screen.HISTORY, "播放历史");
        JSONArray entries = history == null ? new JSONArray() : history.all();
        if (entries.length() > 0)
            button(content, "清空播放历史", () -> new android.app.AlertDialog.Builder(this).setMessage("清空全部播放历史？清空后无法继续播放。")
                    .setNegativeButton("取消", null).setPositiveButton("清空", (d, w) -> {
                        try { history.clear(); showHistory(); }
                        catch (Exception e) { error(e); }
                    }).show());
        if (entries.length() == 0) {
            content.addView(label("还没有播放记录。播放影片后会自动保存完整剧集列表，随时可以回来继续。", 18));
            return;
        }
        int width = getResources().getConfiguration().screenWidthDp;
        int columns = width >= 1000 ? 6 : width >= 800 ? 5 : width >= 600 ? 4 : 3;
        int posterHeight = dp((int) (((width - 80f) / columns - 22) * 1.5f));
        RecyclerView view = new RecyclerView(this); view.setFocusable(false); view.setClipToPadding(false);
        view.setPadding(0, dp(8), 0, dp(10)); view.setItemAnimator(null);
        GridLayoutManager layout = new GridLayoutManager(this, columns); view.setLayoutManager(layout);
        view.setAdapter(new RecyclerView.Adapter<PosterHolder>() {
            @Override public PosterHolder onCreateViewHolder(ViewGroup parent, int type) {
                PosterCard card = new PosterCard(MainActivity.this, posterHeight);
                RecyclerView.LayoutParams params = new RecyclerView.LayoutParams(-1, -2);
                params.setMargins(dp(5), dp(5), dp(5), dp(12)); card.setLayoutParams(params);
                return new PosterHolder(card);
            }
            @Override public void onBindViewHolder(PosterHolder holder, int position) {
                JSONObject entry = entries.optJSONObject(position); PosterCard card = holder.card;
                String name = entry.optString("title");
                card.title.setText(name); card.source.setText(entry.optString("sourceName"));
                card.metadata.setText(historyMeta(entry));
                card.setContentDescription(name + "，" + entry.optString("sourceName") + "，" + card.metadata.getText());
                posters.load(card.image, entry.optString("pic"));
                card.setOnClickListener(v -> { if (!busy) openHistoryEntry(entry); });
            }
            @Override public int getItemCount() { return entries.length(); }
        });
        content.addView(view, new LinearLayout.LayoutParams(-1, 0, 1));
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
    /** Progress line of a history entry: episode reached, total episodes and the last play time. */
    private String historyMeta(JSONObject entry) {
        JSONArray groups = entry.optJSONArray("groups");
        int count = groups == null ? 0 : LocalRepository.lineEpisodes(groups, entry.optInt("line", 0)).length();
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
        button(content, "添加来源", this::showConfig);
        SourceSubscriptions subscriptions = new SourceSubscriptions(local);
        button(content, "自动更新频率 · " + SourceSubscriptions.FREQUENCIES[subscriptions.frequency()], () -> new android.app.AlertDialog.Builder(this)
                .setTitle("影视订阅更新频率").setSingleChoiceItems(SourceSubscriptions.FREQUENCIES, subscriptions.frequency(), (d, w) -> { subscriptions.setFrequency(w); d.dismiss(); showSources(); }).setNegativeButton("取消", null).show());
        button(content, "立即更新影视订阅", () -> task("正在更新影视订阅…", () -> subscriptions.refresh(true), result -> { sources = local.sources(); loadSourceSelection(); showSources(); setNotice(result.message()); }));
        content.addView(label("打开 App 时按频率检查订阅，关闭后不运行定时任务。", 15));
        try {
            JSONArray entries = subscriptions.entries();
            for (int i = 0; i < entries.length(); i++) {
                JSONObject entry = entries.getJSONObject(i); String entryTitle = "影视订阅 " + (i + 1);
                button(content, entryTitle + " · " + SourceSubscriptions.status(entry), () -> new android.app.AlertDialog.Builder(this).setTitle(entryTitle).setMessage(SourceSubscriptions.status(entry))
                        .setPositiveButton("关闭", null).setNeutralButton("取消订阅", (d, w) -> new android.app.AlertDialog.Builder(this).setMessage("停止更新这个订阅？已保存的来源会保留。")
                                .setNegativeButton("返回", null).setPositiveButton("停止更新", (confirm, index) -> { try { subscriptions.remove(entry.getString("url")); showSources(); } catch (Exception e) { error(e); } }).show()).show());
            }
        } catch (Exception e) { error(e); }
        if (sources.length() == 0) content.addView(label("还没有视频来源。添加后即可搜索影片。", 18));
        for (int i = 0; i < sources.length(); i++) {
            JSONObject source = sources.optJSONObject(i); String key = source.optString("key");
            LinearLayout panel = row(); panel.setGravity(Gravity.CENTER_VERTICAL); panel.setPadding(dp(16), dp(8), dp(16), dp(8));
            panel.setBackground(PiankeUi.surface(this, PiankeUi.PANEL, 12));
            LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(-1, -2); pp.topMargin = dp(10); content.addView(panel, pp);
            final String name = source.optString("name");
            final boolean[] on = { enabledSources.contains(key) };
            final Button[] choice = new Button[1];
            choice[0] = button(panel, (on[0] ? "✓  " : "○  ") + name, () -> {
                on[0] = !on[0];
                if (on[0]) enabledSources.add(key); else enabledSources.remove(key);
                saveSourceSelection();
                choice[0].setText((on[0] ? "✓  " : "○  ") + name);
                choice[0].setBackground(PiankeUi.focus(this, on[0]));
            });
            choice[0].setBackground(PiankeUi.focus(this, on[0]));
            LinearLayout.LayoutParams choiceParams = new LinearLayout.LayoutParams(0, dp(52), 1);
            choiceParams.setMargins(0, 0, dp(8), 0); choice[0].setLayoutParams(choiceParams);
            button(panel, "更多", () -> new android.app.AlertDialog.Builder(this).setTitle(name).setItems(new String[]{"删除来源"}, (d, w) -> new android.app.AlertDialog.Builder(this).setMessage("删除后不会在重启时补回，是否删除？")
                    .setNegativeButton("取消", null).setPositiveButton("删除", (dialog, which) -> task("正在删除…", () -> { local.removeSource(key); return local.sources(); }, list -> { sources = list; results = new JSONArray(); loadSourceSelection(); showSources(); })).show()).setNegativeButton("取消", null).show());
        }
    }
    private void showConfig() {
        page(Screen.CONFIG, "添加来源");
        content.addView(label("支持粘贴订阅地址或 CMS JSON。", 17));
        EditText value = input(content, "订阅地址或 JSON", "", InputType.TYPE_CLASS_TEXT);
        value.setSingleLine(false);
        button(content, "导入", () -> task("正在导入…", () -> local.importSources(value.getText().toString()), count -> {
            sources = local.sources(); loadSourceSelection(); showSources(); setNotice("已新增 " + count + " 个来源");
        }));
        button(content, "返回", this::showSources);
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
