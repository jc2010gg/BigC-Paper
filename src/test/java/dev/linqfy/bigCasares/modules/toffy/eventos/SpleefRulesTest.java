package dev.linqfy.bigCasares.modules.toffy.eventos;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SpleefRulesTest {
    // Built as the settings build a spleef arena: floor at y 99, a second layer 6 blocks lower (y 93), radius 12.
    private static final ArenaLayout SPLEEF = new ArenaLayout(ToffyEventType.SPLEEF, 0, 100, 0, 12, 2, 6, 0);
    private static final Material CONFIGURED = Material.WHITE_CONCRETE;

    @Test
    void theConfiguredFloorMaterialBreaksOnTheFloor() {
        assertTrue(SpleefRules.breakable(SPLEEF, 1, 99, 1, Material.WHITE_CONCRETE, CONFIGURED));
    }

    @Test
    void theDefaultSnowIsNotBreakableWhenAnotherFloorIsConfigured() {
        assertFalse(SpleefRules.breakable(SPLEEF, 1, 99, 1, Material.SNOW_BLOCK, CONFIGURED));
    }

    @Test
    void theSecondLayerFloorCountsToo() {
        assertTrue(SpleefRules.breakable(SPLEEF, 0, 93, 0, Material.WHITE_CONCRETE, CONFIGURED));
    }

    @Test
    void spacesBetweenLayersOutsideTheDiscAndWallsStayProtected() {
        // Between the layers, above the floor, and outside the disc of the floor (radius 12 plus its rim).
        assertFalse(SpleefRules.breakable(SPLEEF, 1, 96, 1, Material.WHITE_CONCRETE, CONFIGURED));
        assertFalse(SpleefRules.breakable(SPLEEF, 1, 100, 1, Material.WHITE_CONCRETE, CONFIGURED));
        assertFalse(SpleefRules.breakable(SPLEEF, 15, 99, 0, Material.WHITE_CONCRETE, CONFIGURED));
    }

    @Test
    void otherArenasNeverUseTheSpleefRule() {
        ArenaLayout koth = new ArenaLayout(ToffyEventType.KOTH, 0, 100, 0, 20, 1, 1, 3);
        assertFalse(SpleefRules.breakable(koth, 1, 99, 1, Material.WHITE_CONCRETE, CONFIGURED));
    }
}
