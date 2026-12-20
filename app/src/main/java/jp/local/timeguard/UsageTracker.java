package jp.local.timeguard;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** 画面イベントから「対象アプリが前面にあった時間」を積算する。Android APIに依存しない。 */
final class UsageTracker {
    enum Kind { RESUMED, PAUSED, CLEAR }

    private final long dayStart;
    private final Set<String> exempt;
    private final Map<String, String> active = new HashMap<>();
    private long usedMs;
    private long lastMs;
    private String foreground;

    UsageTracker(long dayStart, Set<String> exempt) {
        this.dayStart = dayStart;
        this.exempt = exempt;
        this.lastMs = dayStart;
    }

    void onEvent(long timeMs, Kind kind, String pkg, String cls) {
        advance(timeMs);
        String key = pkg + "/" + cls;
        switch (kind) {
            case RESUMED:
                active.put(key, pkg);
                foreground = pkg;
                break;
            case PAUSED:
                active.remove(key);
                if (pkg.equals(foreground) && !active.containsValue(pkg)) foreground = null;
                break;
            case CLEAR:
                active.clear();
                foreground = null;
                break;
        }
    }

    /** 現在時刻まで進めて、今日の使用時間を返す。 */
    long usedAt(long nowMs) {
        advance(nowMs);
        return usedMs;
    }

    String foreground() { return foreground; }

    private void advance(long timeMs) {
        if (timeMs <= lastMs) return;
        if (countsNow()) usedMs += timeMs - Math.max(lastMs, dayStart);
        lastMs = timeMs;
    }

    private boolean countsNow() {
        for (String pkg : active.values()) if (!exempt.contains(pkg)) return true;
        return false;
    }
}
