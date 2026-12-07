package dev.linqfy.bigCasares.modules.toffy.eventos;

import org.bukkit.Material;

/** Which blocks a Spleef player may break. Pure: no Bukkit world, only the arena geometry and the materials. */
final class SpleefRules {

    private SpleefRules() {
    }

    /**
     * Whether breaking this block is a Spleef break. Only the floor blocks of the running arena qualify: inside the disc
     * of each layer, at the floor height of that layer, and made of the configured floor material. The walls, the rest of
     * the world and every other material stay protected.
     *
     * @param block           the material of the block before it breaks
     * @param configuredFloor {@code arena.materials.spleef-floor}, the material the arena floor was built with
     */
    static boolean breakable(ArenaLayout layout, int x, int y, int z, Material block, Material configuredFloor) {
        if (layout.type() != ToffyEventType.SPLEEF || block != configuredFloor) {
            return false;
        }
        if (!layout.layerFloors().contains(y)) {
            return false;
        }
        return ArenaLayout.inDisc(x - layout.centerX(), z - layout.centerZ(), layout.radius());
    }
}
