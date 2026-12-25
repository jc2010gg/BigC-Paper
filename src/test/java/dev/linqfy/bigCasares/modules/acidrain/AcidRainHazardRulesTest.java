package dev.linqfy.bigCasares.modules.acidrain;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.ThrownPotion;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The real hazards with doubles for the world: who they hurt, where water washes and what each switch turns off. */
class AcidRainHazardRulesTest {
    private static final UUID ANA = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final NamespacedKey FLASK = new NamespacedKey("bigcasares", AcidRainHazards.FLASK_KEY);

    private final YamlConfiguration yaml = new YamlConfiguration();
    private AcidRainSettings settings;
    private final List<UUID> washed = new ArrayList<>();
    private double hurt;
    private int armourLooks;
    private boolean inWater;
    private boolean bypass;
    private String worldName = "world";

    private final World world = proxy(World.class, (proxy, method, args) -> switch (method.getName()) {
        case "getName" -> worldName;
        case "spawn", "spawnParticle", "playSound" -> null;
        case "getLivingEntities" -> List.of(player());
        case "hashCode" -> 7;
        case "equals" -> proxy == args[0];
        default -> throw new UnsupportedOperationException(method.getName());
    });
    private final Player ana = proxy(Player.class, (proxy, method, args) -> switch (method.getName()) {
        case "getUniqueId" -> ANA;
        case "isValid" -> true;
        case "isDead" -> false;
        case "getGameMode" -> GameMode.SURVIVAL;
        case "hasPermission" -> bypass;
        case "isInWater" -> inWater;
        case "getWorld" -> world;
        case "getLocation" -> new Location(world, 0.5, 64, 0.5);
        case "getPersistentDataContainer" -> proxy(PersistentDataContainer.class, (data, call, none) ->
            call.getReturnType() == boolean.class ? (Object) false : null);
        case "getInventory" -> proxy(PlayerInventory.class, (inventory, call, slot) -> {
            armourLooks++;
            return null;
        });
        case "damage" -> {
            hurt += (double) args[0];
            yield null;
        }
        case "hashCode" -> 1;
        case "equals" -> proxy == args[0];
        default -> throw new UnsupportedOperationException(method.getName());
    });
    private final Plugin plugin = proxy(Plugin.class, (proxy, method, args) -> proxy(Server.class,
        (server, call, none) -> List.of(ana)));

    private Player player() {
        return ana;
    }

    private AcidRainHazards hazards() {
        // Potion effects need the game's registry; how they are told apart is checked in AcidRainEffectMarksTest.
        yaml.set("acid-rain.hazards.puddles.slowness-ticks", 0);
        yaml.set("acid-rain.hazards.flask.poison-ticks", 0);
        settings = AcidRainSettingsLoader.load(yaml).settings();
        AcidRainHazards hazards = new AcidRainHazards(plugin, () -> settings, player ->
            new AcidRainExposureSnapshot(ANA.toString(), worldName, true, false, bypass, 0), name -> null, washed::add);
        hazards.immune(AcidRainRuntime::bypasses);
        return hazards;
    }

    /** The review case: water anywhere, at any time, washed players and took their potion effects. */
    @Test
    void waterOnlyWashesWhereItIsRainingAcid() {
        AcidRainHazards hazards = hazards();
        inWater = true;
        hazards.tick(10, null);
        hazards.tick(10, storm(AcidRainState.INACTIVE));
        hazards.tick(10, storm(AcidRainState.WARNING));
        worldName = "world_nether";
        hazards.tick(10, storm(AcidRainState.ACTIVE));
        assertTrue(washed.isEmpty());

        worldName = "world";
        hazards.tick(10, storm(AcidRainState.ACTIVE));
        assertEquals(List.of(ANA), washed);
    }

