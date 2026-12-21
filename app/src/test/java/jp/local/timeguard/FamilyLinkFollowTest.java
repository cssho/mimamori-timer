package jp.local.timeguard;

import static jp.local.timeguard.FamilyLinkFollow.Result.ACTIVE;
import static jp.local.timeguard.FamilyLinkFollow.Result.HELD;
import static jp.local.timeguard.FamilyLinkFollow.Result.NONE;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class FamilyLinkFollowTest {
    private static final String MON = "2026-12-21", TUE = "2026-12-22";

    @Test public void nothingSeenMeansNoLimit() {
        assertEquals(NONE, new FamilyLinkFollow("", -1).update(false, MON, 5, 0));
    }

    @Test public void releaseWithoutRebootIsFollowed() {
        FamilyLinkFollow f = new FamilyLinkFollow("", -1);
        assertEquals(ACTIVE, f.update(true, MON, 5, 0));
        assertEquals(NONE, f.update(false, MON, 5, 0));
        assertEquals(NONE, f.update(false, MON, 6, 0));
    }

    @Test public void releaseAfterRebootIsHeldUntilMidnight() {
        FamilyLinkFollow f = new FamilyLinkFollow("", -1);
        assertEquals(ACTIVE, f.update(true, MON, 5, 0));
        assertEquals(HELD, f.update(false, MON, 6, 0));
        assertEquals(HELD, f.update(false, MON, 6, 0));
        assertEquals(NONE, f.update(false, TUE, 6, 0));
    }

    @Test public void reappliedLimitThenReleasedIsFollowed() {
        FamilyLinkFollow f = new FamilyLinkFollow(MON, 5);
        assertEquals(HELD, f.update(false, MON, 6, 0));
        assertEquals(ACTIVE, f.update(true, MON, 6, 0));
        assertEquals(NONE, f.update(false, MON, 6, 0));
    }

    @Test public void releaseRightBeforeShutdownIsHeld() {
        FamilyLinkFollow f = new FamilyLinkFollow("", -1);
        f.update(true, MON, 5, 0);
        assertEquals(NONE, f.update(false, MON, 5, 1_000));
        f.onShutdown(MON, 5, 60_000);
        assertEquals(HELD, f.update(false, MON, 6, 120_000));
    }

    @Test public void releaseLongBeforeShutdownIsFollowed() {
        FamilyLinkFollow f = new FamilyLinkFollow("", -1);
        f.update(true, MON, 5, 0);
        f.update(false, MON, 5, 1_000);
        f.onShutdown(MON, 5, 1_000 + FamilyLinkFollow.BEFORE_SHUTDOWN_MS);
        assertEquals(NONE, f.update(false, MON, 6, 9_000_000));
    }

    @Test public void limitSeenYesterdayDoesNotCarryOver() {
        assertEquals(NONE, new FamilyLinkFollow(MON, 5).update(false, TUE, 6, 0));
    }
}
