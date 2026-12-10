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
    private enum Screen { SEARCH, DETAIL, SOURCES, CONFIG }
    private Screen screen = Screen.SEARCH;
    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private final ExecutorService searches = Executors.newSingleThreadExecutor();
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
    private JSONArray sources = new JSONArray(), results = new JSONArray(), episodes = new JSONArray();
    private JSONObject selected, detailSource, detailInfo = new JSONObject();
    private final Set<String> enabledSources = new HashSet<>();
    private final PosterLoader posters = new PosterLoader();
    private RecyclerView resultsView;
    private GridLayoutManager resultsLayout;
    private int resultColumns, resultIndex, resultFocusTicket, episodeIndex;
    private String query = "", title = "";

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN, WindowManager.LayoutParams.FLAG_FULLSCREEN);
        try { local = new LocalRepository(this); sources = local.sources(); loadSourceSelection(); showSearch(); }
        catch (Exception e) { showSearch(); setNotice("来源读取失败：" + e.getMessage()); }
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
        button(navigation, "来源", this::showSources);
        String active = next == Screen.SOURCES || next == Screen.CONFIG ? "来源" : "搜索";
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
            if (code == KeyEvent.KEYCODE_DPAD_DOWN) { if (results.length() > 0) focusResult(0, 0); return true; }
            return false;
        });
        stopSearchButton.setOnKeyListener((v, code, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (code == KeyEvent.KEYCODE_DPAD_LEFT) { search.requestFocus(); return true; }
            if (code == KeyEvent.KEYCODE_DPAD_DOWN && results.length() > 0) { focusResult(0, 0); return true; }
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
                String extra = item.optString("year"); String remarks = item.optString("remarks");
                card.metadata.setText(extra.isEmpty() ? remarks : remarks.isEmpty() ? extra : extra + "  ·  " + remarks);
                card.setContentDescription(item.optString("name") + "，" + item.optString("sourceName") + "，" + remarks);
                posters.load(card.image, item.optString("pic"));
                card.onFocused = () -> { int current = holder.getBindingAdapterPosition(); if (current != RecyclerView.NO_POSITION) resultIndex = current; };
                card.setOnClickListener(v -> {
                    int current = holder.getBindingAdapterPosition();
                    if (!busy && current != RecyclerView.NO_POSITION) loadDetail(results.optJSONObject(current), current);
                });
                card.setOnKeyListener((v, key, event) -> {
                    if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                    int index = holder.getBindingAdapterPosition();
                    if (index == RecyclerView.NO_POSITION) return false;
                    if (key == KeyEvent.KEYCODE_DPAD_UP) { if (index < resultColumns) search.requestFocus(); else focusResult(index - resultColumns, 0); return true; }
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
        if (results.length() > 0) focusResult(Math.min(resultIndex, results.length() - 1), 0); else search.requestFocus();
    }

    private int fitPosterHeight(int preferred) {
        if (resultsView == null || resultsView.getHeight() == 0) return preferred;
        android.graphics.Paint paint = new android.graphics.Paint(); int labels = 0;
        for (int size : new int[]{18, 14, 13}) {
            paint.setTextSize(size * getResources().getDisplayMetrics().scaledDensity);
            android.graphics.Paint.FontMetricsInt metrics = paint.getFontMetricsInt(); labels += metrics.bottom - metrics.top;
        }
        int available = resultsView.getHeight() - resultsView.getPaddingTop() - resultsView.getPaddingBottom() - labels - dp(15 + 12 + 17 + 8);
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
                "「" + query + "」 · " + results.length() + " 个结果 · " + searchCompleted + " / " + searchTotal + " 个来源完成 · " + searchFailed + " 个不可用" + (searching ? " · 正在搜索…" : " · 已结束"));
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
            query = keyword; results = new JSONArray(); resultIndex = 0; searchCompleted = 0; searchFailed = 0; searchTotal = chosen.length(); searching = true;
            showSearch();
            searchFuture = searches.submit(() -> {
                try {
                    local.search(keyword, chosen, (added, completed, total, failed) -> main.post(() -> {
                        if (token != searchToken || isDestroyed()) return;
                        int start = results.length();
                        for (int i = 0; i < added.length(); i++) results.put(added.optJSONObject(i));
                        searchCompleted = completed; searchTotal = total; searchFailed = failed;
                        if (screen == Screen.SEARCH) {
                            if (added.length() > 0) resultsView.getAdapter().notifyItemRangeInserted(start, added.length());
                            updateSearchSummary();
                        }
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
            selected = item; resultIndex = index; detailSource = savedSource;
            episodes = detail.optJSONArray("episodes");
            if (episodes == null || episodes.length() == 0) throw new Exception("此来源没有可播放集数");
            JSONObject info = detail.optJSONObject("videoInfo");
            detailInfo = info == null ? new JSONObject() : info;
            title = info == null ? item.optString("name") : info.optString("title", item.optString("name"));
            episodeIndex = 0;
            showDetail();
        });
    }
    private void showDetail() {
        page(Screen.DETAIL, "影片详情");
        button(content, "‹ 返回搜索结果", this::showSearch);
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
        TextView source = label(selected.optString("sourceName") + "   ·   共 " + episodes.length() + " 集", 16);
        source.setTextColor(PiankeUi.CYAN); info.addView(source);
        TextView description = label("", 16); description.setMaxLines(3);
        String desc = detailInfo.optString("desc");
        description.setText(desc.isEmpty() ? "选好剧集，开始观看。" : Html.fromHtml(desc));
        description.setTextColor(Color.rgb(175, 190, 207)); info.addView(description);
        content.addView(label("选择剧集", 21));
        int columns = getResources().getConfiguration().screenWidthDp >= 900 ? 8 : 6;
        GridLayout grid = new GridLayout(this); grid.setColumnCount(columns); content.addView(grid);
        ArrayList<Button> buttons = new ArrayList<>();
        for (int i = 0; i < episodes.length(); i++) {
            final int index = i;
            Button episode = new Button(this); episode.setText("第 " + (i + 1) + " 集"); episode.setTextSize(17);
            episode.setFocusableInTouchMode(true); episode.setAllCaps(false); episode.setTextColor(Color.WHITE);
            episode.setBackground(PiankeUi.focus(this, i == episodeIndex)); PiankeUi.roundOutline(episode, PiankeUi.RADIUS);
            int width = (getResources().getConfiguration().screenWidthDp - 80) / columns;
            GridLayout.LayoutParams params = new GridLayout.LayoutParams(); params.width = dp(width - 10); params.height = dp(50);
            params.setMargins(dp(4), dp(5), dp(4), dp(5)); grid.addView(episode, params);
            episode.setOnClickListener(v -> { if (!busy) preparePlayback(index); }); buttons.add(episode);
        }
        if (!buttons.isEmpty()) buttons.get(Math.min(episodeIndex, buttons.size() - 1)).requestFocus();
    }
    /** Playback is handed to PICO's own player; nothing is decoded in-process. */
    private void preparePlayback(int index) {
        String upstream = episodes.optString(index);
        if (upstream.isEmpty()) { setNotice("这一集没有可播放地址"); return; }
        episodeIndex = index;
        try {
            Intent launch = new Intent(Intent.ACTION_VIEW);
            launch.setData(android.net.Uri.parse(upstream));
            launch.setComponent(new android.content.ComponentName("com.picoxr.videoplayer", "com.picoxr.videoplayer.platform.MainActivity"));
            startActivity(launch);
        } catch (Exception e) { setNotice("无法调起 PICO 播放器：" + e.getMessage()); }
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
            case DETAIL: case SOURCES: case CONFIG: showSearch(); break;
            case SEARCH: if (searching) { cancelSearch(); updateSearchSummary(); } else super.onBackPressed(); break;
            default: super.onBackPressed();
        }
    }
    @Override protected void onDestroy() { cancelSearch(); searches.shutdownNow(); generation++; network.shutdownNow(); posters.close(); main.removeCallbacksAndMessages(null); super.onDestroy(); }
}
