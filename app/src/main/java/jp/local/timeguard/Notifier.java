package jp.local.timeguard;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * 保護者への通知。送るのは出来事の種類、時刻、使用時間だけ。
 * 送れなかったものは端末に残し、次の機会に送り直す。
 */
final class Notifier {
    static final int HIGH = 5, MID = 3, LOW = 2;
    private static final String TAG = "TimeGuard";
    private static final String PING_PREFIX = "https://hc-ping.com/";
    private static final long REPEAT_MS = 30 * 60_000L;
    private static final int MAX_QUEUE = 50;
    private static final long POLL_MS = 30_000;
    private static final int MAX_REPLY = 64 * 1024;
    private static long lastPoll;
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private final Context context;
    private final SharedPreferences p;
    /** 初回ロック解除前でも読める領域。信号の送り先だけを写しておく。 */
    private final SharedPreferences early;

    Notifier(Context c) {
        context = c;
        p = c.getSharedPreferences("notify", Context.MODE_PRIVATE);
        early = earlyPrefs(c);
        if (!pingUrl().equals(early.getString("ping_url", "")))
            early.edit().putString("ping_url", pingUrl()).apply();
    }

    static SharedPreferences earlyPrefs(Context c) {
        return c.createDeviceProtectedStorageContext().getSharedPreferences("early", Context.MODE_PRIVATE);
    }

    /** 宛先名を知る人は通知を読めるため、推測できない名前にする。 */
    String topic() { return randomName("topic", "mimamori-", 18); }

    /** 延長の指示を受け取る宛先。通知のボタンに入れて保護者のスマホへ渡す。 */
    String commandTopic() { return randomName("cmd_topic", "mimamori-cmd-", 24); }

    private synchronized String randomName(String key, String prefix, int length) {
        String t = p.getString(key, null);
        if (t == null) {
            String abc = "abcdefghjkmnpqrstuvwxyz23456789";
            SecureRandom r = new SecureRandom();
            StringBuilder b = new StringBuilder(prefix);
            for (int i = 0; i < length; i++) b.append(abc.charAt(r.nextInt(abc.length())));
            t = b.toString();
            p.edit().putString(key, t).commit();
        }
        return t;
    }

    String pingUrl() { return p.getString("ping_url", ""); }

    boolean setPingUrl(String url) {
        if (!url.isEmpty() && !url.matches("https://hc-ping\\.com/[0-9a-fA-F-]{36}")) return false;
        p.edit().putString("ping_url", url).apply();
        early.edit().putString("ping_url", url).apply();
        return true;
    }

    /** 同じ key の通知は30分に1回まで。 */
    void sendThrottled(String key, int priority, String title, String body) {
        long now = System.currentTimeMillis(), last = p.getLong("last_" + key, 0);
        if (now >= last && now - last < REPEAT_MS) return;
        p.edit().putLong("last_" + key, now).apply();
        send(priority, title, body);
    }

    void send(int priority, String title, String body) { send(priority, title, body, null); }

    /**
     * 延長ボタン付きの通知。押すと保護者のスマホが延長の指示を送るので、子どもの端末に触らずに延ばせる。
     * 指示の宛先は通知とは別にして、押すたびに保護者へ通知が届かないようにする。
     */
    void sendWithExtend(int priority, String title, String body, LocalDate day) {
        JSONArray actions = new JSONArray();
        try {
            for (int m : RemoteExtend.MINUTES)
                actions.put(new JSONObject().put("action", "http")
                        .put("label", context.getString(R.string.notify_extend_button, m))
                        .put("url", "https://ntfy.sh/" + commandTopic())
                        .put("body", RemoteExtend.body(day.toString(), m)).put("clear", true));
        } catch (JSONException e) {
            Log.e(TAG, "actions failed", e);
        }
        send(priority, title, body, actions);
    }

    private void send(int priority, String title, String body, JSONArray actions) {
        String message = format(body);
        IO.execute(() -> {
            enqueue(priority, title, message, actions);
            drain();
        });
    }

    private String format(String body) {
        String at = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"));
        return context.getString(R.string.notify_format, body, at);
    }

    private void enqueue(int priority, String title, String message, JSONArray actions) {
        try {
            JSONArray q = queue();
            while (q.length() >= MAX_QUEUE) q.remove(0);
            JSONObject o = new JSONObject().put("topic", topic()).put("title", title)
                    .put("message", message).put("priority", priority);
            if (actions != null) o.put("actions", actions);
            q.put(o);
            save(q);
        } catch (JSONException e) {
            Log.e(TAG, "enqueue failed", e);
        }
    }

