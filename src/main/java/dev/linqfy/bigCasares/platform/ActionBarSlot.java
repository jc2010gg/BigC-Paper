package dev.linqfy.bigCasares.platform;

import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;

import java.util.UUID;

/**
 * Each player has one action bar, and a new line replaces it whoever sent it. As {@link TitleSlot} does for titles, every
 * line BigCasares shows goes through here: a module's notice (a boss, a duel, the casino, a mission) holds the bar while
 * the game shows it, and a line that is only there for reference and repeats every second (the weather) waits for it.
 * Lines from other plugins cannot be seen and are not coordinated.
 */
public final class ActionBarSlot {
    /** The game shows an action bar for 60 ticks. */
    static final long SHOWN_MILLIS = 3_000L;
    private static final TitleLedger LEDGER = new TitleLedger(System::currentTimeMillis);

    private ActionBarSlot() {
    }

    /** Shows a module's line and holds the bar while it can be read. An empty line gives the bar back at once. */
    public static void show(Player player, Component message) {
        player.sendActionBar(message);
        held(player, message.equals(Component.empty()));
    }

    /** {@link #show(Player, Component)} for a line with legacy colour codes. */
    @SuppressWarnings("deprecation")
    public static void show(Player player, String message) {
        player.sendActionBar(message);
        held(player, message == null || message.isEmpty());
    }

    private static void held(Player player, boolean cleared) {
        if (cleared) LEDGER.cleared(player.getUniqueId());
        else LEDGER.hold(player.getUniqueId(), SHOWN_MILLIS);
    }

    /**
     * Shows a reference line unless a module's notice is on the bar. Returns the token to take it away with
     * {@link #clearPassive}, or {@code -1} when nothing was shown.
     */
    public static long showPassive(Player player, Component message) {
        long token = LEDGER.showPassive(player.getUniqueId());
        if (token >= 0) player.sendActionBar(message);
        return token;
    }

    /** Takes a reference line away, unless something else has been shown since. */
    public static void clearPassive(Player player, long token) {
        if (LEDGER.releasePassive(player.getUniqueId(), token) && player.isOnline()) player.sendActionBar(Component.empty());
    }

    /** The player left. */
    public static void forget(UUID playerId) {
        LEDGER.cleared(playerId);
    }
}
