package family.libretv.tv;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.util.Log;
import org.json.*;

/**
 * Feeds the complete episode list of one title to PICO's system player.
 *
 * <p>The player builds its playlist from the {@code files_list_uri} intent extra by querying that
 * URI with {@code mime_type LIKE 'video/*'} and reading the columns below, so serving them here
 * puts every episode of the title into the system player's playlist instead of a single one.
 *
 * <p>Columns: {@code identification}, {@code name}, {@code path}, {@code duration}, {@code width},
 * {@code height}, {@code orientation}, {@code type} (1 = 2D), {@code hasRecognized}, {@code mime_type}.
 */
public final class PlaylistProvider extends ContentProvider {
    static final String AUTHORITY = "family.libretv.standalone.playlist";
    private static final String TAG = "PlaylistProvider";
    private static final String[] COLUMNS = {"identification", "name", "path", "duration", "width",
            "height", "orientation", "type", "hasRecognized", "mime_type"};
    private static final Object LOCK = new Object();
    private static String publishedId;
    private static JSONArray publishedEpisodes;

    /** Content URI the player should query for the given history entry. */
    static Uri uriFor(String historyId) {
        return Uri.parse("content://" + AUTHORITY + "/" + Uri.encode(historyId));
    }

    /**
     * Keeps the list of the title being launched in memory. The player queries right after the
     * launch, while the history write may still be in flight, so the snapshot is served first.
     */
    static void publish(String historyId, JSONArray episodes) {
        synchronized (LOCK) {
            publishedId = historyId;
            try { publishedEpisodes = episodes == null ? null : new JSONArray(episodes.toString()); }
            catch (JSONException e) { publishedEpisodes = episodes; }
        }
    }

    @Override public boolean onCreate() { return true; }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        MatrixCursor cursor = new MatrixCursor(COLUMNS);
        try {
            String id = uri.getLastPathSegment();
            JSONArray episodes = id == null ? null : episodes(id);
            if (episodes != null) {
                for (int i = 0; i < episodes.length(); i++) {
                    JSONObject episode = episodes.optJSONObject(i);
                    String path = episode == null ? "" : episode.optString("url");
                    if (path.isEmpty()) continue;
                    String name = episode.optString("name");
                    cursor.addRow(new Object[]{path, name.isEmpty() ? "第 " + (cursor.getCount() + 1) + " 集" : name,
                            path, 0L, 0, 0, 0, 1, 0, "video/*"});
                }
            }
            Log.i(TAG, "query " + uri + " rows=" + cursor.getCount());
        } catch (Exception e) { Log.w(TAG, "query failed: " + e); }
        return cursor;
    }

    private JSONArray episodes(String id) {
        synchronized (LOCK) {
            if (id.equals(publishedId) && publishedEpisodes != null) return publishedEpisodes;
        }
        Context context = getContext();
        if (context == null) return null;
        SharedPreferences prefs = context.getApplicationContext().getSharedPreferences(PlaybackHistory.PREFS, 0);
        JSONObject entry = new PlaybackHistory(prefs).find(id);
        JSONArray groups = entry == null ? null : entry.optJSONArray("groups");
        return groups == null ? null : LocalRepository.lineEpisodes(groups, entry.optInt("line", 0));
    }

    @Override public String getType(Uri uri) { return "vnd.android.cursor.dir/video"; }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { throw new UnsupportedOperationException(); }
}
