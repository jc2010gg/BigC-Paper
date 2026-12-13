package dev.linqfy.bigCasares.modules.caichet;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Cada victoria contra el ojo es un par de pantalones: se entregan todos, de a uno, sin perder ni duplicar. */
class EyePantsAwardsTest {

    private static final class Memory implements EyePantsAwards.Ledger {
        Set<UUID> pending = new LinkedHashSet<>();
        Set<UUID> receipts = new LinkedHashSet<>();

        @Override
        public Set<UUID> pending() {
            return new LinkedHashSet<>(pending);
        }

        @Override
        public void setPending(Set<UUID> value) {
            pending = new LinkedHashSet<>(value);
        }

        @Override
        public Set<UUID> receipts() {
            return new LinkedHashSet<>(receipts);
        }

        @Override
        public void setReceipts(Set<UUID> value) {
            receipts = new LinkedHashSet<>(value);
        }
    }

    private static final class Inventory implements EyePantsAwards.Target {
        int free;
        int pants;
        int saved;
        boolean failSave;
        private int pantsBefore;
        private int freeBefore;

        Inventory(int free) {
            this.free = free;
        }

        @Override
        public boolean hasRoom() {
            return free > 0;
        }

        @Override
        public void begin() {
            pantsBefore = pants;
            freeBefore = free;
        }

        @Override
        public void give() {
            pants++;
            free--;
        }

        @Override
        public void persist() {
            if (failSave) {
                throw new IllegalStateException("disco");
            }
            saved++;
        }

        @Override
        public void rollback() {
            pants = pantsBefore;
            free = freeBefore;
        }
    }

    private static List<UUID> wins(int count) {
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            ids.add(UUID.randomUUID());
        }
        return ids;
    }

    @Test
    void everyWinIsItsOwnPairAndAllAreDelivered() {
        Memory ledger = new Memory();
        wins(3).forEach(id -> EyePantsAwards.add(ledger, id));
        Inventory inventory = new Inventory(10);

        assertEquals(3, EyePantsAwards.claimAll(ledger, inventory));
        assertEquals(3, inventory.pants);
        assertTrue(ledger.pending.isEmpty());
        assertEquals(3, ledger.receipts.size());
    }

    @Test
    void whatDoesNotFitStaysPendingAndNothingIsDropped() {
        Memory ledger = new Memory();
        wins(3).forEach(id -> EyePantsAwards.add(ledger, id));
        Inventory inventory = new Inventory(1);

        assertEquals(1, EyePantsAwards.claimAll(ledger, inventory));
        assertEquals(1, inventory.pants);
        assertEquals(2, ledger.pending.size());

        inventory.free = 5;
        assertEquals(2, EyePantsAwards.claimAll(ledger, inventory));
        assertEquals(3, inventory.pants);
        assertTrue(ledger.pending.isEmpty());
    }

    @Test
    void aReceiptMeansItWasAlreadyDelivered() {
        Memory ledger = new Memory();
        UUID win = UUID.randomUUID();
        ledger.pending.add(win);
        ledger.receipts.add(win); // se corto despues de guardar, antes de limpiar la lista

        assertEquals(EyePantsAwards.Result.ALREADY_DELIVERED, EyePantsAwards.claim(ledger, win, new Inventory(5)));
        assertTrue(ledger.pending.isEmpty());

        EyePantsAwards.add(ledger, win);
        assertTrue(ledger.pending.isEmpty(), "una victoria ya entregada no se vuelve a anotar");
    }

    @Test
    void aFailureUndoesEverythingAndKeepsItPending() {
        Memory ledger = new Memory();
        UUID win = UUID.randomUUID();
        EyePantsAwards.add(ledger, win);
        Inventory inventory = new Inventory(5);
        inventory.failSave = true;

        assertThrows(IllegalStateException.class, () -> EyePantsAwards.claim(ledger, win, inventory));
        assertEquals(0, inventory.pants);
        assertEquals(Set.of(win), ledger.pending);
        assertTrue(ledger.receipts.isEmpty());
    }

    @Test
    void theSameFightGivesTheSameAwardOnlyOnce() {
        UUID fight = UUID.randomUUID();
        UUID player = UUID.randomUUID();
        assertEquals(EyePants.awardId(fight, player), EyePants.awardId(fight, player));
        assertNotEquals(EyePants.awardId(fight, player), EyePants.awardId(UUID.randomUUID(), player));

        Memory ledger = new Memory();
        EyePantsAwards.add(ledger, EyePants.awardId(fight, player));
        EyePantsAwards.add(ledger, EyePants.awardId(fight, player));
        assertEquals(1, ledger.pending.size());
    }

    @Test
    void receiptsKeepTheNewestAndTheTextSurvivesBrokenIds() {
        List<UUID> ids = wins(40);
        Set<UUID> kept = EyePantsAwards.trim(ids, EyePantsAwards.MAX_RECEIPTS);
        assertEquals(EyePantsAwards.MAX_RECEIPTS, kept.size());
        assertTrue(kept.contains(ids.getLast()));
        assertFalse(kept.contains(ids.getFirst()));

        Set<UUID> two = new LinkedHashSet<>(ids.subList(0, 2));
        assertEquals(two, EyePantsAwards.parse(EyePantsAwards.format(two) + ",roto"));
        assertTrue(EyePantsAwards.parse(null).isEmpty());
    }

    @Test
    void onlyOurOwnNightVisionIsRemoved() {
        int elapsed = 40;
        int remaining = EyePants.NIGHT_VISION_TICKS - elapsed;
        assertTrue(EyePants.isOurs(0, true, false, remaining, elapsed));
        // otra ambiental de otro modulo, con otra duracion o nivel, no es la nuestra
        assertFalse(EyePants.isOurs(0, true, false, remaining - 100, elapsed));
        assertFalse(EyePants.isOurs(1, true, false, remaining, elapsed));
        assertFalse(EyePants.isOurs(0, false, true, remaining, elapsed));
        assertFalse(EyePants.isOurs(0, true, false, 200, EyePants.NIGHT_VISION_TICKS + 5));
    }

    @Test
    void marksExpireEvenIfThePlayerIsGone() {
        assertFalse(EyePants.expired(1000, 999));
        assertTrue(EyePants.expired(1000, 1000));
    }
}
