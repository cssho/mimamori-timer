package jp.local.timeguard;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;
import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.LocalTime;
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
    synchronized String topic() {
        String t = p.getString("topic", null);
        if (t == null) {
            String abc = "abcdefghjkmnpqrstuvwxyz23456789";
            SecureRandom r = new SecureRandom();
            StringBuilder b = new StringBuilder("mimamori-");
            for (int i = 0; i < 18; i++) b.append(abc.charAt(r.nextInt(abc.length())));
            t = b.toString();
            p.edit().putString("topic", t).commit();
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

    void send(int priority, String title, String body) {
        String at = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"));
        String message = context.getString(R.string.notify_format, body, at);
        IO.execute(() -> {
            try {
                JSONArray q = queue();
                while (q.length() >= MAX_QUEUE) q.remove(0);
                q.put(new JSONObject().put("topic", topic()).put("title", title)
                        .put("message", message).put("priority", priority));
                save(q);
            } catch (JSONException e) {
                Log.e(TAG, "enqueue failed", e);
            }
            drain();
        });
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
