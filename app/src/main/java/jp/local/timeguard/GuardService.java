package jp.local.timeguard;

import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.time.LocalDate;
import java.util.Collections;
import java.util.Set;

/** 上限を超えたら対象アプリの上に制限画面を出す。ユーザー補助なので再起動後もOSが自動で開始する。 */
public class GuardService extends AccessibilityService {
    private static final String TAG = "TimeGuard";
    private static final long TICK_MS = 2_000;
    private static final long WARN_MS = 5 * 60_000L;
    private static final long NEAR_MS = 10 * 60_000L;
    private static final long GUARD_MS = 150;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private Config config;
    private UsageMonitor monitor;
    private Notifier notifier;
    private LinearLayout overlay;
    private TextView message;
    private String windowPkg;
    private LocalDate warnedDay;
    private int flPoll;
    private boolean shutdownRegistered;
    private final BroadcastReceiver shutdown = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            Log.i(TAG, "shutdown");
            if (config == null || !config.followFamilyLink()) return;
            FamilyLinkFollow state = config.familyLinkState();
            state.onShutdown(LocalDate.now().toString(), currentBoot(), System.currentTimeMillis());
            config.saveFamilyLinkState(state);
        }
    };
    private Set<String> flHeldApps = Collections.emptySet();
    private final SettingsShield shield = new SettingsShield();
    private LinearLayout cover;
    private boolean closing;
    private final Runnable guardAgain = () -> guard(false);
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            guard(false);
            check();
            handler.postDelayed(this, TICK_MS);
        }
    };

    @Override protected void onServiceConnected() {
        config = new Config(this);
        monitor = new UsageMonitor(this, config);
        notifier = new Notifier(this);
        notifier.retry(() -> { });
        if (Recovery.onRunning(this)) notifier.sendThrottled("restored", Notifier.HIGH,
                getString(R.string.notify_restored_title), getString(R.string.notify_restored_body));
        HeartbeatReceiver.schedule(this, 20_000);
        if (!shutdownRegistered) registerReceiver(shutdown, new IntentFilter(Intent.ACTION_SHUTDOWN));
        shutdownRegistered = true;
        detectReboot();
        handler.removeCallbacks(tick);
        handler.post(tick);
        Log.i(TAG, "service connected");
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (config == null || event.getPackageName() == null) return;
        String pkg = event.getPackageName().toString();
        boolean opened = event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED;
        if (opened) windowPkg = pkg;
        // 設定の画面は、読む前にまず覆う。ほかのアプリの画面が開いたときも、裏に見えていないか確かめる
        if (opened || isSettings(pkg)) guard(opened && isSettings(pkg));
        if (opened) check();
    }

    private void detectReboot() {
        int boots = Settings.Global.getInt(getContentResolver(), Settings.Global.BOOT_COUNT, 0);
        int known = config.bootCount();
        config.setBootCount(boots);
        if (known < 0 || boots == known || !monitor.hasAccess()) return;
        long used = monitor.refresh();
        rollDay(LocalDate.now());
        config.addLogReboot();
        if (used >= limitMs()) notifier.send(Notifier.HIGH, getString(R.string.notify_reboot_title),
                getString(R.string.notify_reboot_body, used / 60_000));
    }

    private long limitMs() {
        LocalDate today = LocalDate.now();
        return (config.effectiveLimitMinutes(today) + config.extraMinutes(today)) * 60_000L;
    }

    /** 上限が近いときと達したときに、延長ボタン付きで保護者に知らせる。同じ上限では1回ずつ。 */
    private void notifyLimit(LocalDate today, boolean over, long used) {
        long limit = limitMs() / 60_000;
        String key = today + "/" + limit + (over ? "/over" : "/near");
        if (key.equals(config.limitNotice())) return;
        config.setLimitNotice(key);
        notifier.sendWithExtend(Notifier.MID,
                getString(over ? R.string.notify_limit_over_title : R.string.notify_limit_near_title),
                getString(R.string.notify_limit_body, used / 60_000, limit), today);
    }

    /** 日付が変わっていたら前日のまとめを送る。 */
    private void rollDay(LocalDate today) {
        String day = config.logDay();
        if (day.equals(today.toString())) return;
        if (!day.isEmpty()) notifier.send(Notifier.LOW, getString(R.string.notify_summary_title, day),
                getString(R.string.notify_summary_body, config.logUsedMinutes(), config.logReboots()));
        config.startLog(today);
    }

    /**
     * 再起動で外れたFamily Linkの制限を代わりに続ける対象のアプリ。続けていなければ空。
     * アプリ一覧を調べるのは重いので、10秒に1回にする。
     */
    private Set<String> familyLinkHeldApps(LocalDate today) {
        if (!config.followFamilyLink()) return Collections.emptySet();
        if (flPoll++ % 5 != 0) return flHeldApps;
        SuspendedApps apps = SuspendedApps.scan(this);
        int boot = currentBoot();
        FamilyLinkFollow state = config.familyLinkState();
        FamilyLinkFollow.Result r = state.update(apps.familyLinkLocked(), today.toString(), boot,
                System.currentTimeMillis());
        config.saveFamilyLinkState(state);
        if (r == FamilyLinkFollow.Result.ACTIVE) config.setFamilyLinkBlocked(apps.suspended);
        if (r == FamilyLinkFollow.Result.HELD) {
            if (flHeldApps.isEmpty()) {
                Log.i(TAG, "family link limit held");
                config.setFamilyLinkHeldDay(today.toString());
                notifier.sendThrottled("fl_held", Notifier.HIGH, getString(R.string.notify_fl_held_title),
                        getString(R.string.notify_fl_held_body));
            }
            flHeldApps = config.familyLinkBlocked();
        } else {
            if (!flHeldApps.isEmpty()) config.setFamilyLinkHeldDay("");
            flHeldApps = Collections.emptySet();
        }
        return flHeldApps;
    }

    private int currentBoot() {
        return Settings.Global.getInt(getContentResolver(), Settings.Global.BOOT_COUNT, 0);
    }

    private static boolean isSettings(String pkg) {
        return pkg.equals("com.android.settings") || pkg.endsWith("packageinstaller");
    }

    private void check() {
        try {
            if (!monitor.hasAccess()) {
                // 使用履歴を読めないと時間を計れないため、許可されるまで対象アプリを止める
                notifier.sendThrottled("usage_off", Notifier.HIGH,
                        getString(R.string.notify_usage_off_title), getString(R.string.notify_usage_off_body));
                monitorExemptOnly();
                return;
            }
            long used = monitor.refresh();
            LocalDate today = LocalDate.now();
            rollDay(today);
            int usedMinutes = (int) (used / 60_000);
            if (usedMinutes != config.logUsedMinutes()) config.setLogUsedMinutes(usedMinutes);
            if (monitor.takeBurst()) notifier.sendThrottled("burst", Notifier.HIGH,
                    getString(R.string.notify_burst_title), getString(R.string.notify_burst_body));
            long left = limitMs() - used;
            String fg = monitor.foreground();
            boolean restrictedApp = !monitor.isExempt(fg);
            Set<String> held = familyLinkHeldApps(today);
            if (restrictedApp && left <= NEAR_MS) {
                notifyLimit(today, left <= 0, used);
                notifier.pollExtensions();
            }
            if (left <= 0 && restrictedApp) {
                show(getString(R.string.block_over, used / 60_000));
            } else if (fg != null && held.contains(fg)) {
                show(getString(R.string.block_family_link));
            } else {
                hide();
                if (left > 0 && left <= WARN_MS && restrictedApp && !today.equals(warnedDay)) {
                    warnedDay = today;
                    Toast.makeText(this, getString(R.string.warn_left, left / 60_000 + 1),
                            Toast.LENGTH_LONG).show();
                }
            }
        } catch (RuntimeException e) {
            Log.e(TAG, "check failed", e);
        }
    }

    private void monitorExemptOnly() {
        boolean exempt = windowPkg == null || UsageMonitor.alwaysAllowed(this).contains(windowPkg)
                || config.allowed().contains(windowPkg);
        if (exempt) hide();
        else show(getString(R.string.block_no_access));
    }

    /**
     * 設定アプリでこのアプリの名前が出る画面は、止める操作につながるため閉じる。
     * 閉じるまでの間に強制停止を押されないよう、設定の画面は先に覆い、名前がないと確かめてから外す。
     * 画面の文言は機種ごとに違うので、名前（全言語分）だけで判定する。保護者の認証後5分間は通す。
     */
    private void guard(boolean opened) {
        handler.removeCallbacks(guardAgain);
        if (config == null) return;
        try {
            String text = config.hasPin() && !config.parentUnlocked() ? settingsText() : null;
            boolean mine = false;
            if (text != null)
                for (String name : getResources().getStringArray(R.array.app_names)) mine |= text.contains(name);
            boolean close = shield.update(text, mine, opened, SystemClock.uptimeMillis());
            if (shield.covered) cover();
            else uncover();
            if (close) closeSettings();
            else closing = false;
            if (shield.covered) handler.postDelayed(guardAgain, GUARD_MS);
        } catch (RuntimeException e) {
            Log.e(TAG, "guard failed", e);
        }
    }

    /**
     * 見えている設定画面の文字。設定画面がなければnull、まだ読めなければ空。
     * 分割画面や確認ダイアログの裏も見るため、操作中の画面だけでなく全部の画面を読む。
     */
    private String settingsText() {
        StringBuilder out = null;
        boolean unreadable = false;
        for (AccessibilityWindowInfo w : getWindows()) {
            if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
            AccessibilityNodeInfo root = w.getRoot();
            if (root == null) {
                unreadable = true;
                continue;
            }
            if (root.getPackageName() == null || !isSettings(root.getPackageName().toString())) continue;
            if (out == null) out = new StringBuilder();
            collectText(root, out, 0);
        }
        if (out != null) return out.toString();
        return unreadable && windowPkg != null && isSettings(windowPkg) ? "" : null;
    }

    private void closeSettings() {
        performGlobalAction(GLOBAL_ACTION_HOME);
        if (closing) return;
        closing = true;
        Log.i(TAG, "settings page closed");
        notifier.sendThrottled("settings", Notifier.MID, getString(R.string.notify_settings_title),
                getString(R.string.notify_settings_body));
        Toast.makeText(this, getString(R.string.protect_toast),
                Toast.LENGTH_LONG).show();
    }

    private void cover() {
        if (cover != null) return;
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setGravity(Gravity.CENTER);
        v.setBackgroundColor(Color.rgb(18, 52, 45));
        TextView t = new TextView(this);
        t.setText(getString(R.string.shield_checking));
        t.setTextColor(Color.WHITE);
        t.setTextSize(18);
        t.setGravity(Gravity.CENTER);
        v.addView(t);
        v.addView(button(getString(R.string.block_home), () -> performGlobalAction(GLOBAL_ACTION_HOME)));
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.OPAQUE);
        getSystemService(WindowManager.class).addView(v, lp);
        cover = v;
    }

    private void uncover() {
        if (cover == null) return;
        getSystemService(WindowManager.class).removeView(cover);
        cover = null;
    }

    /** Compose製の設定画面では findAccessibilityNodeInfosByText が効かないため、木をたどって読む。 */
    private static void collectText(AccessibilityNodeInfo node, StringBuilder out, int depth) {
        if (node == null || depth > 40) return;
        if (node.getText() != null) out.append(node.getText()).append('\n');
        if (node.getContentDescription() != null) out.append(node.getContentDescription()).append('\n');
        for (int i = 0; i < node.getChildCount(); i++) collectText(node.getChild(i), out, depth + 1);
    }

    private void show(String text) {
        if (overlay != null) {
            message.setText(text);
            return;
        }
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setGravity(Gravity.CENTER);
        v.setBackgroundColor(Color.rgb(18, 52, 45));
        int pad = (int) (24 * getResources().getDisplayMetrics().density);
        v.setPadding(pad, pad, pad, pad);
        message = new TextView(this);
        message.setText(text);
        message.setTextColor(Color.WHITE);
        message.setTextSize(22);
        message.setGravity(Gravity.CENTER);
        message.setPadding(0, 0, 0, pad);
        v.addView(message);
        v.addView(button(getString(R.string.block_home), () -> performGlobalAction(GLOBAL_ACTION_HOME)));
        v.addView(button(getString(R.string.block_extend), () -> {
            performGlobalAction(GLOBAL_ACTION_HOME);
            startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }));
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.OPAQUE);
        getSystemService(WindowManager.class).addView(v, lp);
        overlay = v;
        Log.i(TAG, "block shown: " + monitor.foreground());
    }

    private Button button(String label, Runnable action) {
        Button b = new Button(this);
        b.setText(label);
        b.setOnClickListener(x -> action.run());
        return b;
    }

    private void hide() {
        if (overlay == null) return;
        getSystemService(WindowManager.class).removeView(overlay);
        overlay = null;
        message = null;
        Log.i(TAG, "block hidden");
    }

    @Override public void onInterrupt() { }

    @Override public boolean onUnbind(Intent intent) {
        if (notifier != null && !HeartbeatReceiver.serviceEnabled(this)) {
            HeartbeatReceiver.schedule(this, 5_000); // すぐに自動復旧を試す
            notifier.sendThrottled("service_off", Notifier.HIGH,
                    getString(R.string.notify_stopped_title), getString(R.string.notify_stopped_body));
        }
        return super.onUnbind(intent);
    }

    @Override public void onDestroy() {
        if (shutdownRegistered) unregisterReceiver(shutdown);
        shutdownRegistered = false;
        handler.removeCallbacks(tick);
        handler.removeCallbacks(guardAgain);
        uncover();
        hide();
        super.onDestroy();
    }
}
