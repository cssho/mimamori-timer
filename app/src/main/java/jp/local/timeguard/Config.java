package jp.local.timeguard;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/** 設定の保存と保護者PINの照合。 */
final class Config {
    static final int DEFAULT_LIMIT_MIN = 120;
    static final int DEFAULT_FOLLOW_CAP_MIN = 180;
    private static final int MAX_FAILS = 5;
    private static final long LOCKOUT_MS = 5 * 60_000L;
    private final SharedPreferences p;

    Config(Context c) { p = c.getSharedPreferences("config", Context.MODE_PRIVATE); }

    /** 曜日ごとの上限。曜日の設定がなければ毎日の値を使う。 */
    int limitMinutes(DayOfWeek d) { return p.getInt("limit_" + d, everyDayLimit()); }
    int limitMinutes(LocalDate day) { return limitMinutes(day.getDayOfWeek()); }
    int everyDayLimit() { return p.getInt("limit", DEFAULT_LIMIT_MIN); }
    void setLimitMinutes(DayOfWeek d, int m) { p.edit().putInt("limit_" + d, m).apply(); }
    void setEveryDayLimit(int m) {
        SharedPreferences.Editor e = p.edit().putInt("limit", m);
        for (DayOfWeek d : DayOfWeek.values()) e.remove("limit_" + d);
        e.apply();
    }

    /** Family Linkに追従するか。追従中は曜日の上限の代わりに、長めの安全上限だけが効く。 */
    boolean followFamilyLink() { return p.getBoolean("follow_fl", false); }
    void setFollowFamilyLink(boolean on) { p.edit().putBoolean("follow_fl", on).apply(); }
    int followCapMinutes() { return p.getInt("follow_cap", DEFAULT_FOLLOW_CAP_MIN); }
    void setFollowCapMinutes(int m) { p.edit().putInt("follow_cap", m).apply(); }
    /** 今日効いている見守りタイマー自身の上限（延長分を除く）。 */
    int effectiveLimitMinutes(LocalDate day) {
        return followFamilyLink() ? followCapMinutes() : limitMinutes(day);
    }
    FamilyLinkFollow familyLinkState() {
        return new FamilyLinkFollow(p.getString("fl_day", ""), p.getInt("fl_boot", -1),
                p.getString("fl_rel_day", ""), p.getLong("fl_rel_at", 0));
    }
    /** 電源を切る直前にも呼ぶので、すぐに書き込む。 */
    void saveFamilyLinkState(FamilyLinkFollow f) {
        if (f.day.equals(p.getString("fl_day", "")) && f.boot == p.getInt("fl_boot", -1)
                && f.releasedAt == p.getLong("fl_rel_at", 0)) return;
        p.edit().putString("fl_day", f.day).putInt("fl_boot", f.boot)
                .putString("fl_rel_day", f.releasedDay).putLong("fl_rel_at", f.releasedAt).commit();
    }
    /** 最後にFamily Linkが止めていたアプリ。回避された後は、これだけを止める。 */
    Set<String> familyLinkBlocked() { return new HashSet<>(p.getStringSet("fl_blocked", Collections.emptySet())); }
    void setFamilyLinkBlocked(Set<String> pkgs) {
        if (!pkgs.equals(familyLinkBlocked())) p.edit().putStringSet("fl_blocked", new HashSet<>(pkgs)).apply();
    }
    String familyLinkHeldDay() { return p.getString("fl_held", ""); }
    void setFamilyLinkHeldDay(String day) { p.edit().putString("fl_held", day).apply(); }

    int extraMinutes(LocalDate day) { return p.getInt("extra_" + day, 0); }
    /** 保護者の延長は、Family Linkの代わりに続けている制限も解除する。 */
    void addExtraMinutes(LocalDate day, int m) {
        synchronized (Config.class) {
            p.edit().putInt("extra_" + day, extraMinutes(day) + m).putString("fl_day", "").putString("fl_held", "").apply();
        }
    }

