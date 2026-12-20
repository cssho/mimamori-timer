package jp.local.timeguard;

import android.Manifest;
import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.UserManager;
import android.provider.Settings;
import android.util.Log;

/**
 * 外されたユーザー補助を元に戻す。セーフモードで起動すると、Androidが許可を消してしまう。
 * 一度でも動いたことがある場合だけ戻し、保護者が設定を変更している5分間は戻さない。
 * 初回ロック解除前にも動くので、状態は端末保護領域に置く。
 */
final class Recovery {
    private static final String WAS_RUNNING = "was_running", RESTORED = "restored";

    private Recovery() { }

    static boolean available(Context c) {
        return c.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS)
                == PackageManager.PERMISSION_GRANTED;
    }

    static void restoreIfStopped(Context c) {
        SharedPreferences early = Notifier.earlyPrefs(c);
        if (HeartbeatReceiver.serviceEnabled(c) || !available(c)
                || !early.getBoolean(WAS_RUNNING, false)) return;
        if (c.getSystemService(UserManager.class).isUserUnlocked() && new Config(c).parentUnlocked()) return;
        ContentResolver r = c.getContentResolver();
        String others = Settings.Secure.getString(r, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        String mine = c.getPackageName() + "/" + GuardService.class.getName();
        early.edit().putBoolean(RESTORED, true).commit();
        Settings.Secure.putString(r, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                others == null || others.isEmpty() ? mine : others + ":" + mine);
        Settings.Secure.putInt(r, Settings.Secure.ACCESSIBILITY_ENABLED, 1);
        Log.i("TimeGuard", "accessibility restored");
    }

    /** 本体が動き始めたことを記録する。自動復旧の直後なら true。 */
    static boolean onRunning(Context c) {
        SharedPreferences early = Notifier.earlyPrefs(c);
        boolean restored = early.getBoolean(RESTORED, false);
        early.edit().putBoolean(WAS_RUNNING, true).remove(RESTORED).apply();
        return restored;
    }
}
