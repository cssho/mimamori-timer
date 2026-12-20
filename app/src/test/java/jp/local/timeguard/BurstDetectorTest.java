package jp.local.timeguard;

import static org.junit.Assert.*;
import org.junit.Test;

public class BurstDetectorTest {
    private final BurstDetector d = new BurstDetector(5, 60_000);

    @Test public void detectsRapidOpens() {
        for (int i = 0; i < 4; i++) assertFalse(d.onOpen(i * 2_000L));
        assertTrue(d.onOpen(8_000));
        assertFalse(d.onOpen(9_000));
    }

    @Test public void ignoresOccasionalOpens() {
        for (int i = 0; i < 20; i++) assertFalse(d.onOpen(i * 30_000L));
    }
}
