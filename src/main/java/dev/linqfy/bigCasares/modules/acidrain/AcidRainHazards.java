package dev.linqfy.bigCasares.modules.acidrain;

import dev.linqfy.bigCasares.platform.ActionBarSlot;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.AreaEffectCloud;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.ThrownPotion;
import org.bukkit.event.entity.EntityPotionEffectEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.potion.PotionType;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Storm hazards: acid puddles, armour corrosion, washing the acid off with
 * water or milk, and the acid-rain flask. Decisions live in
 * {@link AcidRainPuddleField} and {@link AcidRainCorrosion}; this class reads
 * and changes the world.
 */
final class AcidRainHazards {
    static final String FLASK_KEY = "acidrain_flask";
    private static final Color ACID = Color.fromRGB(0x7CFF2E);
    private static final Particle.DustOptions ACID_DUST = new Particle.DustOptions(ACID, 1.2f);
    private static final EquipmentSlot[] ARMOR = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS,
        EquipmentSlot.FEET};
    private static final long CLEANSE_MESSAGE_COOLDOWN = 100L;
    private static final long FILL_COOLDOWN = 20L;

    private final Plugin plugin;
    private final Supplier<AcidRainSettings> settings;
    private final Function<Player, AcidRainExposureSnapshot> exposure;
    private final Function<String, Sound> sounds;
    private final java.util.function.Consumer<UUID> decontaminate;
    private final Random random = new Random();
    private final AcidRainPuddleField puddles = new AcidRainPuddleField();
    private final AcidRainCorrosion corrosion = new AcidRainCorrosion();
    private final Map<UUID, Long> lastCleanseMessage = new HashMap<>();
    private final Map<UUID, Long> lastFill = new HashMap<>();
    private final NamespacedKey flaskKey;
    private final AcidRainEffectMarks<PotionEffectType> effects = new AcidRainEffectMarks<>();
    /** Players no acid touches ({@code bigcasares.acidrain.bypass}); every hazard asks before it hurts or slows. */
    private java.util.function.Predicate<Player> immune = player -> false;
    /** True while this class itself changes a player's effects. */
    private boolean applying;
    private long now;

    AcidRainHazards(Plugin plugin, Supplier<AcidRainSettings> settings,
                    Function<Player, AcidRainExposureSnapshot> exposure, Function<String, Sound> sounds,
                    java.util.function.Consumer<UUID> decontaminate) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.exposure = Objects.requireNonNull(exposure, "exposure");
        this.sounds = Objects.requireNonNull(sounds, "sounds");
        this.decontaminate = Objects.requireNonNull(decontaminate, "decontaminate");
        this.flaskKey = new NamespacedKey(AcidRainMobIdentity.NAMESPACE, FLASK_KEY);
    }

    /** One hazard cycle, every {@code cadence} game ticks, whatever the storm state. */
    void tick(long cadence, AcidRainSnapshot storm) {
        now += cadence;
        puddles.expire(now);
        AcidRainHazardSettings hazards = settings.get().hazards();
        boolean active = storm != null && storm.state() == AcidRainState.ACTIVE;
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            if (!vulnerable(player)) {
                continue;
            }
            hurtInPuddle(player, hazards.puddles());
            if (!active || !storm.worlds().isAffected(player.getWorld().getName())) {
                continue;
            }
            // Only where it is raining acid: anywhere else water is just water.
            if (hazards.cleanse().water() && player.isInWater()) {
                cleanse(player, "El agua te sacó el ácido de encima.");
            }
            AcidRainExposureSnapshot seen = exposure.apply(player);
            String id = player.getUniqueId().toString();
            if (hazards.puddles().enabled() && seen.exposed() && !seen.bypass()
                && puddles.due(id, now, hazards.puddles().intervalSeconds() * 20L, random)) {
                spawnPuddleNear(player, hazards.puddles());
            }
            if (corrosion.due(id, now, storm.level(), seen.exposed(), seen.bypass(), hazards.corrosion())) {
                corrode(player, seen.protectionPercent(), hazards.corrosion());
            }
        }
    }

    /** A storm mob left acid here while alive (a spider's trail or burst, a skeleton's glob): a shorter puddle. */
    void puddleAt(Location at) {
        AcidRainPuddleSettings puddle = settings.get().hazards().puddles();
        if (puddle.enabled() && at.getWorld() != null) {
            spawnPuddle(at.clone(), puddle, Math.max(40, puddle.durationTicks() / 2));
        }
    }

    /**
     * The corroded zombie's blow: one worn armour piece loses durability (double the rain's corrosion), whatever
     * the level, unless it is acid-proof gear.
     */
    void corrodeByHit(Player player) {
        AcidRainCorrosionSettings corrosion = settings.get().hazards().corrosion();
        if (!corrosion.enabled() || !vulnerable(player)) return;
        java.util.List<EquipmentSlot> worn = new java.util.ArrayList<>();
        for (EquipmentSlot slot : ARMOR) {
            ItemStack piece = player.getInventory().getItem(slot);
            if (piece != null && !piece.getType().isAir() && piece.getType().getMaxDurability() > 0
                && !acidProof.test(piece)) {
                worn.add(slot);
            }
        }
        if (worn.isEmpty()) return;
        player.damageItemStack(worn.get(random.nextInt(worn.size())), Math.max(1, corrosion.amount() * 2));
        player.getWorld().spawnParticle(Particle.DUST, player.getLocation().add(0, 1.0, 0), 10, 0.3, 0.5, 0.3, 0.0,
            ACID_DUST);
        play(player.getLocation(), "BLOCK_FIRE_EXTINGUISH", 0.6f, 1.3f);
        ActionBarSlot.show(player, net.kyori.adventure.text.Component.text("El zombi corroído te comió la armadura",
            net.kyori.adventure.text.format.NamedTextColor.RED));
    }

    /** Whether the rain reaches the player's spot (an umbrella keeps the player dry but the bottle still fills). */
    private java.util.function.Predicate<Player> openSky;

    void openSky(java.util.function.Predicate<Player> openSky) {
        this.openSky = Objects.requireNonNull(openSky, "openSky");
    }

    /** Gear the acid cannot eat (the gas mask and the acid suit); set by the runtime. */
    private java.util.function.Predicate<ItemStack> acidProof = item -> false;

    void acidProof(java.util.function.Predicate<ItemStack> acidProof) {
        this.acidProof = acidProof == null ? item -> false : acidProof;
    }

    /** A storm mob finished melting here. */
    void onMobMelted(Location at) {
        AcidRainPuddleSettings puddle = settings.get().hazards().puddles();
        if (puddle.enabled() && puddle.fromMeltedMobs()) {
            spawnPuddle(at.clone(), puddle, puddle.durationTicks());
        }
    }

    void onMilk(Player player) {
        if (settings.get().hazards().cleanse().milk()) {
            cleanse(player, "La leche te sacó el ácido de encima.");
        }
    }

    /**
     * A glass bottle used in the open during the storm fills with acid rain.
     * Returns true when the click was handled (the caller cancels it).
     */
    boolean tryFill(Player player, ItemStack held, AcidRainSnapshot storm, EquipmentSlot hand) {
        AcidRainFlaskSettings flask = settings.get().hazards().flask();
        if (!flask.enabled() || held == null || held.getType() != Material.GLASS_BOTTLE
            || storm == null || storm.state() != AcidRainState.ACTIVE
            || !storm.worlds().isAffected(player.getWorld().getName())
            || !(openSky != null ? openSky.test(player) : exposure.apply(player).exposed())) {
            return false;
        }
        Long last = lastFill.get(player.getUniqueId());
        if (last != null && now - last < FILL_COOLDOWN) {
            return true;
        }
        lastFill.put(player.getUniqueId(), now);
        held.setAmount(held.getAmount() - 1);
        player.getInventory().setItem(hand, held.getAmount() <= 0 ? null : held);
        Map<Integer, ItemStack> leftover = player.getInventory().addItem(createFlask());
        leftover.values().forEach(stack -> player.getWorld().dropItemNaturally(player.getLocation(), stack));
        play(player.getLocation(), "ITEM_BOTTLE_FILL", 1.0f, 0.7f);
        player.getWorld().spawnParticle(Particle.DUST, player.getEyeLocation(), 8, 0.2, 0.2, 0.2, 0.0, ACID_DUST);
        return true;
    }

    boolean isFlask(ItemStack stack) {
        return stack != null && stack.hasItemMeta()
            && stack.getItemMeta().getPersistentDataContainer().has(flaskKey, PersistentDataType.BYTE);
    }

    /** The flask broke: acid damage and poison around it instead of a potion effect. */
    boolean onFlaskSplash(ThrownPotion potion, java.util.Collection<LivingEntity> affected,
                          java.util.function.BiConsumer<LivingEntity, Double> setIntensity) {
        if (!isFlask(potion.getItem())) {
            return false;
        }
        AcidRainFlaskSettings flask = settings.get().hazards().flask();
        for (LivingEntity living : affected) {
            setIntensity.accept(living, 0.0);
        }
        // Switched off, a flask filled before breaks like plain glass.
        if (!flask.enabled()) return true;
        Location at = potion.getLocation();
        Entity thrower = potion.getShooter() instanceof Entity entity ? entity : null;
        for (LivingEntity living : at.getWorld().getLivingEntities()) {
            if (living.getLocation().distanceSquared(at) > flask.radius() * flask.radius() || isAcidMob(living)
                || living instanceof Player player && !vulnerable(player)) {
                continue;
            }
            living.damage(flask.damage(), thrower);
            if (flask.poisonTicks() > 0) {
                afflict(living, new PotionEffect(PotionEffectType.POISON, flask.poisonTicks(), 0, false, true, true));
            }
        }
        at.getWorld().spawnParticle(Particle.DUST, at, 30, flask.radius() / 2, 0.3, flask.radius() / 2, 0.0, ACID_DUST);
        play(at, "BLOCK_LAVA_EXTINGUISH", 0.8f, 1.4f);
        AcidRainPuddleSettings puddle = settings.get().hazards().puddles();
        if (flask.leavesPuddle() && puddle.enabled()) {
            spawnPuddle(groundBelow(at), puddle, Math.max(40, puddle.durationTicks() / 2));
        }
        return true;
    }

    void immune(java.util.function.Predicate<Player> immune) {
        this.immune = Objects.requireNonNull(immune, "immune");
    }

    /** Whether the acid can hurt this entity: anything but a player it does not affect. */
    boolean canHurt(Entity entity) {
        return !(entity instanceof Player player) || vulnerable(player);
    }

    /**
     * Gives an effect of the acid and, for a player, remembers it as the acid's, also when a stronger one from elsewhere
     * keeps it hidden. When a longer one of the same strength stays instead, there is nothing of the acid's to remember.
     */
    void afflict(LivingEntity target, PotionEffect effect) {
        if (!(target instanceof Player player)) {
            target.addPotionEffect(effect);
            return;
        }
        // One just like it was already there, or the change was refused: nothing new to remember, and it may not be ours.
        if (carries(player, effect)) return;
        applying = true;
        try {
            player.addPotionEffect(effect);
        } finally {
            applying = false;
        }
        if (carries(player, effect)) {
            effects.applied(player.getUniqueId(), effect.getType(), effect.getAmplifier(), effect.getDuration(), tick());
        }
    }

    private static boolean carries(Player player, PotionEffect effect) {
        return carried(player, effect.getType()).stream().anyMatch(carried ->
            carried.getAmplifier() == effect.getAmplifier() && carried.getDuration() == effect.getDuration());
    }

    /** The game changed a player's effects for a reason other than the acid ({@link #afflict} and washing it off). */
    void effectChanged(EntityPotionEffectEvent event) {
        if (applying) return;
        UUID id = event.getEntity().getUniqueId();
        PotionEffect given = event.getNewEffect();
        if (given == null) {
            effects.removed(id, event.getModifiedType());
            return;
        }
        // Nothing of that type was left: an old mark says nothing about this one.
        if (event.getAction() == EntityPotionEffectEvent.Action.ADDED) effects.removed(id, given.getType());
        else effects.given(id, given.getType(), given.getAmplifier(), given.getDuration(), tick());
    }

    /** The player's effects of one type: the visible one and, under it, the weaker and longer ones waiting for their turn. */
    private static List<PotionEffect> carried(Player player, PotionEffectType type) {
        List<PotionEffect> all = new java.util.ArrayList<>();
        for (PotionEffect at = player.getPotionEffect(type); at != null; at = at.getHiddenPotionEffect()) all.add(at);
        return all;
    }

    private long tick() {
        return plugin.getServer().getCurrentTick();
    }

    void forget(UUID playerId) {
        effects.forget(playerId);
        puddles.forget(playerId.toString());
        corrosion.forget(playerId.toString());
        lastCleanseMessage.remove(playerId);
        lastFill.remove(playerId);
    }

    void shutdown() {
        effects.clear();
        puddles.clear();
        corrosion.clear();
        lastCleanseMessage.clear();
        lastFill.clear();
    }

    ItemStack createFlask() {
        ItemStack flask = new ItemStack(Material.SPLASH_POTION);
        PotionMeta meta = (PotionMeta) flask.getItemMeta();
        meta.setBasePotionType(PotionType.MUNDANE);
        meta.setColor(ACID);
        // Its own drawing in the pack (a round flask of glowing acid) instead of a tinted splash potion.
        meta.setItemModel(new NamespacedKey("bigcasares", "acid_rain_flask"));
        meta.displayName(Component.text("Frasco de lluvia ácida", NamedTextColor.GREEN)
            .decoration(TextDecoration.ITALIC, false));
        meta.lore(List.of(
            Component.text("Lanzalo: quema y envenena donde se rompe.", NamedTextColor.GRAY)
                .decoration(TextDecoration.ITALIC, false)));
        meta.getPersistentDataContainer().set(flaskKey, PersistentDataType.BYTE, (byte) 1);
        flask.setItemMeta(meta);
        return flask;
    }

    // ---- internals ---------------------------------------------------------------------------

    private void hurtInPuddle(Player player, AcidRainPuddleSettings settings) {
        if (!settings.enabled() || puddles.size() == 0) {
            return;
        }
        Location at = player.getLocation();
        if (puddles.containing(player.getWorld().getName(), at.getX(), at.getY(), at.getZ()).isEmpty()) {
            return;
        }
        if (settings.damage() > 0) {
            player.damage(settings.damage());
        }
        if (settings.slownessTicks() > 0) {
            afflict(player, new PotionEffect(PotionEffectType.SLOWNESS, settings.slownessTicks(), 0, false, true, true));
        }
    }

    private void spawnPuddleNear(Player player, AcidRainPuddleSettings settings) {
        World world = player.getWorld();
        Location center = player.getLocation();
        for (int attempt = 0; attempt < 6; attempt++) {
            int[] offset = AcidRainSpawnGate.ringOffset(random, settings.minDistance(), settings.maxDistance());
            int x = center.getBlockX() + offset[0];
            int z = center.getBlockZ() + offset[1];
            if (!world.isChunkLoaded(x >> 4, z >> 4)) {
                continue;
            }
            // The highest block: puddles only form where the rain actually falls.
            Block ground = world.getHighestBlockAt(x, z);
            Material type = ground.getType();
            if (!type.isSolid() || Tag.LEAVES.isTagged(type) || ground.isLiquid()) {
                continue;
            }
            spawnPuddle(ground.getLocation().add(0.5, 1.0, 0.5), settings, settings.durationTicks());
            return;
        }
    }

    private void spawnPuddle(Location at, AcidRainPuddleSettings settings, int durationTicks) {
        World world = at.getWorld();
        if (world == null) {
            return;
        }
        puddles.add(new AcidRainPuddleField.Puddle(world.getName(), at.getX(), at.getY(), at.getZ(),
            settings.radius(), now + durationTicks));
        world.spawn(at, AreaEffectCloud.class, cloud -> {
            cloud.setRadius((float) settings.radius());
            cloud.setRadiusPerTick(0f);
            cloud.setDuration(durationTicks);
            cloud.setWaitTime(0);
            cloud.setParticle(Particle.DUST, ACID_DUST);
            cloud.setColor(ACID);
            cloud.setPersistent(false);
        });
        play(at, "BLOCK_LAVA_EXTINGUISH", 0.4f, 1.8f);
    }

    private void corrode(Player player, double protectionPercent, AcidRainCorrosionSettings settings) {
        double chance = AcidRainCorrosion.pieceChance(protectionPercent);
        boolean worn = false;
        for (EquipmentSlot slot : ARMOR) {
            ItemStack piece = player.getInventory().getItem(slot);
            if (piece == null || piece.getType().isAir() || piece.getType().getMaxDurability() <= 0
                || acidProof.test(piece) || random.nextDouble() >= chance) {
                continue;
            }
            player.damageItemStack(slot, settings.amount());
            worn = true;
        }
        if (worn) {
            player.getWorld().spawnParticle(Particle.DUST, player.getLocation().add(0, 1.0, 0), 6, 0.3, 0.5, 0.3, 0.0,
                ACID_DUST);
        }
    }

    /** The antacid: the storm's effects and the acid the player carries are gone, whatever the settings. */
    void antacid(Player player) {
        stripEffects(player);
        decontaminate.accept(player.getUniqueId());
    }

    /** Removes the effects the acid gave the player, and only those: what a mob, a boss or a potion put there stays. */
    private boolean stripEffects(Player player) {
        UUID id = player.getUniqueId();
        boolean removed = false;
        for (PotionEffectType type : effects.types(id)) {
            List<PotionEffect> all = carried(player, type);
            List<PotionEffect> kept = effects.foreign(id, type, all, PotionEffect::getAmplifier, PotionEffect::getDuration, tick());
            if (kept.size() == all.size()) continue;
            applying = true;
            try {
                player.removePotionEffect(type);
                // From the weakest up, each alone, so the game stacks them again as they were.
                for (PotionEffect other : kept.reversed()) {
                    player.addPotionEffect(new PotionEffect(type, other.getDuration(), other.getAmplifier(), other.isAmbient(),
                        other.hasParticles(), other.hasIcon()));
                }
            } finally {
                applying = false;
            }
            removed = true;
        }
        effects.forget(id);
        return removed;
    }

    private void cleanse(Player player, String message) {
        UUID id = player.getUniqueId();
        boolean removed = stripEffects(player);
        decontaminate.accept(id);
        Long last = lastCleanseMessage.get(id);
        if (removed && (last == null || now - last >= CLEANSE_MESSAGE_COOLDOWN)) {
            lastCleanseMessage.put(id, now);
            ActionBarSlot.show(player, Component.text(message, NamedTextColor.AQUA));
        }
    }

    private boolean vulnerable(Player player) {
        return player.isValid() && !player.isDead() && !immune.test(player)
            && (player.getGameMode() == GameMode.SURVIVAL || player.getGameMode() == GameMode.ADVENTURE);
    }

    private static boolean isAcidMob(LivingEntity entity) {
        return AcidRainMobIdentity.isAcidRainMob(new BukkitAcidRainMobTagStore(entity.getPersistentDataContainer()));
    }

    private static Location groundBelow(Location at) {
        Location probe = at.clone();
        for (int i = 0; i < 6 && probe.getBlock().isPassable() && probe.getBlockY() > at.getWorld().getMinHeight(); i++) {
            probe.subtract(0, 1, 0);
        }
        return probe.getBlock().isPassable() ? at.clone() : probe.getBlock().getLocation().add(0.5, 1.0, 0.5);
    }

    private void play(Location location, String sound, float volume, float pitch) {
        Sound resolved = sounds.apply(sound);
        if (resolved != null && location.getWorld() != null) {
            location.getWorld().playSound(location, resolved, volume, pitch);
        }
    }
}
