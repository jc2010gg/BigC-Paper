package dev.linqfy.bigCasares.modules.toffy;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.DoubleSupplier;

/**
 * Follows the gear level that a boss fight has to face: each player who takes part is measured again at most once per
 * {@link #RECHECK_TICKS}, and the fight keeps the highest share reached (taking gear off never makes it easier).
 * One instance per fight, main thread only; it holds one entry per player that hit the boss.
 */
public final class ToffyGearTracker {

    /** How often the same player's equipment is read again: every 10 seconds at most. */
    public static final long RECHECK_TICKS = 200L;

    private final Map<UUID, Long> lastRead = new HashMap<>();
    private double max;

    public ToffyGearTracker(double initial) {
        this.max = ToffyBossGear.clamp(initial);
    }

    public double max() {
        return max;
    }

    /**
     * Reads {@code player}'s gear share if their window has passed. Returns {@code true} when it raised the maximum,
     * so the caller can store the new value.
     */
    public boolean observe(UUID player, long tick, DoubleSupplier measure) {
        Long last = lastRead.get(player);
        if (last != null && tick - last < RECHECK_TICKS) {
            return false;
        }
        lastRead.put(player, tick);
        double gear = ToffyBossGear.clamp(measure.getAsDouble());
        if (gear > max) {
            max = gear;
            return true;
        }
        return false;
    }
}
