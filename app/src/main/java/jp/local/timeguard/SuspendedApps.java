package jp.local.timeguard;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.ResolveInfo;
import java.util.HashSet;
import java.util.Set;

/** Family Linkが使用停止にしているアプリを調べる。 */
final class SuspendedApps {
    /** 対象アプリの半分以上が止まっていれば、Family Linkの制限中とみなす。個別にブロックしたアプリだけでは該当しない。 */
    private static final int MIN_APPS = 3;

    final Set<String> suspended = new HashSet<>();
    int total;

    static SuspendedApps scan(Context c) {
        SuspendedApps s = new SuspendedApps();
        Set<String> always = UsageMonitor.alwaysAllowed(c);
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        Set<String> seen = new HashSet<>();
        for (ResolveInfo r : c.getPackageManager().queryIntentActivities(launcher, 0)) {
            ApplicationInfo a = r.activityInfo.applicationInfo;
            if (always.contains(a.packageName) || !seen.add(a.packageName)) continue;
            s.total++;
            if ((a.flags & ApplicationInfo.FLAG_SUSPENDED) != 0) s.suspended.add(a.packageName);
        }
        return s;
    }

    boolean familyLinkLocked() {
        return suspended.size() >= MIN_APPS && suspended.size() * 2 >= total;
    }
}
