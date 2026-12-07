package dev.linqfy.bigCasares.modules.toffy.eventos;

import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

class EventSnapshotStoreTest {

    @TempDir
    Path temp;

    @Test
    void snapshotsSurviveARestartUntilRemoved() throws Exception {
        Path file = temp.resolve("data/toffy-complementaries/eventos/snapshots.yml");
        UUID playerId = UUID.randomUUID();
        EventSnapshotStore store = new EventSnapshotStore(file, Logger.getAnonymousLogger());
        store.load();
        store.put(new EventPlayerSnapshot(playerId, new ItemStack[41],
            new EventPlayerSnapshot.StoredLocation("world", 10.5, 64, -3.5, 90f, 10f),
            "SURVIVAL", 14.0, 17, 2.5f, 30, 0.25f, List.of()));
        assertTrue(Files.exists(file));

        EventSnapshotStore reloaded = new EventSnapshotStore(file, Logger.getAnonymousLogger());
        reloaded.load();
        EventPlayerSnapshot snapshot = reloaded.find(playerId).orElseThrow();
        assertEquals(41, snapshot.contents().length);
        assertEquals(new EventPlayerSnapshot.StoredLocation("world", 10.5, 64, -3.5, 90f, 10f), snapshot.location());
        assertEquals("SURVIVAL", snapshot.gameMode());
        assertEquals(14.0, snapshot.health());
        assertEquals(17, snapshot.foodLevel());
        assertEquals(30, snapshot.level());
        assertEquals(0.25f, snapshot.exp());

        reloaded.remove(playerId);
        EventSnapshotStore empty = new EventSnapshotStore(file, Logger.getAnonymousLogger());
        empty.load();
        assertFalse(empty.contains(playerId));
    }

    @Test
    void anUnsuccessfulRetirementKeepsTheSnapshotAvailable() throws Exception {
        Path file = temp.resolve("snapshots.yml");
        UUID playerId = UUID.randomUUID();
        EventSnapshotStore store = new EventSnapshotStore(file, Logger.getAnonymousLogger());
        store.put(new EventPlayerSnapshot(playerId, new ItemStack[41],
            new EventPlayerSnapshot.StoredLocation("world", 0, 64, 0, 0, 0),
            "SURVIVAL", 20, 20, 5, 0, 0, List.of()));
        Files.createDirectory(temp.resolve("snapshots.yml.tmp"));

        assertThrows(IOException.class, () -> store.remove(playerId));
        assertTrue(store.contains(playerId));
    }

    @Test
    void anUnreadableEntryIsLoggedAndTheFileIsKeptAsideBeforeTheNextSave() throws Exception {
        Path file = temp.resolve("snapshots.yml");
        UUID valid = UUID.randomUUID();
        UUID scalar = UUID.randomUUID();
        Files.writeString(file, "players:\n"
            + "  not-a-uuid:\n    size: 41\n"
            + "  " + scalar + ": broken\n"
            + "  " + valid + ":\n    size: 41\n");
        RecordingHandler records = new RecordingHandler();
        EventSnapshotStore store = new EventSnapshotStore(file, logger(records));

        store.load();

        assertTrue(store.contains(valid));
        assertEquals(1, store.playerIds().size());
        String severe = String.join("\n", records.messages(Level.SEVERE));
        assertTrue(severe.contains("not-a-uuid"), severe);
        assertTrue(severe.contains(scalar.toString()), severe);
        Path copy = brokenCopy();
        assertTrue(Files.readString(copy).contains("not-a-uuid"));

        store.put(new EventPlayerSnapshot(UUID.randomUUID(), new ItemStack[41],
            new EventPlayerSnapshot.StoredLocation("world", 0, 64, 0, 0, 0),
            "SURVIVAL", 20, 20, 5, 0, 0, List.of()));
        assertFalse(Files.readString(file).contains("not-a-uuid"));
        assertTrue(Files.readString(copy).contains("not-a-uuid"));
    }

    @Test
    void anInvalidRevisionIsTreatedAsMissingAndWarned() throws Exception {
        Path file = temp.resolve("snapshots.yml");
        UUID playerId = UUID.randomUUID();
        Files.writeString(file, "players:\n  " + playerId + ":\n    size: 41\n    revision: not-a-uuid\n");
        RecordingHandler records = new RecordingHandler();
        EventSnapshotStore store = new EventSnapshotStore(file, logger(records));

        store.load();

        assertTrue(store.contains(playerId));
        assertEquals(UUID.nameUUIDFromBytes(("staff-events:" + playerId).getBytes(StandardCharsets.UTF_8)),
            store.find(playerId).orElseThrow().revision());
        assertEquals(List.of(), records.messages(Level.SEVERE));
        assertTrue(records.messages(Level.WARNING).stream().anyMatch(message -> message.contains("not-a-uuid")));
        try (Stream<Path> files = Files.list(temp)) {
            assertTrue(files.noneMatch(path -> path.getFileName().toString().contains(".broken-")));
        }
    }

    private Path brokenCopy() throws IOException {
        try (Stream<Path> files = Files.list(temp)) {
            return files.filter(path -> path.getFileName().toString().startsWith("snapshots.yml.broken-"))
                .findFirst().orElseThrow();
        }
    }

    private static Logger logger(RecordingHandler handler) {
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(handler);
        return logger;
    }

    /** Keeps the records of one test so the test can read what was reported and at which level. */
    private static final class RecordingHandler extends Handler {
        private final List<LogRecord> records = new ArrayList<>();

        @Override
        public synchronized void publish(LogRecord record) {
            records.add(record);
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }

        List<String> messages(Level level) {
            return records.stream().filter(record -> record.getLevel().equals(level))
                .map(LogRecord::getMessage).toList();
        }
    }
}
