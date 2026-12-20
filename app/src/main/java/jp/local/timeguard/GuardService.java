package jp.local.timeguard;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.time.LocalDate;

/** 上限を超えたら対象アプリの上に制限画面を出す。ユーザー補助なので再起動後もOSが自動で開始する。 */
public class GuardService extends AccessibilityService {
    private static final String TAG = "TimeGuard";
    private static final long TICK_MS = 2_000;
    private static final long WARN_MS = 5 * 60_000L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private Config config;
    private UsageMonitor monitor;
    private Notifier notifier;
    private LinearLayout overlay;
    private TextView message;
    private String windowPkg;
    private LocalDate warnedDay;
    private final Runnable protect = this::protectSelf;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            check();
            handler.postDelayed(this, TICK_MS);
        }
    };

    @Override protected void onServiceConnected() {
        config = new Config(this);
        monitor = new UsageMonitor(this, config);
        notifier = new Notifier(this);
        notifier.retry();
        HeartbeatReceiver.schedule(this, 20_000);
        detectReboot();
        handler.removeCallbacks(tick);
        handler.post(tick);
        Log.i(TAG, "service connected");
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (config == null || event.getPackageName() == null) return;
        String pkg = event.getPackageName().toString();
        if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            windowPkg = pkg;
            check();
        }
        if (isSettings(pkg)) {
            // 画面の中身は開いた後に描画されるので、少し遅らせても確かめる
            protectSelf();
            handler.removeCallbacks(protect);
            handler.postDelayed(protect, 400);
        }
    }

    private void detectReboot() {
        int boots = Settings.Global.getInt(getContentResolver(), Settings.Global.BOOT_COUNT, 0);
        int known = config.bootCount();
        config.setBootCount(boots);
        if (known < 0 || boots == known || !monitor.hasAccess()) return;
        long used = monitor.refresh();
        rollDay(LocalDate.now());
        config.addLogReboot();
        if (used >= limitMs()) notifier.send(Notifier.HIGH, "上限の後に再起動されました",
                "今日の使用時間は" + used / 60_000 + "分です。見守りタイマーは再開しました");
    }

    private long limitMs() {
        return (config.limitMinutes() + config.extraMinutes(LocalDate.now())) * 60_000L;
    }

    /** 日付が変わっていたら前日のまとめを送る。 */
    private void rollDay(LocalDate today) {
        String day = config.logDay();
        if (day.equals(today.toString())) return;
        if (!day.isEmpty()) notifier.send(Notifier.LOW, day + " のまとめ",
                "使用時間 " + config.logUsedMinutes() + "分、再起動 " + config.logReboots() + "回");
        config.startLog(today);
    }

    private static boolean isSettings(String pkg) {
        return pkg.equals("com.android.settings") || pkg.endsWith("packageinstaller");
    }

    private void check() {
        try {
            if (windowPkg != null && isSettings(windowPkg)) protectSelf();
            if (!monitor.hasAccess()) {
                // 使用履歴を読めないと時間を計れないため、許可されるまで対象アプリを止める
                notifier.sendThrottled("usage_off", Notifier.HIGH,
                        "使用状況の許可がオフです", "見守りタイマーが時間を計れません");
                monitorExemptOnly();
                return;
            }
            long used = monitor.refresh();
            LocalDate today = LocalDate.now();
            rollDay(today);
            int usedMinutes = (int) (used / 60_000);
            if (usedMinutes != config.logUsedMinutes()) config.setLogUsedMinutes(usedMinutes);
            if (monitor.takeBurst()) notifier.sendThrottled("burst", Notifier.HIGH,
                    "Family Linkが連続で開かれました", "制限を外す操作の可能性があります");
            long left = limitMs() - used;
            boolean restrictedApp = !monitor.isExempt(monitor.foreground());
            if (left <= 0 && restrictedApp) {
                show("今日の利用時間は終わりです\n\n使った時間：" + used / 60_000 + "分");
            } else {
                hide();
                if (left > 0 && left <= WARN_MS && restrictedApp && !today.equals(warnedDay)) {
                    warnedDay = today;
                    Toast.makeText(this, "あと約" + (left / 60_000 + 1) + "分で終わりです",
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
        else show("「使用状況へのアクセス」がオフです\n\n保護者に設定を戻してもらってください");
    }

    /**
     * 設定アプリでこのアプリの名前が出る画面は、止める操作につながるため閉じる。
     * 画面の文言は機種ごとに違うので、名前だけで判定する。保護者の認証後5分間は通す。
     */
    private void protectSelf() {
        if (!config.hasPin() || config.parentUnlocked()) return;
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null || root.getPackageName() == null
                || !isSettings(root.getPackageName().toString())) return;
        StringBuilder screen = new StringBuilder();
        collectText(root, screen, 0);
        if (screen.indexOf(getString(R.string.app_name)) < 0) return;
        performGlobalAction(GLOBAL_ACTION_HOME);
        Log.i(TAG, "settings page closed");
        notifier.sendThrottled("settings", Notifier.MID, "見守りタイマーの設定画面が開かれました",
                "止める操作につながるため、自動で閉じました");
        Toast.makeText(this, "変更するには、見守りタイマーで保護者PINを入力してください",
                Toast.LENGTH_LONG).show();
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
        v.addView(button("ホームに戻る", () -> performGlobalAction(GLOBAL_ACTION_HOME)));
        v.addView(button("保護者が延長する", () -> {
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
        if (notifier != null && !HeartbeatReceiver.serviceEnabled(this))
            notifier.sendThrottled("service_off", Notifier.HIGH,
                    "見守りタイマーが止められました", "ユーザー補助がオフにされました");
        return super.onUnbind(intent);
    }

    @Override public void onDestroy() {
        handler.removeCallbacks(tick);
        handler.removeCallbacks(protect);
        hide();
        super.onDestroy();
    }
}
