package dev.linqfy.bigCasares.platform;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.constantpool.MemberRefEntry;
import java.lang.classfile.constantpool.PoolEntry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A player has one title and one action bar, shared by every module: a line sent around {@link TitleSlot} or
 * {@link ActionBarSlot} covers a notice nobody knows about. Reads what the compiled classes call, so a method reference
 * ({@code Player::showTitle}, how Relleno slipped by) counts like a call.
 */
class SharedScreenLinesTest {
    private static final Set<String> DIRECT = Set.of("showTitle", "sendTitle", "sendTitlePart", "clearTitle", "resetTitle",
        "sendActionBar");
    /** The only classes that talk to the player; everything else goes through them. */
    private static final Set<String> ALLOWED = Set.of("dev/linqfy/bigCasares/platform/TitleSlot",
        "dev/linqfy/bigCasares/platform/ActionBarSlot");

    @Test
    void everyTitleAndActionBarGoesThroughItsSlot() throws Exception {
        Path classes = Path.of(TitleSlot.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        List<Path> files;
        try (var walk = Files.walk(classes)) {
            files = walk.filter(file -> file.toString().endsWith(".class")).toList();
        }
        List<String> direct = new ArrayList<>();
        int allowed = 0;
        for (Path file : files) {
            var parsed = ClassFile.of().parse(file);
            String name = parsed.thisClass().asInternalName();
            for (PoolEntry entry : parsed.constantPool()) {
                if (!(entry instanceof MemberRefEntry call) || !DIRECT.contains(call.name().stringValue())
                    || call.owner().asInternalName().startsWith("dev/linqfy/")) {
                    continue;
                }
                if (ALLOWED.contains(name)) allowed++;
                else direct.add(name + " -> " + call.owner().asInternalName() + "." + call.name().stringValue());
            }
        }
        assertEquals(List.of(), direct);
        assertTrue(files.size() > 1_000 && allowed >= 5, "the scan really read the plugin: " + files.size() + ", " + allowed);
    }
}
