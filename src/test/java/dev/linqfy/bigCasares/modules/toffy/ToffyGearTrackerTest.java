package dev.linqfy.bigCasares.modules.toffy;

import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ToffyGearTrackerTest {

    private final UUID player = UUID.randomUUID();

    @Test
    void aPlayerIsMeasuredAtMostOncePerWindow() {
        ToffyGearTracker tracker = new ToffyGearTracker(0.0);
        AtomicInteger reads = new AtomicInteger();

        tracker.observe(player, 100, () -> { reads.incrementAndGet(); return 0.2; });
        tracker.observe(player, 100 + ToffyGearTracker.RECHECK_TICKS - 1, () -> { reads.incrementAndGet(); return 0.9; });
        assertEquals(1, reads.get(), "inside the window the inventory is not read again");
        assertEquals(0.2, tracker.max(), 1e-9);

        assertTrue(tracker.observe(player, 100 + ToffyGearTracker.RECHECK_TICKS, () -> 0.9));
        assertEquals(0.9, tracker.max(), 1e-9, "better gear put on during the fight counts");
    }

    @Test
    void theHighestLevelReachedIsKept() {
        ToffyGearTracker tracker = new ToffyGearTracker(0.5);

        assertFalse(tracker.observe(player, 0, () -> 0.1), "taking gear off does not make the boss easier");
        assertEquals(0.5, tracker.max(), 1e-9);
        assertTrue(tracker.observe(UUID.randomUUID(), 0, () -> 0.8), "each player has their own window");
        assertEquals(0.8, tracker.max(), 1e-9);
    }

    @Test
    void readingsStayBetweenZeroAndOne() {
        ToffyGearTracker tracker = new ToffyGearTracker(-3);
        assertEquals(0.0, tracker.max());
        tracker.observe(player, 0, () -> 7.0);
        assertEquals(1.0, tracker.max());
    }
}
