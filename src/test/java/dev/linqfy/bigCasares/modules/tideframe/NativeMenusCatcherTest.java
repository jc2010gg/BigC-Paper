package dev.linqfy.bigCasares.modules.tideframe;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Measures how often the click box follows a player with a panel open, replaying the move events of real movement
 * (walking and sprinting speeds, the vanilla jump arc) through the same rule {@link NativeMenus#move} uses.
 */
class NativeMenusCatcherTest {
    private static final double EYES = 1.62;
    private static final double WALK = 4.317 / 20, SPRINT_JUMP = 0.5;

    @Test
    void walkingMovesTheBoxAboutEveryFifthEventInsteadOfEveryOne() {
        Walk walk = new Walk();
        for (int tick = 0; tick < 100; tick++) walk.step(WALK, 0);
        // Before: 100 teleports in these 5 seconds, one per move event.
        assertTrue(walk.moves <= 25, "teleports in 5 s of walking: " + walk.moves);
        assertTrue(walk.moves >= 15, "the box still keeps up: " + walk.moves);
    }

    @Test
    void jumpingInPlaceMovesTheBoxOnceAndNoMore() {
        Walk walk = new Walk();
        for (int jump = 0; jump < 5; jump++) walk.jump(0);
        assertEquals(1, walk.moves);
    }

    @Test
    void sprintJumpingNeverLeavesTheEyesOutsideTheBox() {
        Walk walk = new Walk();
        for (int jump = 0; jump < 10; jump++) walk.jump(SPRINT_JUMP);
        // 40 of 120 events at the time of writing; before, all 120.
        assertTrue(walk.moves <= walk.events / 2, "teleports over 10 sprint jumps: " + walk.moves + " of " + walk.events);
    }

    @Test
    void aBoxInAnotherWorldNeverHolds() {
        var feet = new Location(null, 0, 64, 0);
        World other = (World) Proxy.newProxyInstance(World.class.getClassLoader(), new Class<?>[] {World.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == args[0];
                case "toString" -> "other";
                default -> throw new UnsupportedOperationException(method.getName());
            });
        var elsewhere = new Location(other, 0, 63, 0);
        assertTrue(NativeMenus.catcherHolds(NativeMenus.catcherAt(feet), feet, EYES));
        assertTrue(!NativeMenus.catcherHolds(elsewhere, feet, EYES));
    }

    /** The review case: the box was spawned but could not be shown to its player. It must not stay in the world. */
    @Test
    void aBoxThatCannotBeShownIsRemovedFromTheWorld() {
        Box box = new Box();
        box.showFails = true;
        assertNull(NativeMenus.catcher(box.plugin, box.player, new Location(null, 0.5, 64, 0.5)));
        assertEquals(List.of("spawn", "show", "remove"), box.calls);
    }

    @Test
    void theBoxBelongsToItsPlayerAndIsNeverSaved() {
        Box box = new Box();
        Interaction catcher = NativeMenus.catcher(box.plugin, box.player, new Location(null, 0.5, 64, 0.5));
        assertSame(box.entity, catcher);
        assertEquals(List.of("spawn", "show"), box.calls);
        assertEquals(Map.of("setPersistent", false, "setVisibleByDefault", false, "setResponsive", false,
            "setInteractionWidth", NativeMenus.CATCHER_WIDTH, "setInteractionHeight", NativeMenus.CATCHER_HEIGHT), box.settings);
    }

    @Test
    void aBoxAnotherPluginCancelsOrThatCannotSpawnLeavesNothing() {
        Box cancelled = new Box();
        cancelled.valid = false;
        assertNull(NativeMenus.catcher(cancelled.plugin, cancelled.player, new Location(null, 0, 64, 0)));
        Box refused = new Box();
        refused.spawnFails = true;
        assertNull(NativeMenus.catcher(refused.plugin, refused.player, new Location(null, 0, 64, 0)));
        assertEquals(List.of("spawn"), refused.calls);
    }

    /** A world and a player that record what happens to the click box. */
    private static final class Box {
        final List<String> calls = new ArrayList<>();
        final Map<String, Object> settings = new HashMap<>();
        boolean showFails, spawnFails, valid = true;
        final Interaction entity = proxy(Interaction.class, (proxy, method, args) -> switch (method.getName()) {
            case "isValid" -> valid;
            case "remove" -> {
                calls.add("remove");
                yield null;
            }
            case "equals" -> proxy == args[0];
            case "hashCode" -> 1;
            case "toString" -> "box";
            default -> {
                settings.put(method.getName(), args[0]);
                yield null;
            }
        });
        final Plugin plugin = proxy(Plugin.class, (proxy, method, args) -> switch (method.getName()) {
            case "getLogger" -> Logger.getAnonymousLogger();
            default -> throw new UnsupportedOperationException(method.getName());
        });
        final World world = proxy(World.class, (proxy, method, args) -> {
            if (!method.getName().equals("spawn")) throw new UnsupportedOperationException(method.getName());
            calls.add("spawn");
            if (spawnFails) throw new IllegalStateException("protected region");
            @SuppressWarnings("unchecked")
            Consumer<Interaction> setup = (Consumer<Interaction>) args[2];
            setup.accept(entity);
            return entity;
        });
        final Player player = proxy(Player.class, (proxy, method, args) -> switch (method.getName()) {
            case "getWorld" -> world;
            case "getName" -> "Steve";
            case "showEntity" -> {
                calls.add("show");
                if (showFails) throw new IllegalStateException("tracker unavailable");
                yield null;
            }
            default -> throw new UnsupportedOperationException(method.getName());
        });

        private static <T> T proxy(Class<T> type, InvocationHandler handler) {
            return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, handler));
        }
    }

    /** Replays move events and applies the box rule, checking after each one that the eyes are inside the box. */
    private static final class Walk {
        Location feet = new Location(null, 0.5, 64, 0.5);
        Location box = NativeMenus.catcherAt(feet);
        int moves, events;

        void step(double dx, double dy) {
            feet = feet.clone().add(dx, dy, 0);
            events++;
            if (!NativeMenus.catcherHolds(box, feet, EYES)) {
                box = NativeMenus.catcherAt(feet);
                moves++;
            }
            double half = NativeMenus.CATCHER_WIDTH / 2.0, eyes = feet.getY() + EYES - box.getY();
            assertTrue(Math.abs(feet.getX() - box.getX()) <= half && eyes >= 0 && eyes <= NativeMenus.CATCHER_HEIGHT,
                "eyes outside the box after event " + events);
        }

        /** The vanilla jump: 0.42 up, then gravity 0.08 and drag 0.98 per tick, until back on the ground. */
        void jump(double forward) {
            double ground = feet.getY(), velocity = 0.42;
            do {
                double next = Math.max(ground, feet.getY() + velocity);
                step(forward, next - feet.getY());
                velocity = (velocity - 0.08) * 0.98;
            } while (feet.getY() > ground);
        }
    }
}
