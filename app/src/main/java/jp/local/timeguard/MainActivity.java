package jp.local.timeguard;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.TextStyle;
import java.util.Locale;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;

/** 残り時間の表示と、保護者PINで守られた設定。 */
public class MainActivity extends Activity {
    private Config config;
    private LinearLayout root;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        config = new Config(this);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);
        ScrollView scroll = new ScrollView(this);
        scroll.setFitsSystemWindows(true);
        scroll.addView(root);
        setContentView(scroll);
    }

    @Override protected void onResume() {
        super.onResume();
        render();
    }

    private void render() {
        root.removeAllViews();
        Recovery.restoreIfStopped(this);
        UsageMonitor monitor = new UsageMonitor(this, config);
        boolean access = monitor.hasAccess();
        String enabled = Settings.Secure.getString(getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        boolean running = enabled != null && enabled.contains(getPackageName() + "/");
        LocalDate today = LocalDate.now();
        boolean follow = config.followFamilyLink();
        boolean held = follow && config.familyLinkHeldDay().equals(today.toString());
        int limit = config.effectiveLimitMinutes(today) + config.extraMinutes(today);
        if (access) {
            long used = monitor.refresh() / 60_000;
            if (follow && used < limit) {
                // Family Linkの残り時間は読めないので、今止められているかだけを出す
                boolean locked = held || SuspendedApps.scan(this).familyLinkLocked();
                text(getString(locked ? R.string.main_fl_active : R.string.main_fl_following), 28);
                text(getString(R.string.main_used_cap, used, limit), 16);
            } else {
                text(getString(R.string.main_left, Math.max(0, limit - used)), 28);
                text(getString(R.string.main_used, used, limit), 16);
            }
        }
        if (held) text(getString(R.string.main_fl_held), 16);
        if (!access) text(getString(R.string.main_no_access), 16);
        if (!running) text(getString(R.string.main_not_running), 16);
        if (!Recovery.available(this)) text(getString(R.string.main_no_recovery), 14);
        if (!config.hasPin()) {
            button(getString(R.string.main_set_pin), this::choosePin);
            return;
        }
        button(getString(R.string.main_extend, 15), () -> withPin(() -> config.addExtraMinutes(LocalDate.now(), 15)));
        button(getString(R.string.main_extend, 30), () -> withPin(() -> config.addExtraMinutes(LocalDate.now(), 30)));
        button(getString(R.string.main_change_limit), () -> withPin(this::chooseLimit));
        button(getString(config.followFamilyLink() ? R.string.main_follow_on : R.string.main_follow_off),
                () -> withPin(() -> config.setFollowFamilyLink(!config.followFamilyLink())));
        button(getString(R.string.main_choose_exempt), () -> withPin(this::chooseAllowed));
        button(getString(R.string.main_notifications), () -> withPin(this::showNotify));
        button(getString(R.string.main_change_pin), () -> withPin(this::choosePin));
        button(getString(R.string.main_unlock_settings), () -> withPin(() -> {
            config.unlockForParent();
            startActivity(new Intent(Settings.ACTION_SETTINGS));
        }));
    }

    private void showNotify() {
        Notifier n = new Notifier(this);
        EditText url = new EditText(this);
        url.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        url.setHint("https://hc-ping.com/…");
        url.setText(n.pingUrl());
        new AlertDialog.Builder(this).setTitle(getString(R.string.main_notifications))
                .setMessage(getString(R.string.notify_dialog, n.topic()))
                .setView(url)
                .setPositiveButton(getString(R.string.save_and_test), (d, w) -> {
                    if (!n.setPingUrl(url.getText().toString().trim())) { toast(getString(R.string.url_invalid)); return; }
                    n.send(Notifier.MID, getString(R.string.notify_test_title), getString(R.string.notify_test_body));
                    n.heartbeat(() -> { });
                    toast(getString(R.string.sent));
                })
                .setNegativeButton(getString(R.string.close), null).show();
    }

    private void choosePin() {
        askNumber(getString(R.string.pin_new), true, first -> {
            if (first.length() < 6) { toast(getString(R.string.pin_short)); return; }
            askNumber(getString(R.string.pin_again), true, second -> {
                if (!first.equals(second)) { toast(getString(R.string.pin_mismatch)); return; }
                config.setPin(first);
                toast(getString(R.string.pin_set));
            });
        });
    }

    private void withPin(Runnable action) {
        long wait = config.lockedOutMs();
        if (wait > 0) { toast(getString(R.string.pin_wait, wait / 60_000 + 1)); return; }
        askNumber(getString(R.string.pin_title), true, pin -> {
            if (config.checkPin(pin)) { action.run(); return; }
            toast(getString(R.string.pin_wrong));
            if (config.lockedOutMs() > 0) new Notifier(this).send(Notifier.MID,
                    getString(R.string.notify_pin_title), getString(R.string.notify_pin_body));
        });
    }

    /** 毎日まとめて、または曜日ごとに上限を決める。 */
    private void chooseLimit() {
        if (config.followFamilyLink()) {
            String title = getString(R.string.limit_follow_cap, config.followCapMinutes());
            askNumber(title.replaceAll("[:：].*", ""), false, v -> {
                try {
                    int m = Integer.parseInt(v);
                    if (m < 0 || m > 1440) throw new NumberFormatException();
                    config.setFollowCapMinutes(m);
                } catch (NumberFormatException e) {
                    toast(getString(R.string.limit_invalid));
                }
            });
            return;
        }
        Locale locale = getResources().getConfiguration().getLocales().get(0);
        DayOfWeek[] days = DayOfWeek.values();
        String[] items = new String[days.length + 1];
        items[0] = getString(R.string.limit_every_day, config.everyDayLimit());
        for (int i = 0; i < days.length; i++)
            items[i + 1] = getString(R.string.limit_day_item, days[i].getDisplayName(TextStyle.FULL, locale),
                    config.limitMinutes(days[i]));
        new AlertDialog.Builder(this).setTitle(getString(R.string.main_change_limit))
                .setItems(items, (d, which) -> askNumber(items[which].replaceAll("[:：].*", ""), false, v -> {
                    try {
                        int m = Integer.parseInt(v);
                        if (m < 0 || m > 1440) throw new NumberFormatException();
                        if (which == 0) config.setEveryDayLimit(m);
                        else config.setLimitMinutes(days[which - 1], m);
                    } catch (NumberFormatException e) {
                        toast(getString(R.string.limit_invalid));
                    }
                }))
                .setNegativeButton(getString(R.string.cancel), null).show();
    }

    private void chooseAllowed() {
        PackageManager pm = getPackageManager();
        Set<String> always = UsageMonitor.alwaysAllowed(this);
        TreeMap<String, String> apps = new TreeMap<>();
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo r : pm.queryIntentActivities(launcher, 0)) {
            String pkg = r.activityInfo.packageName;
            if (!always.contains(pkg)) apps.put(r.loadLabel(pm) + "\n" + pkg, pkg);
        }
        List<String> pkgs = new ArrayList<>(apps.values());
        Set<String> allowed = config.allowed();
        boolean[] checked = new boolean[pkgs.size()];
        for (int i = 0; i < checked.length; i++) checked[i] = allowed.contains(pkgs.get(i));
        new AlertDialog.Builder(this).setTitle(getString(R.string.exempt_title))
                .setMultiChoiceItems(apps.keySet().toArray(new String[0]), checked, (d, i, on) -> {
                    if (on) allowed.add(pkgs.get(i)); else allowed.remove(pkgs.get(i));
                })
                .setPositiveButton(getString(R.string.save), (d, w) -> { config.setAllowed(allowed); render(); })
                .setNegativeButton(getString(R.string.cancel), null).show();
    }

    private void askNumber(String title, boolean secret, Consumer<String> done) {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER
                | (secret ? InputType.TYPE_NUMBER_VARIATION_PASSWORD : 0));
        new AlertDialog.Builder(this).setTitle(title).setView(input)
                .setPositiveButton(android.R.string.ok, (d, w) -> { done.accept(input.getText().toString()); render(); })
                .setNegativeButton(getString(R.string.cancel), null).show();
    }

    private void text(String s, int sp) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setPadding(0, 8, 0, 16);
        root.addView(t);
    }

    private void button(String s, Runnable action) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setOnClickListener(v -> action.run());
        root.addView(b);
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
}