    @Test
    void theBypassCoversPuddlesFlasksCorrosionAndSpit() {
        AcidRainHazards hazards = hazards();
        hazards.puddleAt(new Location(world, 0.5, 64, 0.5));
        bypass = true;
        hazards.tick(10, storm(AcidRainState.ACTIVE));
        hazards.corrodeByHit(ana);
        assertTrue(hazards.onFlaskSplash(flask(), List.of(), (who, intensity) -> { }));
        assertFalse(hazards.canHurt(ana));
        assertEquals(0, hurt);
        assertEquals(0, armourLooks);

        bypass = false;
        assertTrue(hazards.canHurt(ana));
        hazards.tick(10, storm(AcidRainState.ACTIVE));
        assertEquals(1.0, hurt, 1e-9, "the puddle");
        assertTrue(hazards.onFlaskSplash(flask(), List.of(), (who, intensity) -> { }));
        assertEquals(5.0, hurt, 1e-9, "and the flask");
        hazards.corrodeByHit(ana);
        assertEquals(4, armourLooks, "one look per armour slot");
    }

    @Test
    void eachSwitchTurnsItsHazardOffCompletely() {
        AcidRainHazards before = hazards();
        before.puddleAt(new Location(world, 0.5, 64, 0.5));
        yaml.set("acid-rain.hazards.puddles.enabled", false);
        yaml.set("acid-rain.hazards.flask.enabled", false);
        yaml.set("acid-rain.hazards.armor-corrosion.enabled", false);
        settings = AcidRainSettingsLoader.load(yaml).settings(); // a reload: the puddle is still on the ground
        before.tick(10, storm(AcidRainState.ACTIVE));
        List<Double> intensities = new ArrayList<>();
        assertTrue(before.onFlaskSplash(flask(), List.<LivingEntity>of(ana), (who, intensity) -> intensities.add(intensity)));
        before.corrodeByHit(ana);
        assertEquals(0, hurt);
        assertEquals(0, armourLooks);
        assertEquals(List.of(0.0), intensities, "and the flask gives no potion effect either");
    }

    /** {@code isCancelled()} is true for the game's own click on the air, so the bottle asks about the item instead. */
    @Test
    void aBottleIsOnlyRefusedWhenUsingTheItemWasCancelled() {
        ItemStack bottle = new ItemStack(Material.GLASS_BOTTLE);
        var air = new PlayerInteractEvent(ana, Action.RIGHT_CLICK_AIR, bottle, null, BlockFace.SELF, EquipmentSlot.HAND);
        assertTrue(air.isCancelled(), "the game's click on the air");
        assertFalse(AcidRainHazardListener.refused(air));
        air.setCancelled(true);
        assertTrue(AcidRainHazardListener.refused(air), "a protection said no");
    }

    private ThrownPotion flask() {
        PersistentDataContainer tags = proxy(PersistentDataContainer.class, (proxy, method, args) -> FLASK.equals(args[0]));
        ItemMeta meta = proxy(ItemMeta.class, (proxy, method, args) -> tags);
        ItemStack item = new ItemStack(Material.SPLASH_POTION) {
            @Override
            public boolean hasItemMeta() {
                return true;
            }

            @Override
            public ItemMeta getItemMeta() {
                return meta;
            }
        };
        return proxy(ThrownPotion.class, (proxy, method, args) -> switch (method.getName()) {
            case "getItem" -> item;
            case "getLocation" -> new Location(world, 0.5, 65, 0.5) {
                @Override
                public Location clone() {
                    return this;
                }

                @Override
                public org.bukkit.block.Block getBlock() {
                    return proxy(org.bukkit.block.Block.class, (block, call, none) ->
                        call.getName().equals("getLocation") ? new Location(world, 0, 63, 0) : (Object) false);
                }
            };
            case "getShooter" -> null;
            default -> throw new UnsupportedOperationException(method.getName());
        });
    }

    private static AcidRainSnapshot storm(AcidRainState state) {
        Instant start = Instant.parse("2026-12-22T12:00:00Z");
        return new AcidRainSnapshot(state, AcidRainLevel.ACID, start, start.plusSeconds(300), 300, 300,
            new AcidRainWorldSettings(Set.of("world"), Set.of()));
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, handler));
    }
}
