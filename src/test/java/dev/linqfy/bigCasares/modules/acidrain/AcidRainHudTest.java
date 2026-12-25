package dev.linqfy.bigCasares.modules.acidrain;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The storm goes on with {@code screen-hud} switched off; only what the player sees stops. */
class AcidRainHudTest {
    private static final UUID ANA = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final AcidRainSettings SETTINGS = AcidRainSettingsLoader.load(new org.bukkit.configuration.file.YamlConfiguration())
        .settings();

    private final List<String> bar = new ArrayList<>();
    private final List<Player> sizzled = new ArrayList<>();
    private final Player ana = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[] {Player.class},
        (proxy, method, args) -> switch (method.getName()) {
            case "getUniqueId" -> ANA;
            case "hashCode" -> 1;
            case "equals" -> proxy == args[0];
            default -> throw new UnsupportedOperationException(method.getName());
        });
    private final AcidRainHud hud = new AcidRainHud(new AcidRainHud.Bar() {
        @Override
        public void show(Player player, Component line) {
            StringBuilder text = new StringBuilder();
            write(line, text);
            bar.add(text.toString());
        }

        @Override
        public void clear(Player player) {
            if (!bar.isEmpty() && !bar.getLast().isEmpty()) bar.add("");
        }

        @Override
        public void forget(UUID playerId) {
        }
    }, new AcidRainDrawings(), sizzled::add);

    /** The review case: the meter froze at its last value, and with it the extra damage, even under a roof. */
    @Test
    void theAcidRisesAndFallsWithTheScreenOff() {
        for (int second = 0; second < 60; second++) tick(AcidRainState.ACTIVE, true, false);
        assertEquals(1.5, hud.meter().damageMultiplier(ANA.toString()), 1e-9, "soaked: half again as much damage");
        for (int second = 0; second < 25; second++) tick(AcidRainState.ACTIVE, false, false);
        assertEquals(1.0, hud.meter().damageMultiplier(ANA.toString()), 1e-9, "dried under the roof");
        assertTrue(bar.isEmpty(), "and none of it was shown");
    }

    @Test
    void aBurnWithTheScreenOffIsHeardButNotDrawn() {
        hud.burned(ana, 1, storm(AcidRainState.ACTIVE), SETTINGS, state(true), false);
        assertEquals(List.of(ana), sizzled);
        assertTrue(bar.isEmpty());
        // Switched on again later, no old burn shows up.
        hud.burned(ana, 1, storm(AcidRainState.ACTIVE), SETTINGS, state(true), true);
        assertEquals(1, bar.size());
        assertTrue(bar.getFirst().startsWith("Expuesto"), bar.getFirst());
    }

    @Test
    void switchingItOffTakesTheLineAway() {
        tick(AcidRainState.ACTIVE, false, true);
        assertTrue(bar.getLast().startsWith("A salvo"), bar.getLast());
        tick(AcidRainState.ACTIVE, false, false);
        assertEquals("", bar.getLast());
    }

    /** An admin's stop with {@code ending-seconds: 0} goes straight to "no storm": nothing may be left behind. */
    @Test
    void theEndLeavesNeitherAcidNorALine() {
        for (int second = 0; second < 10; second++) tick(AcidRainState.ACTIVE, true, true);
        assertTrue(hud.meter().value(ANA.toString()) > 0);
        assertFalse(bar.getLast().isEmpty());
        hud.clearAll(List.of(ana));
        assertEquals(0, hud.meter().value(ANA.toString()));
        assertEquals("", bar.getLast());
    }

    /** One second: two cycles of ten ticks. */
    private void tick(AcidRainState state, boolean exposed, boolean shown) {
        for (int cycle = 0; cycle < 2; cycle++) {
            hud.tick(List.of(ana), storm(state), withoutParticles(), player -> state(exposed), player -> true, shown);
        }
    }

    private static AcidRainSettings withoutParticles() {
        var yaml = new org.bukkit.configuration.file.YamlConfiguration();
        yaml.set("acid-rain.particles.enabled", false);
        return AcidRainSettingsLoader.load(yaml).settings();
    }

    private static AcidRainExposureSnapshot state(boolean exposed) {
        return new AcidRainExposureSnapshot(ANA.toString(), "world", true, exposed, false, 0);
    }

    private static AcidRainSnapshot storm(AcidRainState state) {
        Instant start = Instant.parse("2026-12-22T12:00:00Z");
        return new AcidRainSnapshot(state, AcidRainLevel.ACID, start, start.plusSeconds(300), 300, 300,
            new AcidRainWorldSettings(Set.of("world"), Set.of()));
    }

    private static void write(Component component, StringBuilder out) {
        if (component instanceof TextComponent text) out.append(text.content());
        component.children().forEach(child -> write(child, out));
    }
}
