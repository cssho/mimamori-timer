package jp.local.timeguard;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class RemoteExtendTest {
    private static final String MON = "2026-12-21", TUE = "2026-12-22";

    @Test public void buttonBodyIsAccepted() {
        for (int m : RemoteExtend.MINUTES) assertEquals(m, RemoteExtend.parse(RemoteExtend.body(MON, m), MON));
    }

    @Test public void anotherDayIsIgnored() {
        assertEquals(0, RemoteExtend.parse(RemoteExtend.body(MON, 60), TUE));
    }

    @Test public void unknownMinutesAreIgnored() {
        assertEquals(0, RemoteExtend.parse("extend " + MON + " 600", MON));
        assertEquals(0, RemoteExtend.parse("extend " + MON + " -60", MON));
    }

    @Test public void otherTextIsIgnored() {
        assertEquals(0, RemoteExtend.parse(null, MON));
        assertEquals(0, RemoteExtend.parse("", MON));
        assertEquals(0, RemoteExtend.parse("extend " + MON + " 60 ", MON));
        assertEquals(0, RemoteExtend.parse("hello", MON));
    }
}
