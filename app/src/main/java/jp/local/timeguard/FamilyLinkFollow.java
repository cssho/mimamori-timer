package jp.local.timeguard;

/**
 * Family Linkの制限に追従する判定。端末の外の状態は持たず、渡された値だけで決める。
 * 制限を見た起動のうちに外れたら、延長や休息時間の終わりとみなして従う。
 * 再起動をはさんで外れていたら、再起動による回避とみなし、その日のうちは制限を続ける。
 * 電源を切る直前に外れた場合も、再起動による回避と同じに扱う。
 */
final class FamilyLinkFollow {
    enum Result { NONE, ACTIVE, HELD }
    static final long BEFORE_SHUTDOWN_MS = 2 * 60_000L;

    /** 最後に制限を見た日（空なら今日は見ていない）と、そのときの起動回数。 */
    String day;
    int boot;
    /** 起動中に制限が外れた日と時刻。 */
    String releasedDay;
    long releasedAt;

    FamilyLinkFollow(String day, int boot, String releasedDay, long releasedAt) {
        this.day = day;
        this.boot = boot;
        this.releasedDay = releasedDay;
        this.releasedAt = releasedAt;
    }

    FamilyLinkFollow(String day, int boot) { this(day, boot, "", 0); }

    Result update(boolean lockedNow, String today, int currentBoot, long now) {
        if (lockedNow) {
            day = today;
            boot = currentBoot;
            return Result.ACTIVE;
        }
        if (!today.equals(day)) return Result.NONE;
        if (currentBoot != boot) return Result.HELD;
        releasedDay = day;
        releasedAt = now;
        day = "";
        return Result.NONE;
    }

    /** 電源を切る直前に外れていたら、制限を見ていた状態に戻す。 */
    void onShutdown(String today, int currentBoot, long now) {
        if (day.isEmpty() && today.equals(releasedDay) && now - releasedAt < BEFORE_SHUTDOWN_MS) {
            day = today;
            boot = currentBoot;
        }
    }
}
