package jp.local.timeguard;

/**
 * 設定の画面を、先に覆ってから中身を確かめる判定。Android APIに依存しない。
 * 開いた後に読んで閉じるだけだと、閉じるまでの間に強制停止を押せてしまう。
 * 続けて同じ内容を読めて、このアプリの名前がなければ覆いを外す。
 */
final class SettingsShield {
    static final long MIN_COVER_MS = 700;
    /** 内容が変わり続ける画面でも設定を使えるよう、ここまで待って名前がなければ外す。 */
    static final long MAX_COVER_MS = 4_000;
    static final int SAME_READS = 2;

    /** 今、画面を覆うべきか。 */
    boolean covered;
    private long coveredAt;
    private String clean;
    private String candidate;
    private int same;

    /**
     * @param text 見えている設定画面の文字。設定画面がなければnull、まだ読めなければ空
     * @param mine このアプリの名前が出ている
     * @param fresh 新しい設定画面が開いた
     * @return 設定画面を閉じるべきならtrue
     */
    boolean update(String text, boolean mine, boolean fresh, long now) {
        if (text == null) {
            covered = false;
            clean = null;
            return false;
        }
        if (mine) {
            cover(now, false);
            clean = null;
            return true;
        }
        if (fresh && !text.equals(clean)) cover(now, true);
        if (!covered) return false;
        if (!text.isEmpty() && text.equals(candidate)) same++;
        else same = 0;
        candidate = text;
        long waited = now - coveredAt;
        if (!text.isEmpty() && (waited >= MAX_COVER_MS || (same >= SAME_READS && waited >= MIN_COVER_MS))) {
            covered = false;
            clean = text;
        }
        return false;
    }

    private void cover(long now, boolean restart) {
        if (!covered || restart) {
            coveredAt = now;
            candidate = null;
            same = 0;
        }
        covered = true;
        clean = null;
    }
}
