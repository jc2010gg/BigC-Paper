package dev.linqfy.bigCasares.modules.auctionhouse;

import dev.linqfy.bigCasares.module.runtime.AsyncPersistence;
import dev.linqfy.bigCasares.module.runtime.InventoryCustody;
import dev.linqfy.bigCasares.module.runtime.InventoryPayloadLimit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.ServicesManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.DataOutputStream;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@code /subastas lote agregar} with the real controllers: the market's gates, and a save that ends on a later tick. */
class LiveAuctionDepositTest {
    private static final UUID ADMIN = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final NamespacedKey DEPOSIT = new NamespacedKey("bigcasares", "live_auction_deposit");

    @TempDir
    Path directory;

    private final ArrayDeque<Runnable> mainThread = new ArrayDeque<>();
    private final List<String> messages = new ArrayList<>();
    private final List<LiveLot<ItemStack>> queued = new ArrayList<>();
    private final Map<Object, String> receipts = new HashMap<>();
    private final MemoryStore store = new MemoryStore();
    private ItemStack hand = plain(Material.DIAMOND_SWORD);
    private boolean receiptReachesTheFile = true;
    private boolean otherModuleOwnsTheInventory;
    private int itemBytes = 100;

    private final AuctionHouseController market = new AuctionHouseController(plugin(), server(), new AuctionHouseService<>(
        AuctionHouseSettings.defaults(), bank(), marketStore(), Clock.systemUTC()), null, AsyncPersistence.direct(),
        mainThread::add, who -> "inventory", item -> new byte[itemBytes]);
    private final LiveAuctionService<ItemStack> service = new LiveAuctionService<>(LiveAuctionSettings.defaults(), bank(), store,
        (player, item, receipt) -> true, Clock.systemUTC(), null);
    private final LiveAuctionController auction = new LiveAuctionController(server(), service, null, market,
        Clock.systemUTC(), ZoneOffset.UTC, DEPOSIT, (player, message) -> { }, AsyncPersistence.direct(), mainThread::add);

    @Test
    void theLotIsQueuedOnceTheSaveEndsAndTheInventoryIsInCustodyMeanwhile() {
        auction.deposit(admin, 500, queued::add);
        assertNull(hand, "it left the hand");
        assertTrue(market.custody().ownsInventory(ADMIN), "no other module may touch the inventory while it is being saved");
        assertTrue(service.queue().isEmpty());
        assertEquals(1, store.saved.deposits().size());

        // A second one while the first is being saved is refused, with its item still in the hand.
        hand = plain(Material.STICK);
        auction.deposit(admin, 500, queued::add);
        assertEquals("§eTenés una operación en curso en el mercado.", messages.getLast());
        assertNotNull(hand);

        runMainThread();
        assertFalse(market.custody().ownsInventory(ADMIN));
        assertEquals(1, queued.size());
        assertEquals(Material.DIAMOND_SWORD, service.queue().getFirst().item().getType());
        assertTrue(store.saved.deposits().isEmpty());
    }

    /** The review case: the same gates as {@code /ah vender}. */
    @Test
    void whatTheMarketRefusesIsRefusedHereToo() {
        otherModuleOwnsTheInventory = true;
        refused("§cEsperá a que tu inventario vuelva a estar disponible.");
        otherModuleOwnsTheInventory = false;

        market.begin(ADMIN);
        refused("§eTenés una operación en curso en el mercado.");
        market.end(ADMIN);

        itemBytes = InventoryPayloadLimit.ITEM_BYTES + 1;
        refused("§cEse ítem supera el tamaño permitido.");
        itemBytes = 100;

        hand = temporaryKit();
        refused("§cEse ítem no se puede vender ni subastar.");

        hand = null;
        auction.deposit(admin, 500, queued::add);
        assertEquals("§cTené en la mano el ítem que querés subastar.", messages.getLast());
        assertTrue(store.saved.deposits().isEmpty());
    }

    private void refused(String reason) {
        ItemStack before = hand;
        auction.deposit(admin, 500, queued::add);
        assertEquals(reason, messages.getLast());
        assertEquals(before, hand, "nothing left the hand");
        assertTrue(mainThread.isEmpty() && service.deposits().isEmpty());
    }

    @Test
    void aLotThatCannotBeSavedNeverLeavesTheHand() {
        store.fail = true;
        auction.deposit(admin, 500, queued::add);
        assertNotNull(hand);
        assertEquals("§cNo se pudo guardar el lote; el ítem sigue en tu mano.", messages.getLast());
        assertFalse(market.custody().ownsInventory(ADMIN));
    }

    @Test
    void aSaveWithoutTheReceiptLeavesTheDepositForTheNextJoin() {
        receiptReachesTheFile = false;
        auction.deposit(admin, 500, queued::add);
        runMainThread();
        assertTrue(queued.isEmpty() && service.queue().isEmpty());
        assertEquals(1, service.deposits().size());
        assertEquals("§eEl lote quedó pendiente: se confirma solo cuando vuelvas a entrar al servidor.", messages.getLast());
        assertFalse(market.custody().ownsInventory(ADMIN));

        // Back in: the file has no receipt, so it still has the item and the lot is dropped.
        auction.recoverDeposits(admin);
        auction.recoverDeposits(admin); // a second join before the answer asks only once
        assertEquals(1, mainThread.size());
        runMainThread();
        assertTrue(service.deposits().isEmpty() && service.queue().isEmpty());
        assertTrue(messages.getLast().contains("sigue siendo tuyo"));
    }

