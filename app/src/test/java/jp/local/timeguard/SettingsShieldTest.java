package jp.local.timeguard;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class SettingsShieldTest {
    private final SettingsShield s = new SettingsShield();

    @Test public void noSettingsScreenIsNotCovered() {
        assertFalse(s.update(null, false, false, 0));
        assertFalse(s.covered);
    }

    @Test public void newScreenIsCoveredUntilItReadsTheSameTwice() {
        assertFalse(s.update("", false, true, 0));
        assertTrue(s.covered);
        s.update("Wi-Fi", false, false, 150);
        s.update("Wi-Fi", false, false, 300);
        assertTrue(s.covered);
        s.update("Wi-Fi", false, false, 450);
        assertTrue("too early", s.covered);
        s.update("Wi-Fi", false, false, 750);
        assertFalse(s.covered);
    }

    @Test public void screenThatIsStillLoadingStaysCovered() {
        s.update("", false, true, 0);
        for (long t = 150; t <= 10_000; t += 150) s.update("", false, false, t);
        assertTrue(s.covered);
    }

    @Test public void ownScreenIsClosedAndStaysCoveredUntilItIsGone() {
        s.update("", false, true, 0);
        assertTrue(s.update("Mimamori Timer", true, false, 150));
        assertTrue(s.update("Mimamori Timer", true, false, 5_000));
        assertTrue(s.covered);
        assertFalse(s.update(null, false, false, 5_150));
        assertFalse(s.covered);
    }

    @Test public void nameThatAppearsLaterClosesTheScreen() {
        s.update("Apps", false, true, 0);
        for (long t = 150; t <= 900; t += 150) s.update("Apps", false, false, t);
        assertFalse(s.covered);
        assertTrue(s.update("Apps\nMimamori Timer", true, false, 1_000));
        assertTrue(s.covered);
    }

    @Test public void checkedScreenIsNotCoveredAgain() {
        s.update("Wi-Fi", false, true, 0);
        for (long t = 150; t <= 900; t += 150) s.update("Wi-Fi", false, false, t);
        assertFalse(s.covered);
        s.update("Wi-Fi", false, true, 2_000);
        assertFalse(s.covered);
        s.update("Bluetooth", false, true, 3_000);
        assertTrue(s.covered);
    }

    @Test public void screenThatKeepsChangingIsReleasedAfterTheLongWait() {
        s.update("0", false, true, 0);
        for (long t = 150; t < SettingsShield.MAX_COVER_MS; t += 150) {
            s.update(String.valueOf(t), false, false, t);
            assertTrue(s.covered);
        }
        s.update("x", false, false, SettingsShield.MAX_COVER_MS);
        assertFalse(s.covered);
    }
}
