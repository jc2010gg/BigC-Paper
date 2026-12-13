package dev.linqfy.bigCasares.modules.toffy.eventos;

import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EventSnapshotStoreBatchTest {

    @TempDir
    Path temp;

    private static EventPlayerSnapshot snapshot(UUID playerId) {
        return new EventPlayerSnapshot(playerId, new ItemStack[41],
            new EventPlayerSnapshot.StoredLocation("world", 1.5, 64, 2.5, 0f, 0f),
            "SURVIVAL", 20.0, 20, 5f, 0, 0f, List.of());
    }

    @Test
    void aBatchIsStoredTogetherAndSurvivesAReload() throws Exception {
        Path file = temp.resolve("data/snapshots.yml");
        UUID ana = UUID.randomUUID();
        UUID ben = UUID.randomUUID();
        UUID carol = UUID.randomUUID();
        EventSnapshotStore store = new EventSnapshotStore(file, Logger.getAnonymousLogger());
        store.load();

        store.putAll(List.of(snapshot(ana), snapshot(ben), snapshot(carol)));

        EventSnapshotStore reloaded = new EventSnapshotStore(file, Logger.getAnonymousLogger());
        reloaded.load();
        assertTrue(reloaded.contains(ana));
        assertTrue(reloaded.contains(ben));
        assertTrue(reloaded.contains(carol));
        assertEquals("SURVIVAL", reloaded.find(ben).orElseThrow().gameMode());
    }

    @Test
    void anEmptyBatchChangesNothing() throws Exception {
        EventSnapshotStore store = new EventSnapshotStore(temp.resolve("snapshots.yml"), Logger.getAnonymousLogger());
        store.load();

        store.putAll(List.of());

        assertTrue(store.playerIds().isEmpty());
        assertFalse(Files.exists(temp.resolve("snapshots.yml")));
    }

    @Test
    void aFailedWriteLeavesNoneOfTheBatchRecorded() throws Exception {
        UUID ana = UUID.randomUUID();
        UUID ben = UUID.randomUUID();
        // The parent of the file is a regular file, so the write cannot succeed.
        Path blocker = temp.resolve("blocker");
        Files.writeString(blocker, "not a folder");
        EventSnapshotStore store = new EventSnapshotStore(blocker.resolve("snapshots.yml"), Logger.getAnonymousLogger());
        store.load();

        assertThrows(IOException.class, () -> store.putAll(List.of(snapshot(ana), snapshot(ben))));

        assertFalse(store.contains(ana));
        assertFalse(store.contains(ben));
    }

    @Test
    void theSamePlayerTwiceInOneBatchIsRefusedBeforeAnyChange() throws Exception {
        UUID ana = UUID.randomUUID();
        EventSnapshotStore store = new EventSnapshotStore(temp.resolve("snapshots.yml"), Logger.getAnonymousLogger());
        store.load();

        assertThrows(IllegalArgumentException.class, () -> store.putAll(List.of(snapshot(ana), snapshot(ana))));
        assertFalse(store.contains(ana));
    }
}
