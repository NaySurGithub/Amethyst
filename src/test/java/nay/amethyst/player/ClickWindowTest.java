package nay.amethyst.player;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClickWindowTest {
    private static final long MILLIS = 1_000_000L;
    private final ClickWindow window = new ClickWindow();
    private long tick;
    private long now;

    ClickWindowTest() {
        window.advance(tick, now, 24);
    }

    @Test
    void requiresThreeIndependentWindowsAndReportsOnce() {
        for (int i = 1; i < 60; i++) assertFalse(input(2, 0, 50).failed());
        ClickWindow.Result result = input(2, 0, 50);
        assertTrue(result.failed());
        assertTrue(result.detail().contains("action=attack"));
        assertFalse(input(2, 0, 50).failed());
    }

    @Test
    void neverCombinesAttacksAndUses() {
        for (int i = 0; i < 80; i++) assertFalse(input(1, 1, 50).failed());
        for (int i = 0; i < 59; i++) assertFalse(input(0, 2, 50).failed());
        assertTrue(input(0, 2, 50).detail().contains("action=use"));
    }

    @Test
    void groupedPacketsAndCatchUpDoNotLookLikeSustainedClicks() {
        for (int i = 0; i < 80; i++) {
            assertFalse(input(i % 20 == 5 ? 20 : 1, i % 4 == 0 ? 10 : 0, 50).failed());
        }
        for (int i = 0; i < 80; i++) {
            assertFalse(input(2, 2, i % 2 == 0 ? 99 : 1).failed());
        }
        for (int i = 0; i < 80; i++) assertFalse(input(2, 2, 25).failed());
    }

    @Test
    void slowerClockDeterminesRateAndLimitIsExclusive() {
        for (int i = 0; i < 80; i++) assertFalse(input(2, 0, 90).failed());
        for (int i = 0; i < 80; i++) assertFalse(input(i % 5 == 0 ? 2 : 1, 0, 48).failed());
    }

    @Test
    void gapsGraceAndOrdinaryWindowsBreakAStreak() {
        twoFastWindows();
        tick++;
        assertFalse(input(2, 0, 50).failed());
        twoFastWindows();
        assertFalse(input(2, 0, 250).failed());
        twoFastWindows();
        assertFalse(window.advance(++tick, now += 50 * MILLIS, 0).failed());
        assertFalse(input(2, 0, 50).failed());
        twoFastWindows();
        for (int i = 0; i < 20; i++) assertFalse(input(1, 0, 50).failed());
        twoFastWindows();
        window.reset();
        twoFastWindows();
    }

    private void twoFastWindows() {
        for (int i = 0; i < 40; i++) assertFalse(input(2, 0, 50).failed());
    }

    private ClickWindow.Result input(int attacks, int uses, long elapsedMillis) {
        for (int i = 0; i < attacks; i++) window.clickAttack();
        for (int i = 0; i < uses; i++) window.clickRight();
        now += elapsedMillis * MILLIS;
        return window.advance(++tick, now, 24);
    }
}
