package dev.linqfy.bigCasares.modules.netheritequest;

import com.google.gson.JsonParser;
import dev.linqfy.bigCasares.modules.donpollos.DonPollosModule;
import dev.linqfy.bigCasares.modules.mutango.MutangoModule;
import org.bukkit.NamespacedKey;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BossSoulPackTest {

    private static final Path JAVA = Path.of("resourcepack/java/assets/bigcasares");
    private static final Path BEDROCK = Path.of("resourcepack/bedrock");

    @Test
    void mutangoAndDonPolloRegisterTheirSoulModelEvenWhileOff() {
        new MutangoModule(null);
        new DonPollosModule(null);
        assertEquals(new NamespacedKey("bigcasares", "alma_mutango"),
            BossSoulItem.registeredModel(MutangoModule.SOUL_ID).orElseThrow());
        assertEquals(new NamespacedKey("bigcasares", "alma_don_pollo"),
            BossSoulItem.registeredModel(DonPollosModule.SOUL_ID).orElseThrow());
        assertTrue(BossSoulItem.registeredModel("another-boss").isEmpty());
    }

    @Test
    void aSoulIsRecognisedByItsPdcIdentityNotByItsModel() {
        BossSoulItem.registerModel("probe-boss", new NamespacedKey("bigcasares", "probe"));
        BossSoulItem.unregisterModel("probe-boss");
        assertTrue(BossSoulItem.registeredModel("probe-boss").isEmpty());
        assertFalse(BossSoulItem.isSoul(null));
    }

    @Test
    void bothPacksShipEverySoulTexture() throws IOException {
        var bedrockIcons = JsonParser.parseString(Files.readString(BEDROCK.resolve("textures/item_texture.json")))
            .getAsJsonObject().getAsJsonObject("texture_data");
        for (String model : List.of("alma_mutango", "alma_don_pollo")) {
            assertTrue(Files.readString(JAVA.resolve("items/" + model + ".json"))
                .contains("bigcasares:item/" + model), model);
            assertTrue(Files.readString(JAVA.resolve("models/item/" + model + ".json"))
                .contains("bigcasares:item/" + model), model);
            assertEquals(16, ImageIO.read(JAVA.resolve("textures/item/" + model + ".png").toFile()).getWidth(), model);
            assertTrue(Files.isRegularFile(BEDROCK.resolve("textures/item/" + model + ".png")), model);
            assertEquals("textures/item/" + model, bedrockIcons.getAsJsonObject("bigcasares." + model)
                .get("textures").getAsString());
        }
    }
}