    /** 遠隔の延長を二重に数えないよう、今日受け付けた指示を覚えておく。初めての指示ならtrue。 */
    boolean claimRemote(LocalDate day, String id) {
        synchronized (Config.class) {
            Set<String> ids = day.toString().equals(p.getString("remote_day", ""))
                    ? new HashSet<>(p.getStringSet("remote_ids", Collections.emptySet())) : new HashSet<>();
            if (id.isEmpty() || !ids.add(id)) return false;
            p.edit().putString("remote_day", day.toString()).putStringSet("remote_ids", ids).commit();
            return true;
        }
    }

    /** 上限の通知を最後に送ったときの日付と上限。同じ上限で繰り返し送らないために使う。 */
    String limitNotice() { return p.getString("limit_notice", ""); }
    void setLimitNotice(String key) { p.edit().putString("limit_notice", key).apply(); }

    /** 記録が失われても減らないよう、その日の最大値を残す。 */
    long savedUsedMs(LocalDate day) {
        return day.toString().equals(p.getString("used_day", "")) ? p.getLong("used_ms", 0) : 0;
    }
    void saveUsedMs(LocalDate day, long ms) {
        p.edit().putString("used_day", day.toString()).putLong("used_ms", ms).apply();
    }

    int bootCount() { return p.getInt("boot_count", -1); }
    void setBootCount(int n) { p.edit().putInt("boot_count", n).apply(); }

    /** 1日のまとめ用の記録。 */
    String logDay() { return p.getString("log_day", ""); }
    int logUsedMinutes() { return p.getInt("log_used", 0); }
    int logReboots() { return p.getInt("log_reboots", 0); }
    void startLog(LocalDate day) {
        p.edit().putString("log_day", day.toString()).putInt("log_used", 0).putInt("log_reboots", 0).apply();
    }
    void setLogUsedMinutes(int m) { p.edit().putInt("log_used", m).apply(); }
    void addLogReboot() { p.edit().putInt("log_reboots", logReboots() + 1).apply(); }

    Set<String> allowed() { return new HashSet<>(p.getStringSet("allowed", Collections.emptySet())); }
    void setAllowed(Set<String> pkgs) {
        p.edit().putStringSet("allowed", new HashSet<>(pkgs)).remove("used_day").apply();
    }

    /** 保護者が認証した後、設定画面の保護を一時的に外す期限。 */
    boolean parentUnlocked() { return System.currentTimeMillis() < p.getLong("unlocked_until", 0); }
    void unlockForParent() {
        p.edit().putLong("unlocked_until", System.currentTimeMillis() + 5 * 60_000L).apply();
    }

    boolean hasPin() { return p.contains("pin"); }

    void setPin(String pin) {
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        p.edit().putString("salt", b64(salt)).putString("pin", b64(hash(pin, salt)))
                .putInt("fails", 0).apply();
    }

    long lockedOutMs() { return Math.max(0, p.getLong("lockout", 0) - System.currentTimeMillis()); }

    boolean checkPin(String pin) {
        if (!hasPin() || lockedOutMs() > 0) return false;
        byte[] salt = Base64.decode(p.getString("salt", ""), Base64.NO_WRAP);
        byte[] want = Base64.decode(p.getString("pin", ""), Base64.NO_WRAP);
        if (MessageDigest.isEqual(want, hash(pin, salt))) {
            p.edit().putInt("fails", 0).apply();
            return true;
        }
        int fails = p.getInt("fails", 0) + 1;
        SharedPreferences.Editor e = p.edit().putInt("fails", fails % MAX_FAILS);
        if (fails >= MAX_FAILS) e.putLong("lockout", System.currentTimeMillis() + LOCKOUT_MS);
        e.commit();
        return false;
    }

    private static String b64(byte[] b) { return Base64.encodeToString(b, Base64.NO_WRAP); }

    private static byte[] hash(String pin, byte[] salt) {
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(new PBEKeySpec(pin.toCharArray(), salt, 60_000, 256)).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
