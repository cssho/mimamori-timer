package jp.local.timeguard;

import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.os.Process;
import android.telecom.TelecomManager;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/** OSの使用履歴から今日の使用時間を求める。再起動や本アプリの停止中の分も後から数えられる。 */
final class UsageMonitor {
    private static final long LOOKBACK_MS = 6 * 3_600_000L;
    private static final String FAMILY_LINK = "com.google.android.apps.kids.familylinkhelper";
    private final Context context;
    private final Config config;
    private UsageTracker tracker;
    private LocalDate day;
    private Set<String> exempt;
    private long queriedUntil;
    private final BurstDetector familyLinkOpens = new BurstDetector(5, 60_000);
    private boolean burst;

    UsageMonitor(Context context, Config config) {
        this.context = context;
        this.config = config;
    }

    boolean hasAccess() {
        AppOpsManager ops = context.getSystemService(AppOpsManager.class);
        return ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(), context.getPackageName()) == AppOpsManager.MODE_ALLOWED;
    }

    static Set<String> alwaysAllowed(Context c) {
        Set<String> s = new HashSet<>(Arrays.asList(c.getPackageName(), "android",
                "com.android.systemui", "com.android.settings", "com.android.phone",
                "com.android.server.telecom", "com.android.incallui", "com.android.emergency",
                "com.google.android.deskclock", "com.google.android.gms",
                "com.google.android.gms.supervision", "com.google.android.permissioncontroller",
                "com.google.android.packageinstaller"));
        String dialer = c.getSystemService(TelecomManager.class).getDefaultDialerPackage();
        if (dialer != null) s.add(dialer);
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        for (ResolveInfo r : c.getPackageManager().queryIntentActivities(home, 0))
            s.add(r.activityInfo.packageName);
        return s;
    }

    long refresh() {
        LocalDate today = LocalDate.now();
        Set<String> nowExempt = alwaysAllowed(context);
        nowExempt.addAll(config.allowed());
        long now = System.currentTimeMillis();
        if (!today.equals(day) || !nowExempt.equals(exempt)) {
            day = today;
            exempt = nowExempt;
            long midnight = today.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
            tracker = new UsageTracker(midnight, exempt);
            queriedUntil = midnight - LOOKBACK_MS;
        }
        UsageEvents events = context.getSystemService(UsageStatsManager.class)
                .queryEvents(queriedUntil, now);
        UsageEvents.Event e = new UsageEvents.Event();
        long newest = queriedUntil;
        while (events != null && events.getNextEvent(e)) {
            UsageTracker.Kind kind = kindOf(e.getEventType());
            if (kind != null)
                tracker.onEvent(e.getTimeStamp(), kind, e.getPackageName(), e.getClassName());
            // 起動時に読む過去の履歴では通知しないよう、直近の分だけを見る
            if (kind == UsageTracker.Kind.RESUMED && now - e.getTimeStamp() < 5 * 60_000L
                    && FAMILY_LINK.equals(e.getPackageName())
                    && familyLinkOpens.onOpen(e.getTimeStamp())) burst = true;
            newest = Math.max(newest, e.getTimeStamp() + 1);
        }
        queriedUntil = newest;
        long saved = config.savedUsedMs(day);
        long used = Math.max(tracker.usedAt(now), saved);
        if (used - saved >= 10_000) config.saveUsedMs(day, used);
        return used;
    }

    /** Family Linkが連続で開かれていたら一度だけ true を返す。 */
    boolean takeBurst() {
        boolean b = burst;
        burst = false;
        return b;
    }

    String foreground() { return tracker == null ? null : tracker.foreground(); }
    boolean isExempt(String pkg) { return pkg == null || (exempt != null && exempt.contains(pkg)); }

    private static UsageTracker.Kind kindOf(int type) {
        switch (type) {
            case UsageEvents.Event.ACTIVITY_RESUMED: return UsageTracker.Kind.RESUMED;
            case UsageEvents.Event.ACTIVITY_PAUSED:
            case UsageEvents.Event.ACTIVITY_STOPPED: return UsageTracker.Kind.PAUSED;
            case UsageEvents.Event.SCREEN_NON_INTERACTIVE:
            case UsageEvents.Event.DEVICE_SHUTDOWN:
            case UsageEvents.Event.DEVICE_STARTUP: return UsageTracker.Kind.CLEAR;
            default: return null;
        }
    }
}
