package android.content;

import java.util.HashMap;
import java.util.Map;

/** JVM-only named prefs; Context can be recreated over the same backing store. */
public final class Context {
    public static final int MODE_PRIVATE = 0;
    private final Map<String, SharedPreferences> stores;

    public Context() { this(new HashMap<>()); }
    public Context(Map<String, SharedPreferences> stores) { this.stores = stores; }
    public SharedPreferences getSharedPreferences(String name, int mode) {
        return stores.computeIfAbsent(name, unused -> new SharedPreferences());
    }
}
