package android.content;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Synchronous in-memory prefs fixture; never touches device or user prefs. */
public final class SharedPreferences {
    private final Map<String, String> values = new HashMap<>();
    public int writes;
    public boolean failCommit;

    public String getString(String key, String fallback) { return values.getOrDefault(key, fallback); }
    public Map<String, String> getAll() { return new HashMap<>(values); }
    public Editor edit() { return new Editor(); }

    public final class Editor {
        private final Map<String, String> pending = new HashMap<>();
        private final Set<String> removed = new HashSet<>();
        public Editor putString(String key, String value) {
            if (value == null) return remove(key);
            pending.put(key, value);
            removed.remove(key);
            return this;
        }
        public Editor remove(String key) {
            removed.add(key);
            pending.remove(key);
            return this;
        }
        public boolean commit() {
            // Android updates the in-memory map even if the disk write fails.
            for (String key : removed) values.remove(key);
            values.putAll(pending);
            writes++;
            return !failCommit;
        }
        public void apply() { commit(); }
    }
}
