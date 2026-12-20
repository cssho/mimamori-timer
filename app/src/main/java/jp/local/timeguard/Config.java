package jp.local.timeguard;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/** 設定の保存と保護者PINの照合。 */
final class Config {
    static final int DEFAULT_LIMIT_MIN = 120;
    private static final int MAX_FAILS = 5;
    private static final long LOCKOUT_MS = 5 * 60_000L;
    private final SharedPreferences p;

    Config(Context c) { p = c.getSharedPreferences("config", Context.MODE_PRIVATE); }

    int limitMinutes() { return p.getInt("limit", DEFAULT_LIMIT_MIN); }
    void setLimitMinutes(int m) { p.edit().putInt("limit", m).apply(); }

    int extraMinutes(LocalDate day) { return p.getInt("extra_" + day, 0); }
    void addExtraMinutes(LocalDate day, int m) {
        p.edit().putInt("extra_" + day, extraMinutes(day) + m).apply();
    }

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
