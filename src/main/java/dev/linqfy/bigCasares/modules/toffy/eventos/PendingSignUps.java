package dev.linqfy.bigCasares.modules.toffy.eventos;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Sign-ups of an arena event that have not entered its lobby yet, in the order they are admitted. They are kept apart
 * from the participants so that a sign-up withdrawn while the arena is still being built can never enter when the lobby
 * opens. Used from the main thread only.
 */
final class PendingSignUps {
    private final Set<UUID> queue = new LinkedHashSet<>();

    void addAll(Collection<UUID> playerIds) {
        queue.addAll(playerIds);
    }

    /** Takes a sign-up out of the queue. False when it was not waiting. */
    boolean remove(UUID playerId) {
        return queue.remove(playerId);
    }

    boolean contains(UUID playerId) {
        return queue.contains(playerId);
    }

    /** Whether any waiting sign-up passes the predicate. */
    boolean anyMatch(Predicate<UUID> predicate) {
        return queue.stream().anyMatch(predicate);
    }

    /**
     * The next sign-ups to admit: at most {@code limit} waiting ones that pass {@code admissible}, in queue order. The
     * others stay queued, so an offline sign-up waits for its turn instead of being dropped.
     */
    List<UUID> nextBatch(int limit, Predicate<UUID> admissible) {
        if (limit < 1) {
            throw new IllegalArgumentException("The batch needs at least one admission");
        }
        List<UUID> batch = new ArrayList<>(Math.min(limit, queue.size()));
        for (UUID playerId : queue) {
            if (batch.size() == limit) {
                break;
            }
            if (admissible.test(playerId)) {
                batch.add(playerId);
            }
        }
        return batch;
    }
}