    /** 延長の指示が届いていないか確かめる。30秒に1回まで。 */
    void pollExtensions() {
        long now = SystemClock.elapsedRealtime();
        synchronized (Notifier.class) {
            if (lastPoll != 0 && now - lastPoll < POLL_MS) return;
            lastPoll = now;
        }
        IO.execute(() -> {
            applyExtensions();
            drain();
        });
    }

    /** 今日届いた指示のうち、まだ受け付けていないものを延長に足し、保護者に結果を知らせる。 */
    private void applyExtensions() {
        LocalDate today = LocalDate.now();
        Config config = new Config(context);
        long since = today.atStartOfDay(ZoneId.systemDefault()).toEpochSecond();
        int added = 0;
        try {
            String lines = get("https://ntfy.sh/" + commandTopic() + "/json?poll=1&since=" + since);
            for (String line : lines.split("\n")) {
                if (line.trim().isEmpty()) continue;
                JSONObject o = new JSONObject(line);
                if (!"message".equals(o.optString("event"))) continue;
                int minutes = RemoteExtend.parse(o.optString("message"), today.toString());
                if (minutes == 0 || !config.claimRemote(today, o.optString("id"))) continue;
                config.addExtraMinutes(today, minutes);
                added += minutes;
            }
        } catch (IOException e) {
            Log.w(TAG, "extend poll failed: " + e.getClass().getSimpleName());
        } catch (JSONException e) {
            Log.w(TAG, "extend poll unreadable");
        }
        if (added == 0) return;
        Log.i(TAG, "extended remotely: " + added);
        int limit = config.effectiveLimitMinutes(today) + config.extraMinutes(today);
        enqueue(MID, context.getString(R.string.notify_extended_title),
                format(context.getString(R.string.notify_extended_body, added, limit)), null);
    }

    /** 残っている通知を送り直す。 */
    void retry(Runnable done) {
        IO.execute(() -> {
            try {
                drain();
            } finally {
                done.run();
            }
        });
    }

    /** 正常に動いていることを知らせる。途絶えるとHealthchecks.io側が保護者に通知する。 */
    void heartbeat(Runnable done) {
        IO.execute(() -> {
            try {
                applyExtensions();
                drain();
                ping(pingUrl(), "heartbeat");
            } finally {
                done.run();
            }
        });
    }

    /** 初回ロック解除前の信号。通常の保存領域には触れない。 */
    static void lockedHeartbeat(Context c, Runnable done) {
        IO.execute(() -> {
            try {
                ping(earlyPrefs(c).getString("ping_url", ""), "locked heartbeat");
            } finally {
                done.run();
            }
        });
    }

    private static void ping(String url, String label) {
        if (!url.startsWith(PING_PREFIX)) return;
        try {
            Log.i(TAG, label + " " + post(url, ""));
        } catch (IOException e) {
            Log.w(TAG, label + " failed: " + e.getClass().getSimpleName());
        }
    }

    private void drain() {
        try {
            JSONArray q = queue();
            while (q.length() > 0) {
                int code = post("https://ntfy.sh/", q.getJSONObject(0).toString());
                if (code == 429 || code >= 500) return;
                Log.i(TAG, "notify " + code);
                q.remove(0);
                save(q);
            }
        } catch (IOException e) {
            Log.w(TAG, "notify postponed: " + e.getClass().getSimpleName());
        } catch (JSONException e) {
            Log.e(TAG, "queue broken", e);
            p.edit().remove("queue").commit();
        }
    }

    private JSONArray queue() throws JSONException { return new JSONArray(p.getString("queue", "[]")); }
    private void save(JSONArray q) { p.edit().putString("queue", q.toString()).commit(); }

    private static String get(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(8_000);
            c.setReadTimeout(8_000);
            if (c.getResponseCode() != 200) throw new IOException("status " + c.getResponseCode());
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = c.getInputStream()) {
                byte[] buf = new byte[4096];
                for (int n; out.size() < MAX_REPLY && (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            c.disconnect();
        }
    }

    private static int post(String url, String body) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(8_000);
            c.setReadTimeout(8_000);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            try (OutputStream o = c.getOutputStream()) { o.write(body.getBytes(StandardCharsets.UTF_8)); }
            return c.getResponseCode();
        } finally {
            c.disconnect();
        }
    }
}
