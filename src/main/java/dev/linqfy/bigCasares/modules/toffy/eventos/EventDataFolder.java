package dev.linqfy.bigCasares.modules.toffy.eventos;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * Folder of the event data (snapshots.yml, rewards-pending). Older builds kept it in {@code data/staff-events}; that
 * folder is moved to {@code data/toffy-complementaries/eventos} once. When the move fails the old folder stays in use,
 * so no saved inventory is lost. When both folders hold inventories nothing is moved or merged: the events refuse to
 * start until an admin merges them by hand.
 */
public final class EventDataFolder {
    static final String LEGACY = "data/staff-events";
    static final String CURRENT = "data/toffy-complementaries/eventos";
    private static final String REWARDS_PENDING = "rewards-pending";

    /**
     * @param folder   folder to use from now on
     * @param moved    true when the legacy folder was moved to {@code folder} by this call
     * @param failure  why the move failed; the legacy folder is then the one returned
     * @param conflict non-null when both folders hold inventories: the message names both paths and the events must
     *                 not start
     * @param warnings journal files that were left in the legacy folder; the events still start
     */
    public record Resolution(Path folder, boolean moved, IOException failure, String conflict, List<String> warnings) {
        public Resolution {
            warnings = List.copyOf(warnings);
        }

        Resolution(Path folder, boolean moved, IOException failure, String conflict) {
            this(folder, moved, failure, conflict, List.of());
        }
    }

    private EventDataFolder() {
    }

    /**
     * Moves the legacy folder when it exists and the new one does not. An existing new folder wins, unless the legacy
     * folder still has inventories in it, which is reported as a conflict.
     */
    public static Resolution resolve(Path dataFolder) {
        Path legacy = dataFolder.resolve(LEGACY);
        Path current = dataFolder.resolve(CURRENT);
        if (!Files.isDirectory(legacy)) {
            return new Resolution(current, false, null, null);
        }
        if (Files.exists(current)) {
            Path legacySnapshots = legacy.resolve("snapshots.yml");
            if (hasInventories(legacySnapshots)) {
                return new Resolution(current, false, null, "Hay inventarios de eventos en " + legacySnapshots
                    + " y tambien existe " + current + ". Uni los dos archivos a mano antes de iniciar eventos.");
            }
            // The new folder wins; the legacy reward journal is still carried over so no prize evidence is left behind.
            return new Resolution(current, false, null, null, carryRewardJournal(legacy, current));
        }
        try {
            Files.createDirectories(current.getParent());
            Files.move(legacy, current);
            return new Resolution(current, true, null, null);
        } catch (IOException failure) {
            return new Resolution(legacy, false, failure, null);
        }
    }

    /**
     * Moves the reward journal files ({@code *.yml}) of the legacy folder into the new one. A file is never overwritten:
     * one that already exists in the new folder stays where it is and is reported.
     */
    private static List<String> carryRewardJournal(Path legacy, Path current) {
        List<String> warnings = new ArrayList<>();
        Path source = legacy.resolve(REWARDS_PENDING);
        if (!Files.isDirectory(source)) {
            return warnings;
        }
        Path target = current.resolve(REWARDS_PENDING);
        List<Path> files;
        try (Stream<Path> listed = Files.list(source)) {
            files = listed.filter(path -> Files.isRegularFile(path) && path.getFileName().toString().endsWith(".yml"))
                .toList();
        } catch (IOException failure) {
            warnings.add("No se pudo leer " + source + ": " + failure.getMessage());
            return warnings;
        }
        for (Path file : files) {
            Path destination = target.resolve(file.getFileName());
            if (Files.exists(destination)) {
                warnings.add("El premio " + file + " queda en la carpeta vieja: ya existe " + destination + ".");
                continue;
            }
            try {
                Files.createDirectories(target);
                Files.move(file, destination);
            } catch (IOException failure) {
                warnings.add("No se pudo mover " + file + " a " + destination + ": " + failure.getMessage());
            }
        }
        return warnings;
    }

    /** A snapshot file with content, or one that cannot be checked (treated as holding inventories). */
    private static boolean hasInventories(Path snapshots) {
        if (!Files.exists(snapshots)) {
            return false;
        }
        try {
            return Files.size(snapshots) > 0;
        } catch (IOException unreadable) {
            return true;
        }
    }
}
