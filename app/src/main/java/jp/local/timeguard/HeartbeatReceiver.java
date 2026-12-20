package jp.local.timeguard;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.os.UserManager;
import android.provider.Settings;

/**
 * 約15分ごとに動作状態を確かめる。正常なら信号を送り、止められていれば通知する。
 * 再起動後の初回ロック解除前は本体が動けないので、ここだけが動いて信号を送る。
 */
public class HeartbeatReceiver extends BroadcastReceiver {
    private static final long INTERVAL_MS = 15 * 60_000L;

    static void schedule(Context c, long delayMs) {
        PendingIntent pi = PendingIntent.getBroadcast(c, 0, new Intent(c, HeartbeatReceiver.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        c.getSystemService(AlarmManager.class).setAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + delayMs, pi);
    }

    static boolean serviceEnabled(Context c) {
        String s = Settings.Secure.getString(c.getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        return s != null && s.contains(c.getPackageName() + "/");
    }

    @Override public void onReceive(Context c, Intent i) {
        if (Intent.ACTION_LOCKED_BOOT_COMPLETED.equals(i.getAction())) {
            schedule(c, 30_000); // 通信がつながるのを待つ
            return;
        }
        schedule(c, INTERVAL_MS);
        Recovery.restoreIfStopped(c);
        if (!c.getSystemService(UserManager.class).isUserUnlocked()) {
            // 通常の保存領域はまだ読めない。止められている場合は送らず、途絶えとして伝わるようにする
            if (serviceEnabled(c)) {
                PendingResult locked = goAsync();
                Notifier.lockedHeartbeat(c, locked::finish);
            }
            return;
        }
        Notifier n = new Notifier(c);
        boolean service = serviceEnabled(c);
        boolean usage = new UsageMonitor(c, new Config(c)).hasAccess();
        PendingResult r = goAsync();
        if (service && usage) {
            n.heartbeat(r::finish);
        } else {
            if (!service) n.sendThrottled("service_off", Notifier.HIGH,
                    c.getString(R.string.notify_not_running_title), c.getString(R.string.notify_not_running_body));
            if (!usage) n.sendThrottled("usage_off", Notifier.HIGH,
                    c.getString(R.string.notify_usage_off_title), c.getString(R.string.notify_usage_off_body));
            // 通知が間引かれたときも、残っている分はここで送り直す
            n.retry(r::finish);
        }
    }
}
