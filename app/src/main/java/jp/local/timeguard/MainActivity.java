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
import java.time.LocalDate;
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
        UsageMonitor monitor = new UsageMonitor(this, config);
        boolean access = monitor.hasAccess();
        String enabled = Settings.Secure.getString(getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        boolean running = enabled != null && enabled.contains(getPackageName() + "/");
        int limit = config.limitMinutes() + config.extraMinutes(LocalDate.now());
        if (access) {
            long used = monitor.refresh() / 60_000;
            text("今日の残り " + Math.max(0, limit - used) + "分", 28);
            text("使った時間 " + used + "分 ／ 上限 " + limit + "分", 16);
        }
        if (!access) text("⚠ 「使用状況へのアクセス」がオフです", 16);
        if (!running) text("⚠ ユーザー補助がオフのため、制限は動いていません", 16);
        if (!config.hasPin()) {
            button("保護者PINを設定する", this::choosePin);
            return;
        }
        button("今日だけ15分延長", () -> withPin(() -> config.addExtraMinutes(LocalDate.now(), 15)));
        button("今日だけ30分延長", () -> withPin(() -> config.addExtraMinutes(LocalDate.now(), 30)));
        button("1日の上限を変更", () -> withPin(() -> askNumber("1日の上限（分）", false, v -> {
            try {
                int m = Integer.parseInt(v);
                if (m < 0 || m > 1440) throw new NumberFormatException();
                config.setLimitMinutes(m);
            } catch (NumberFormatException e) {
                toast("0〜1440の数字を入力してください");
            }
        })));
        button("時間に含めないアプリを選ぶ", () -> withPin(this::chooseAllowed));
        button("保護者への通知", () -> withPin(this::showNotify));
        button("保護者PINを変更", () -> withPin(this::choosePin));
        button("端末の設定を5分間変更できるようにする", () -> withPin(() -> {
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
        new AlertDialog.Builder(this).setTitle("保護者への通知")
                .setMessage("ntfyの宛先名：\n" + n.topic() + "\n\nHealthchecks.ioのURL：")
                .setView(url)
                .setPositiveButton("保存して試す", (d, w) -> {
                    if (!n.setPingUrl(url.getText().toString().trim())) { toast("URLが正しくありません"); return; }
                    n.send(Notifier.MID, "テスト通知", "見守りタイマーからの通知は届いています");
                    n.heartbeat(() -> { });
                    toast("送信しました");
                })
                .setNegativeButton("閉じる", null).show();
    }

    private void choosePin() {
        askNumber("新しい保護者PIN（6桁以上）", true, first -> {
            if (first.length() < 6) { toast("6桁以上にしてください"); return; }
            askNumber("もう一度入力", true, second -> {
                if (!first.equals(second)) { toast("一致しません"); return; }
                config.setPin(first);
                toast("設定しました");
            });
        });
    }

    private void withPin(Runnable action) {
        long wait = config.lockedOutMs();
        if (wait > 0) { toast("あと" + (wait / 60_000 + 1) + "分待ってください"); return; }
        askNumber("保護者PIN", true, pin -> {
            if (config.checkPin(pin)) { action.run(); return; }
            toast("PINが違います");
            if (config.lockedOutMs() > 0) new Notifier(this).send(Notifier.MID,
                    "保護者PINを5回間違えました", "5分間入力できなくしました");
        });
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
        new AlertDialog.Builder(this).setTitle("上限後も使えるアプリ")
                .setMultiChoiceItems(apps.keySet().toArray(new String[0]), checked, (d, i, on) -> {
                    if (on) allowed.add(pkgs.get(i)); else allowed.remove(pkgs.get(i));
                })
                .setPositiveButton("保存", (d, w) -> { config.setAllowed(allowed); render(); })
                .setNegativeButton("キャンセル", null).show();
    }

    private void askNumber(String title, boolean secret, Consumer<String> done) {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER
                | (secret ? InputType.TYPE_NUMBER_VARIATION_PASSWORD : 0));
        new AlertDialog.Builder(this).setTitle(title).setView(input)
                .setPositiveButton("OK", (d, w) -> { done.accept(input.getText().toString()); render(); })
                .setNegativeButton("キャンセル", null).show();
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
