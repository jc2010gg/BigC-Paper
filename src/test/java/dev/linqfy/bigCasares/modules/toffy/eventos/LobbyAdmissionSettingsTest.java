package dev.linqfy.bigCasares.modules.toffy.eventos;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LobbyAdmissionSettingsTest {

    @Test
    void theAdmissionsPerTickDefaultToFive() {
        ToffyEventSettings settings = ToffyEventSettings.load(new YamlConfiguration());

        assertEquals(5, settings.lobbyAdmissionsPerTick());
    }

    @Test
    void aConfiguredValueInRangeIsKept() throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString("lobby-admissions-per-tick: 20\n");

        assertEquals(20, ToffyEventSettings.load(yaml).lobbyAdmissionsPerTick());
    }

    @Test
    void aValueOutOfRangeFallsBackToTheDefaultWithAWarning() throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString("lobby-admissions-per-tick: 80\n");
        ToffyEventSettings settings = ToffyEventSettings.load(yaml);

        assertEquals(5, settings.lobbyAdmissionsPerTick());
        assertTrue(settings.warnings().stream().anyMatch(warning -> warning.contains("lobby-admissions-per-tick")));
    }
}
