package dev.linqfy.bigCasares.modules.toffy.eventos;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PendingSignUpsTest {
    private static final UUID ANA = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID BEN = UUID.fromString("00000000-0000-0000-0000-00000000000b");
    private static final UUID CAROL = UUID.fromString("00000000-0000-0000-0000-00000000000c");
    private static final UUID DAN = UUID.fromString("00000000-0000-0000-0000-00000000000d");

    @Test
    void withdrawnSignUpNeverReachesTheLobbyBatch() {
        // Withdrawn while the arena is still being built: the lobby must not take him in when it opens.
        PendingSignUps pending = new PendingSignUps();
        pending.addAll(List.of(ANA, BEN, CAROL));

        assertTrue(pending.remove(BEN));
        assertFalse(pending.contains(BEN));
        assertEquals(List.of(ANA, CAROL), pending.nextBatch(10, id -> true));
        assertFalse(pending.remove(BEN));
    }

    @Test
    void batchesAreBoundedAndKeepTheQueueOrder() {
        PendingSignUps pending = new PendingSignUps();
        pending.addAll(List.of(ANA, BEN, CAROL, DAN));

        List<UUID> first = pending.nextBatch(2, id -> true);
        assertEquals(List.of(ANA, BEN), first);
        first.forEach(pending::remove);
        assertEquals(List.of(CAROL, DAN), pending.nextBatch(2, id -> true));
    }

    @Test
    void anOfflineSignUpStaysQueuedForItsTurn() {
        PendingSignUps pending = new PendingSignUps();
        pending.addAll(List.of(ANA, BEN, CAROL));

        // Ana is offline: she is skipped now, not dropped, and the batch takes the next online ones.
        assertEquals(List.of(BEN, CAROL), pending.nextBatch(2, id -> !id.equals(ANA)));
        assertTrue(pending.contains(ANA));
    }

    @Test
    void anOnlineSignUpWaitingIsReportedUntilItIsTaken() {
        PendingSignUps pending = new PendingSignUps();
        pending.addAll(List.of(ANA));

        assertTrue(pending.anyMatch(id -> id.equals(ANA)));
        pending.remove(ANA);
        assertFalse(pending.anyMatch(id -> true));
    }

    @Test
    void aBatchAlwaysAdmitsAtLeastOneOrIsRefused() {
        PendingSignUps pending = new PendingSignUps();
        pending.addAll(List.of(ANA));

        assertThrows(IllegalArgumentException.class, () -> pending.nextBatch(0, id -> true));
    }
}
