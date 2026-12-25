package dev.linqfy.bigCasares.modules.resourcepack;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ResourcePackBuilderTest {

    @TempDir
    Path tempDir;

    @Test
    void generatesBothPacksAndDeterministicJavaShaOne() throws Exception {
        ResourcePackFixture fixture = ResourcePackFixture.create(tempDir, true);
        ResourcePackBuilder builder = new ResourcePackBuilder(fixture.sourceRoot(), fixture.outputRoot());

        ResourcePackBuildResult first = builder.build();
        Files.delete(fixture.outputRoot().resolve("manifest.json"));
        ResourcePackBuildResult second = builder.build();

        assertTrue(Files.isRegularFile(fixture.outputRoot().resolve("bigcasares-java.zip")));
        assertTrue(Files.isRegularFile(fixture.outputRoot().resolve("bigcasares-bedrock.mcpack")));
        assertTrue(Files.isRegularFile(fixture.outputRoot().resolve("checksums.yml")));
        assertEquals(first.manifest().javaSha1(), second.manifest().javaSha1());
        assertEquals(40, first.manifest().javaSha1().length());
    }

    /** The build's own pack is the one of a server with tideframe-ui off, its default: the panels are only added when on. */
    @Test
    void panelAssetsAreOnlyBuiltWhenThePanelsAreOn() throws Exception {
        ResourcePackFixture fixture = ResourcePackFixture.create(tempDir, true);
        Files.createDirectories(fixture.sourceRoot().resolve("sources/pantalla"));
        // The panels draw with the plugin's own font, which the build ships in the jar.
        Path font = fixture.javaRoot().resolve("assets/bigcasares/textures/font/fuente.png");
        Files.createDirectories(font.getParent());
        try (var shipped = getClass().getResourceAsStream("/assets/bigcasares/textures/font/fuente.png")) {
            Files.copy(shipped, font);
        }
        Path zip = fixture.outputRoot().resolve("bigcasares-java.zip");

        new ResourcePackBuilder(fixture.sourceRoot(), fixture.outputRoot()).build();
        assertEquals(0, panelEntries(zip));
        new ResourcePackBuilder(fixture.sourceRoot(), fixture.outputRoot(), List.of(), true).build();
        assertTrue(panelEntries(zip) > 0);
    }

    private static long panelEntries(Path zip) throws Exception {
        try (ZipFile pack = new ZipFile(zip.toFile())) {
            return pack.stream().filter(entry -> entry.getName().contains("pantalla")).count();
        }
    }

    @Test
    void preservesBedrockUuidAndSkipsUnchangedInputs() throws Exception {
        ResourcePackFixture fixture = ResourcePackFixture.create(tempDir, true);
        ResourcePackBuilder builder = new ResourcePackBuilder(fixture.sourceRoot(), fixture.outputRoot());

        ResourcePackBuildResult first = builder.build();
        ResourcePackBuildResult second = builder.build();

        assertEquals(UUID.fromString("7e1cc35b-7a9f-4af4-b930-93f936f9cb64"), first.manifest().bedrockUuid());
        assertFalse(first.skipped());
        assertTrue(second.skipped());
        assertEquals(first.manifest(), second.manifest());
    }
}
