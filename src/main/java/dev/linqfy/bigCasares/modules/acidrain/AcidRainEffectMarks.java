package dev.linqfy.bigCasares.modules.acidrain;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.ToIntFunction;

/**
 * Which potion effects of each player the acid put there. The game keeps no origin for an effect, so each one is marked
 * with its strength and the tick it ends, and the mark is dropped as soon as the game reports that something else gave
 * the player an effect of that type and strength that takes its place. A player can carry several of one type (a weaker, longer
 * one waits hidden under a stronger one), so what to keep is decided over all of them.
 *
 * @param <T> the effect type
 */
final class AcidRainEffectMarks<T> {
    /** An effect counts down once a tick, before or after this is asked. */
    static final int SLACK_TICKS = 2;

    private record Mark(int amplifier, long endsAt) { }

    private final Map<UUID, Map<T, Mark>> marks = new HashMap<>();

    void applied(UUID player, T type, int amplifier, int durationTicks, long now) {
        marks.computeIfAbsent(player, id -> new HashMap<>()).put(type, new Mark(amplifier, now + durationTicks));
    }

    /**
     * Something else gave the player this effect. As the game does, one of the acid's strength takes the acid's place only
     * if it ends later, whether the acid's is the visible one or waits hidden; a stronger or weaker one stacks with it.
     */
    void given(UUID player, T type, int amplifier, int durationTicks, long now) {
        Map<T, Mark> own = marks.get(player);
        Mark mark = own == null ? null : own.get(type);
        if (mark != null && mark.amplifier() == amplifier && (durationTicks < 0 || now + durationTicks > mark.endsAt())) {
            own.remove(type);
        }
    }

    /** The player lost every effect of this type. */
    void removed(UUID player, T type) {
        Map<T, Mark> own = marks.get(player);
        if (own != null) own.remove(type);
    }

    /** Whether an effect the player has now is the one the acid gave them. A negative duration never ends. */
    boolean ours(UUID player, T type, int amplifier, int durationTicks, long now) {
        Mark mark = marks.getOrDefault(player, Map.of()).get(type);
        return mark != null && durationTicks >= 0 && mark.amplifier() == amplifier
            && Math.abs(now + durationTicks - mark.endsAt()) <= SLACK_TICKS;
    }

    /** The effects of one type that are not the acid's, in the same order (the visible one first, then those under it). */
    <E> List<E> foreign(UUID player, T type, List<E> carried, ToIntFunction<E> amplifier, ToIntFunction<E> duration, long now) {
        List<E> kept = new ArrayList<>();
        for (E effect : carried) {
            if (!ours(player, type, amplifier.applyAsInt(effect), duration.applyAsInt(effect), now)) kept.add(effect);
        }
        return kept;
    }

    Set<T> types(UUID player) {
        return Set.copyOf(marks.getOrDefault(player, Map.of()).keySet());
    }

    void forget(UUID player) {
        marks.remove(player);
    }

    void clear() {
        marks.clear();
    }
}
