package jp.local.timeguard;

import java.util.ArrayDeque;

/** 短時間に同じ画面が何度も開かれたことを検出する。Android APIに依存しない。 */
final class BurstDetector {
    private final int count;
    private final long windowMs;
    private final ArrayDeque<Long> times = new ArrayDeque<>();

    BurstDetector(int count, long windowMs) {
        this.count = count;
        this.windowMs = windowMs;
    }

    /** 規定回数に達したら true を返し、数え直す。 */
    boolean onOpen(long timeMs) {
        times.addLast(timeMs);
        while (timeMs - times.peekFirst() > windowMs) times.removeFirst();
        if (times.size() < count) return false;
        times.clear();
        return true;
    }
}