    @Test
    void aDepositConfirmedByTheFileIsQueuedOnTheNextJoin() {
        auction.deposit(admin, 500, queued::add);
        mainThread.clear(); // the server stopped before the answer
        auction.recoverDeposits(admin);
        assertTrue(service.queue().isEmpty(), "the file is read in the background");
        runMainThread();
        assertEquals(1, service.queue().size());
        assertTrue(messages.getLast().contains("Se confirmó tu lote"));
    }

    private void runMainThread() {
        while (!mainThread.isEmpty()) mainThread.poll().run();
    }

    // ---------------------------------------------------------------- doubles

    private final PlayerInventory inventory = proxy(PlayerInventory.class, (proxy, method, args) -> switch (method.getName()) {
        case "getItemInMainHand" -> hand;
        case "setItemInMainHand" -> {
            hand = (ItemStack) args[0];
            yield null;
        }
        default -> throw new UnsupportedOperationException(method.getName());
    });
    private final PersistentDataContainer data = proxy(PersistentDataContainer.class, (proxy, method, args) -> {
        receipts.put(args[0], (String) args[2]);
        return null;
    });
    private final Player admin = proxy(Player.class, (proxy, method, args) -> switch (method.getName()) {
        case "getUniqueId" -> ADMIN;
        case "getName" -> "Admin";
        case "isOnline" -> true;
        case "getInventory" -> inventory;
        case "getServer" -> server();
        case "getPersistentDataContainer" -> data;
        case "sendMessage" -> {
            messages.add((String) args[0]);
            yield null;
        }
        case "saveData" -> {
            savePlayerFile();
            yield null;
        }
        default -> throw new UnsupportedOperationException(method.getName());
    });

    private void savePlayerFile() throws Exception {
        Path file = directory.resolve("world/playerdata").resolve(ADMIN + ".dat");
        Files.createDirectories(file.getParent());
        try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(Files.newOutputStream(file)))) {
            if (!receiptReachesTheFile) return;
            for (Map.Entry<Object, String> receipt : receipts.entrySet()) {
                out.writeByte(8);
                out.writeUTF(receipt.getKey().toString());
                out.writeUTF(receipt.getValue());
            }
        }
    }

    private Server server() {
        InventoryCustody other = id -> otherModuleOwnsTheInventory;
        return proxy(Server.class, (proxy, method, args) -> switch (method.getName()) {
            case "getLogger" -> Logger.getAnonymousLogger();
            case "getServicesManager" -> proxy(ServicesManager.class, (services, call, none) -> List.of(
                new RegisteredServiceProvider<>(InventoryCustody.class, other, ServicePriority.Normal, plugin())));
            case "getWorlds" -> List.of(proxy(World.class, (world, call, none) -> directory.resolve("world").toFile()));
            default -> throw new UnsupportedOperationException(method.getName());
        });
    }

    private Plugin plugin() {
        return proxy(Plugin.class, (proxy, method, args) -> switch (method.getName()) {
            case "getServer" -> server();
            case "getName" -> "BigCasares";
            case "namespace" -> "bigcasares";
            default -> throw new UnsupportedOperationException(method.getName());
        });
    }

    private static AuctionBank bank() {
        return proxy(AuctionBank.class, (proxy, method, args) -> {
            throw new UnsupportedOperationException("a deposit moves no money");
        });
    }

    private static AuctionStore<ItemStack> marketStore() {
        return new AuctionStore<>() {
            @Override
            public AuctionSnapshot<ItemStack> load() {
                return AuctionSnapshot.empty();
            }

            @Override
            public void save(AuctionSnapshot<ItemStack> snapshot) {
            }
        };
    }

    private static ItemStack plain(Material type) {
        return new ItemStack(type) {
            @Override
            public boolean hasItemMeta() {
                return false;
            }
        };
    }

    private static ItemStack temporaryKit() {
        NamespacedKey mark = new NamespacedKey("bigcasares", "temporary_kit");
        PersistentDataContainer tags = proxy(PersistentDataContainer.class, (proxy, method, args) -> switch (method.getName()) {
            case "has" -> mark.equals(args[0]);
            case "get" -> null;
            default -> throw new UnsupportedOperationException(method.getName());
        });
        ItemMeta meta = proxy(ItemMeta.class, (proxy, method, args) -> {
            if (!method.getName().equals("getPersistentDataContainer")) throw new UnsupportedOperationException(method.getName());
            return tags;
        });
        return new ItemStack(Material.IRON_SWORD) {
            @Override
            public boolean hasItemMeta() {
                return true;
            }

            @Override
            public ItemMeta getItemMeta() {
                return meta;
            }
        };
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, handler));
    }

    private static final class MemoryStore implements LiveAuctionStore<ItemStack> {
        Snapshot<ItemStack> saved = Snapshot.empty();
        boolean fail;

        @Override
        public Snapshot<ItemStack> load() {
            return saved;
        }

        @Override
        public void save(Snapshot<ItemStack> snapshot) {
            if (fail) throw new IllegalStateException("disk full");
            saved = snapshot;
        }
    }
}
