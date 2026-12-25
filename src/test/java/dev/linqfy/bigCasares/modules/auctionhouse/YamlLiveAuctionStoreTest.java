package dev.linqfy.bigCasares.modules.auctionhouse;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.UnsafeValues;
import org.bukkit.inventory.ItemFactory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class YamlLiveAuctionStoreTest {
    @Test
    void noFileIsAnEmptyQueue(@TempDir Path dir) {
        var snapshot = new YamlLiveAuctionStore(dir.resolve("live.yml")).load();
        assertTrue(snapshot.queue().isEmpty());
        assertTrue(snapshot.reviews().isEmpty());
        assertEquals(1, snapshot.nextId());
    }

    @Test
    void aLotThatCannotBeReadStopsTheLoadInsteadOfBeingErasedByTheNextSave(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("live.yml");
        for (String queue : new String[] {
            "queue:\n- id: 3\n  base: 100\n  added-by: 00000000-0000-0000-0000-00000000000a\n", "queue:\n- suelto\n", "queue: hola\n"}) {
            Files.writeString(file, "next-id: 7\n" + queue);
            assertThrows(IllegalStateException.class, () -> new YamlLiveAuctionStore(file).load(), queue);
            assertEquals("next-id: 7\n" + queue, Files.readString(file));
        }
    }

    /** The whole state with real item stacks, through the real file. */
    @Test
    void theStateSurvivesTheFileWithItsItems(@TempDir Path dir) throws Exception {
        withServer(() -> {
            UUID admin = UUID.fromString("00000000-0000-0000-0000-00000000000a");
            UUID ana = UUID.fromString("00000000-0000-0000-0000-000000000001");
            var first = new LiveLot<>(3, new ItemStack(Material.DIAMOND_SWORD, 1), 100, admin, "Admin");
            var second = new LiveLot<>(4, new ItemStack(Material.STONE, 48), 1_000_000_000L, admin, "Admin");
            var sold = new LiveLot<>(5, new ItemStack(Material.GOLDEN_APPLE, 3), 50, admin, "Admin");
            var snapshot = new LiveAuctionStore.Snapshot<>(9, List.of(second, first),
                List.of(new LiveReview<>(sold, ana, "Ana", 700, "receipt-1", LiveReview.Phase.DELIVERING)),
                List.of(new LiveAuctionStore.Deposit<>(new LiveLot<>(6, new ItemStack(Material.STICK), 10, admin, "Admin"), "receipt-2")));
            YamlLiveAuctionStore store = new YamlLiveAuctionStore(dir.resolve("data").resolve("live.yml"));
            store.save(snapshot);
            var loaded = store.load();
            assertEquals(snapshot.queue(), loaded.queue(), "the same lots, in the same order");
            assertEquals(snapshot.reviews(), loaded.reviews());
            assertEquals(snapshot.deposits(), loaded.deposits());
            assertEquals(9, loaded.nextId());
        });
    }

    private static void withServer(Runnable check) throws Exception {
        ItemFactory items = proxy(ItemFactory.class, (proxy, method, args) ->
            method.getName().equals("equals") ? args.length == 1 ? proxy == args[0] : args[0] == args[1] : null);
        @SuppressWarnings("deprecation")
        UnsafeValues unsafe = proxy(UnsafeValues.class, (proxy, method, args) -> switch (method.getName()) {
            case "getDataVersion" -> 4_000;
            case "getMaterial" -> Material.valueOf((String) args[0]);
            default -> throw new UnsupportedOperationException(method.getName());
        });
        Server server = proxy(Server.class, (proxy, method, args) -> switch (method.getName()) {
            case "getItemFactory" -> items;
            case "getUnsafe" -> unsafe;
            case "getLogger" -> Logger.getAnonymousLogger();
            default -> throw new UnsupportedOperationException(method.getName());
        });
        Field field = Bukkit.class.getDeclaredField("server");
        field.setAccessible(true);
        Object previous = field.get(null);
        field.set(null, server);
        try {
            check.run();
        } finally {
            field.set(null, previous);
        }
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, handler));
    }

    @Test
    void anUnreadableSaleUnderReviewStopsTheLoad(@TempDir Path dir) throws Exception {
        // A sale under review holds money or an item: it must never be dropped silently.
        Path file = dir.resolve("live.yml");
        Files.writeString(file, "reviews:\n  receipt-1:\n    bidder: not-a-uuid\n    phase: CHARGING\n");
        YamlLiveAuctionStore store = new YamlLiveAuctionStore(file);
        assertThrows(RuntimeException.class, store::load);
    }

    @Test
    void aBrokenFileStopsTheLoadInsteadOfBeingOverwritten(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("live.yml");
        Files.writeString(file, "queue: [\n");
        assertThrows(IllegalStateException.class, () -> new YamlLiveAuctionStore(file).load());
    }
}
