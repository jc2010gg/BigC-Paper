package dev.linqfy.bigCasares.modules.acidrain;

import dev.linqfy.bigCasares.modules.tideframe.HudGlyphs;
import dev.linqfy.bigCasares.modules.tideframe.ScreenOverlays;
import dev.linqfy.bigCasares.platform.ActionBarSlot;
import dev.linqfy.bigCasares.platform.TitleSlot;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Player;

import java.time.Duration;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * What a player sees and hears of the storm, replacing the boss bar and the chat: the warning sign with its countdown,
 * acid on the edges of the view while they stand in the rain, a red flash when it burns them, and one action bar line
 * that says where they stand (exposed or safe), how much acid they carry, what the rain costs them and their
 * protection. Java players with the pack get the drawn version; the rest get the same facts as text.
 */
final class AcidRainHud {
    private static final int METER_PIECES = 10;
    private static final Particle.DustOptions ACID_DUST = new Particle.DustOptions(Color.fromRGB(0x7be32a), 1.1f);

    private final AcidRainContaminationMeter meter = new AcidRainContaminationMeter();
    private final Random random = new Random();
    private final AcidRainDrawings drawings;
    private final Bar bar;
    private final java.util.function.Consumer<Player> sizzle;
    private final Set<UUID> overlaid = new HashSet<>();
    /** The drawing each player last got, so the same one is not sent again. */
    private final Map<UUID, ScreenOverlays.Drawing> lastDrawn = new HashMap<>();
    private final Map<UUID, Long> burnedUntil = new HashMap<>();
    private final Set<UUID> warnedByTitle = new HashSet<>();
    private ScreenOverlays overlays;
    private java.util.function.Predicate<UUID> umbrella = id -> false;
    private long ticks;

    /** The action bar line: it yields to other modules' notices and is taken away with the storm. */
    interface Bar {
        void show(Player player, Component line);

        void clear(Player player);

        void forget(UUID playerId);
    }

    /** The shared bar ({@link ActionBarSlot}). */
    private static final class SharedBar implements Bar {
        private final Map<UUID, Long> tokens = new HashMap<>();

        @Override
        public void show(Player player, Component line) {
            long token = ActionBarSlot.showPassive(player, line);
            if (token < 0) tokens.remove(player.getUniqueId()); else tokens.put(player.getUniqueId(), token);
        }

        @Override
        public void clear(Player player) {
            Long token = tokens.remove(player.getUniqueId());
            if (token != null) ActionBarSlot.clearPassive(player, token);
        }

        @Override
        public void forget(UUID playerId) {
            tokens.remove(playerId);
            ActionBarSlot.forget(playerId);
        }
    }

    AcidRainHud() {
        this(new SharedBar(), new AcidRainDrawings(), null);
    }

    /** @param sizzle what a burn looks and sounds like in the world; null for the real one */
    AcidRainHud(Bar bar, AcidRainDrawings drawings, java.util.function.Consumer<Player> sizzle) {
        this.bar = bar;
        this.drawings = drawings;
        this.sizzle = sizzle == null ? this::sizzle : sizzle;
    }

    /** Tells which players an umbrella keeps dry (the line then says so instead of "A salvo"). */
    void umbrella(java.util.function.Predicate<UUID> umbrella) {
        this.umbrella = umbrella == null ? id -> false : umbrella;
    }

    void overlays(ScreenOverlays overlays) {
        this.overlays = overlays;
    }

    AcidRainContaminationMeter meter() {
        return meter;
    }

    /**
     * Every 10 ticks. {@code affected} tells whether a player's world has the storm. The acid each player carries follows
     * the rain whatever the settings; {@code shown} ({@code screen-hud.enabled}) only decides whether they see it.
     */
    void tick(Collection<? extends Player> players, AcidRainSnapshot storm, AcidRainSettings settings,
              Function<Player, AcidRainExposureSnapshot> exposure, java.util.function.Predicate<Player> affected,
              boolean shown) {
        ticks += 10;
        boolean second = ticks % 20 == 0;
        int frame = (int) (ticks / 20);
        for (Player player : players) {
            UUID id = player.getUniqueId();
            if (storm.state() == AcidRainState.INACTIVE || !affected.test(player)) {
                meter.sheltered(id.toString(), 0.5);
                takeOverlay(player);
                bar.clear(player);
                warnedByTitle.remove(id);
                continue;
            }
            AcidRainExposureSnapshot state = exposure.apply(player);
            boolean wet = storm.state() == AcidRainState.ACTIVE && state.exposed() && !state.bypass();
            if (wet) meter.exposed(id.toString(), storm.level(), 0.5); else meter.sheltered(id.toString(), 0.5);
            if (!shown) {
                takeOverlay(player);
                bar.clear(player);
                continue;
            }
            boolean burned = burnedUntil.getOrDefault(id, 0L) > ticks;
            if (second || burned) overlay(player, storm, wet, burned, frame);
            if (second) {
                bar.show(player, line(player, storm, settings, state, wet));
                if (wet && settings.feedback().particles().enabled()) rain(player, storm.level());
            }
        }
    }

