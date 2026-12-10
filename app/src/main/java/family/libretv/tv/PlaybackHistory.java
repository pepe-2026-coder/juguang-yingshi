package family.libretv.tv;

import android.content.SharedPreferences;
import java.io.IOException;
import org.json.*;

/**
 * Local playback history.
 *
 * <p>Each entry keeps the identity of the title, the complete episode list of every playback
 * line and the episode that was played last, so a session can be resumed at any time — even
 * when the source is unreachable later on.
 */
final class PlaybackHistory {
    static final String PREFS = "standalone-playback";
    static final String KEY = "history";
    private static final int MAX_ENTRIES = 100;
    private static final Object LOCK = new Object();
    private final SharedPreferences prefs;

    PlaybackHistory(SharedPreferences prefs) {
        this.prefs = prefs;
    }

    /** Entries, newest first. */
    JSONArray all() {
        synchronized (LOCK) {
            try { return new JSONArray(prefs.getString(KEY, "[]")); }
            catch (Exception ignored) { return new JSONArray(); }
        }
    }

    JSONObject find(String id) {
        if (id == null || id.isEmpty()) return null;
        JSONArray entries = all();
        for (int i = 0; i < entries.length(); i++) {
            JSONObject entry = entries.optJSONObject(i);
            if (entry != null && id.equals(entry.optString("id"))) return entry;
        }
        return null;
    }

    /** The most recently played entry, or null when nothing was watched yet. */
    JSONObject latest() {
        JSONArray entries = all();
        return entries.length() == 0 ? null : entries.optJSONObject(0);
    }

    /** Inserts or refreshes an entry and moves it to the front of the list. */
    void record(JSONObject entry) throws IOException {
        if (entry == null) return;
        String id = entry.optString("id");
        if (id.isEmpty()) return;
        synchronized (LOCK) {
            JSONArray next = new JSONArray().put(entry), old = all();
            for (int i = 0; i < old.length() && next.length() < MAX_ENTRIES; i++) {
                JSONObject previous = old.optJSONObject(i);
                if (previous != null && !id.equals(previous.optString("id"))) next.put(previous);
            }
            if (!prefs.edit().putString(KEY, next.toString()).commit()) throw new IOException("播放历史保存失败");
        }
    }

    void remove(String id) throws IOException {
        synchronized (LOCK) {
            JSONArray next = new JSONArray(), old = all();
            for (int i = 0; i < old.length(); i++) {
                JSONObject entry = old.optJSONObject(i);
                if (entry != null && !id.equals(entry.optString("id"))) next.put(entry);
            }
            if (!prefs.edit().putString(KEY, next.toString()).commit()) throw new IOException("播放历史删除失败");
        }
    }

    void clear() throws IOException {
        synchronized (LOCK) {
            if (!prefs.edit().remove(KEY).commit()) throw new IOException("播放历史清空失败");
        }
    }

    /** Stable identity of a title inside one source. */
    static String identity(String sourceKey, String vodId) {
        return sourceKey + "|" + vodId;
    }
}