    private void overlay(Player player, AcidRainSnapshot storm, boolean wet, boolean burned, int frame) {
        boolean drawn = overlays != null && overlays.drawable(player);
        if (storm.state() == AcidRainState.WARNING) {
            if (drawn) {
                draw(player, drawings.warning(storm.remainingSeconds(), storm.totalSeconds(), frame));
            } else if (!warnedByTitle.contains(player.getUniqueId()) && !TitleSlot.held(player)) {
                // Without the pack: one plain title when the warning starts, once no other notice is on screen.
                warnedByTitle.add(player.getUniqueId());
                TitleSlot.show(player, Title.title(Component.text("LLUVIA ÁCIDA", NamedTextColor.GREEN),
                    Component.text("empieza en " + AcidRainScreens.clock(storm.remainingSeconds()) + " - buscá techo",
                        NamedTextColor.YELLOW), Title.Times.times(Duration.ofMillis(250), Duration.ofSeconds(3), Duration.ofMillis(500))));
            }
            return;
        }
        if (wet && drawn) {
            draw(player, drawings.exposed(storm.level(), frame, burned));
            return;
        }
        takeOverlay(player);
    }

    private void draw(Player player, ScreenOverlays.Drawing drawing) {
        UUID id = player.getUniqueId();
        // Each drawing outlasts its second, so the frame already on screen is not sent twice.
        if (drawing == lastDrawn.get(id) && overlays.showing(player)) return;
        if (overlays.show(player, drawing)) {
            overlaid.add(id);
            lastDrawn.put(id, drawing);
        } else {
            lastDrawn.remove(id);
        }
    }

    private void takeOverlay(Player player) {
        lastDrawn.remove(player.getUniqueId());
        if (overlaid.remove(player.getUniqueId()) && overlays != null) overlays.clear(player);
    }

    /** The rain burned the player: flash the edges red, sizzle and smoke, and say what it cost. */
    void burned(Player player, double damage, AcidRainSnapshot storm, AcidRainSettings settings,
                AcidRainExposureSnapshot state, boolean shown) {
        if (shown) {
            burnedUntil.put(player.getUniqueId(), ticks + 20);
            overlay(player, storm, true, true, (int) (ticks / 20));
            bar.show(player, line(player, storm, settings, state, true));
        }
        sizzle.accept(player);
    }

    private void sizzle(Player player) {
        player.playSound(player.getLocation(), Sound.BLOCK_FIRE_EXTINGUISH, 0.45f, 1.6f + random.nextFloat() * 0.3f);
        Location chest = player.getLocation().add(0, 1.2, 0);
        player.getWorld().spawnParticle(Particle.DUST, chest, 8, 0.3, 0.4, 0.3, 0, ACID_DUST);
        player.getWorld().spawnParticle(Particle.SMOKE, chest, 4, 0.25, 0.3, 0.25, 0.01);
    }

    /** Water, milk or an antacid: the meter empties. */
    void washed(UUID playerId) {
        meter.clear(playerId.toString());
    }

    void forget(UUID playerId) {
        overlaid.remove(playerId);
        lastDrawn.remove(playerId);
        bar.forget(playerId);
        if (overlays != null) overlays.forget(playerId);
        burnedUntil.remove(playerId);
        warnedByTitle.remove(playerId);
        meter.clear(playerId.toString());
    }

    /** The storm is over (or the module stops): every overlay and line comes off, and nobody carries acid any more. */
    void clearAll(Collection<? extends Player> players) {
        for (Player player : players) {
            takeOverlay(player);
            bar.clear(player);
        }
        overlaid.clear();
        lastDrawn.clear();
        drawings.clear();
        meter.clearAll();
        burnedUntil.clear();
        warnedByTitle.clear();
    }

    // ---------------------------------------------------------------- the action bar line

    private static final TextColor READOUT = TextColor.color(0xe1f4e4);
    private static final TextColor SHELTER = TextColor.color(0xa7debc);
    private static final TextColor CAUTION = TextColor.color(0xedc77b);
    private static final TextColor DANGER = TextColor.color(0xff7a66);

    Component line(Player player, AcidRainSnapshot storm, AcidRainSettings settings, AcidRainExposureSnapshot state,
                   boolean wet) {
        boolean glyphs = overlays != null && overlays.drawable(player);
        String id = player.getUniqueId().toString();
        TextComponent.Builder line = Component.text().color(READOUT);
        int protection = (int) Math.round(Math.max(0, Math.min(100, state.protectionPercent())));
        switch (storm.state()) {
            case WARNING -> {
                icon(line, glyphs, HudGlyphs.Icon.WARNING);
                line.append(Component.text("Lluvia ácida en "));
                line.append(Component.text(AcidRainScreens.clock(storm.remainingSeconds()), CAUTION));
                line.append(Component.text(" · Buscá techo"));
                return line.build();
            }
            case ENDING -> {
                icon(line, glyphs, HudGlyphs.Icon.ROOF);
                line.append(Component.text("Afloja la lluvia ácida", SHELTER));
                meterPart(line, glyphs, id);
                return line.build();
            }
            default -> { }
        }
        if (state.bypass()) {
            icon(line, glyphs, HudGlyphs.Icon.SHIELD);
            return line.append(Component.text("El ácido no te afecta", SHELTER)).build();
        }
        if (wet) {
            icon(line, glyphs, HudGlyphs.Icon.DROP);
            line.append(Component.text("Expuesto", DANGER));
            meterPart(line, glyphs, id);
            AcidRainLevelSettings level = settings.settingsFor(storm.level());
            // As the damage service works it out: the exact protection (the line shows it rounded) and no damage at
            // all while damage is switched off.
            double exact = Math.max(0, Math.min(100, state.protectionPercent()));
            double hearts = settings.damage().enabled() && exact < 100
                ? Math.max(0, level.damage()) * (1 - exact / 100.0) * meter.damageMultiplier(id) / 2 : 0;
            line.append(Component.text(hearts > 0
                ? "  " + hearts(hearts) + "/" + Math.max(1, level.intervalSeconds()) + " s" : "  sin daño"));
        } else {
            icon(line, glyphs, HudGlyphs.Icon.ROOF);
            boolean dryUnderUmbrella = storm.state() == AcidRainState.ACTIVE && umbrella.test(player.getUniqueId());
            line.append(Component.text(dryUnderUmbrella ? "Bajo el paraguas" : "A salvo", SHELTER));
            meterPart(line, glyphs, id);
        }
        line.append(Component.text("  "));
        icon(line, glyphs, HudGlyphs.Icon.SHIELD);
        line.append(Component.text((glyphs ? "" : "Prot. ") + protection + "%"));
        if (wet) line.append(Component.text(" · Buscá techo"));
        return line.build();
    }

    private static void icon(TextComponent.Builder line, boolean glyphs, HudGlyphs.Icon icon) {
        if (glyphs) line.append(HudGlyphs.icon(icon)).append(Component.space());
    }

    private void meterPart(TextComponent.Builder line, boolean glyphs, String id) {
        int lit = meter.pieces(id, METER_PIECES);
        line.append(Component.text("  "));
        if (glyphs) {
            line.append(HudGlyphs.meter(lit, METER_PIECES));
        } else {
            line.append(Component.text("Ácido " + lit + "/" + METER_PIECES));
        }
    }

    /**
     * "−0,25❤", "−0,5❤", "−1❤", "−1,5❤": quarters of a heart with a decimal comma (the game font draws ¼ and ½ as tiny
     * glyphs that read like a percent sign).
     */
    static String hearts(double hearts) {
        // Quarter hearts read best; under a quarter (good gear) the damage is still real, so it goes in hundredths
        // instead of rounding to "−0" or up to "−0,25".
        double rounded = hearts > 0 && hearts < 0.25
            ? Math.max(0.01, Math.round(hearts * 100) / 100.0)
            : Math.max(0, Math.round(hearts * 4) / 4.0);
        String amount = rounded == Math.rint(rounded) ? Long.toString((long) rounded)
            : String.format(java.util.Locale.ROOT, "%.2f", rounded).replaceAll("0+$", "").replace('.', ',');
        return "−" + amount + "❤";
    }

    // ---------------------------------------------------------------- the rain itself

    /** Green drops falling around the player and acid hissing where it lands. Only the player sees it. */
    private void rain(Player player, AcidRainLevel level) {
        Location eye = player.getEyeLocation();
        int drops = level == AcidRainLevel.ACID ? 10 : level == AcidRainLevel.TOXIC ? 16 : 22;
        player.spawnParticle(Particle.FALLING_DUST, eye.clone().add(0, 3.5, 0), drops, 4.5, 1.5, 4.5, 0,
            Material.LIME_CONCRETE_POWDER.createBlockData());
        for (int i = 0; i < 3; i++) {
            double dx = random.nextDouble() * 10 - 5, dz = random.nextDouble() * 10 - 5;
            Location spot = player.getLocation().add(dx, 0, dz);
            spot.setY(player.getWorld().getHighestBlockYAt(spot) + 1.05);
            if (Math.abs(spot.getY() - player.getLocation().getY()) > 12) continue;
            player.spawnParticle(Particle.DUST, spot, 3, 0.15, 0.02, 0.15, 0, ACID_DUST);
            player.spawnParticle(Particle.SMOKE, spot, 1, 0.1, 0.02, 0.1, 0.005);
        }
        if (random.nextInt(6) == 0) {
            player.playSound(player.getLocation(), Sound.BLOCK_FIRE_EXTINGUISH, 0.12f, 1.9f);
        }
    }
}
