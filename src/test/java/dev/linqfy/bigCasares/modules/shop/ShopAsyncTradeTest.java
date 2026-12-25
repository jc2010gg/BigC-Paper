package dev.linqfy.bigCasares.modules.shop;

import dev.linqfy.bigCasares.items.CustomItemRegistry;
import dev.linqfy.bigCasares.module.runtime.AsyncPersistence;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.ServicesManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.DataOutputStream;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The trades the panel, the chest menu and Bedrock really run: journalled, with the main thread's callbacks queued so a
 * test can act between two steps, and a player file that only holds a receipt once the player was saved.
 */
class ShopAsyncTradeTest {
    private static final ShopEntry STONE = new ShopEntry("stone", 0, Material.STONE, null, 32, 64.0, 4.0, "Piedra", List.of());

    @TempDir
    Path directory;

    private final TestShopPlayer account = new TestShopPlayer();
    private final ArrayDeque<Runnable> mainThread = new ArrayDeque<>();
    private final List<ShopTransactionResult> results = new ArrayList<>();
    private final Bank bank = new Bank();
    private boolean online = true;
    private boolean mayShop = true;

    @Test
    void aSecondClickWhileTheFirstIsBeingSavedBuysNothing() {
        ShopService shop = shop();
        shop.buyAsync(player(), STONE, results::add);
        assertEquals(100.0, bank.balance, 1e-9, "nothing is charged before the journal is written");
        shop.buyAsync(player(), STONE, results::add);
        assertFalse(results.getFirst().success());
        assertEquals("Tenés una transacción pendiente de entrega o revisión.", results.getFirst().message());

        runMainThread();
        assertTrue(results.getLast().success(), results.getLast().message());
        assertEquals(1, bank.withdrawals);
        assertEquals(36.0, bank.balance, 1e-9);
        assertEquals(32, account.count(Material.STONE));
        assertFalse(shop.hasPending(account.id), "the journal is closed");
    }

    @Test
    void aSaleTakesTheItemsBeforePayingAndPaysOnce() {
        account.storage[4] = plain(Material.STONE, 40);
        ShopService shop = shop();
        shop.sellAsync(player(), STONE, results::add);
        assertEquals(40, account.count(Material.STONE));
        runMainThread();
        assertTrue(results.getFirst().success(), results.getFirst().message());
        assertEquals(8, account.count(Material.STONE));
        assertEquals(104.0, bank.balance, 1e-9);
        assertEquals(8, bank.stoneAtDeposit, "the stone was already taken when Vault was asked to pay");
        assertFalse(shop.hasPending(account.id));
    }

    @Test
    void itemsMovedAwayBeforeTheSaleIsAppliedCancelItUnpaid() {
        account.storage[0] = plain(Material.STONE, 32);
        ShopService shop = shop();
        shop.sellAsync(player(), STONE, results::add);
        account.storage[0] = null;
        runMainThread();
        assertEquals("No tenes suficientes items para vender.", results.getFirst().message());
        assertEquals(100.0, bank.balance, 1e-9);
        assertFalse(shop.hasPending(account.id));
    }

    @Test
    void aRefusedPaymentGivesTheItemsBack() {
        account.storage[0] = plain(Material.STONE, 32);
        bank.refuseDeposits = true;
        ShopService shop = shop();
        shop.sellAsync(player(), STONE, results::add);
        runMainThread();
        assertEquals(1, results.size());
        assertEquals(32, account.count(Material.STONE));
        assertEquals(100.0, bank.balance, 1e-9);
        assertFalse(shop.hasPending(account.id));
    }

    @Test
    void leavingBeforeTheChargeCancelsThePurchase() {
        ShopService shop = shop();
        shop.buyAsync(player(), STONE, results::add);
        online = false;
        runMainThread();
        assertEquals(100.0, bank.balance, 1e-9);
        assertEquals(0, account.count(Material.STONE));
        assertFalse(shop.hasPending(account.id));
    }

    @Test
    void withoutThePermissionNothingStarts() {
        mayShop = false;
        account.storage[0] = plain(Material.STONE, 32);
        ShopService shop = shop();
        shop.buyAsync(player(), STONE, results::add);
        shop.sellAsync(player(), STONE, results::add);
        assertTrue(mainThread.isEmpty());
        assertTrue(results.stream().noneMatch(ShopTransactionResult::success));
        assertEquals(100.0, bank.balance, 1e-9);
    }

    private void runMainThread() {
        for (int steps = 0; !mainThread.isEmpty(); steps++) {
            assertTrue(steps < 100, "the trade never ends");
            mainThread.poll().run();
        }
    }

    private ShopService shop() {
        return new ShopService(new ShopItemResolver(new CustomItemRegistry()), bank, player -> 0, plugin(),
            new ShopTransactionStore(directory.resolve("shop-transactions.yml"), Logger.getAnonymousLogger()),
            AsyncPersistence.direct(), mainThread::add, null, new TextCodec());
    }

    private final Server server = proxy(Server.class, (proxy, method, args) -> switch (method.getName()) {
        case "getWorlds" -> List.of(proxy(World.class, (world, call, none) -> directory.resolve("world").toFile()));
        case "getServicesManager" -> proxy(ServicesManager.class, (services, call, none) -> List.of());
        default -> throw new UnsupportedOperationException(method.getName());
    });

    private Plugin plugin() {
        return proxy(Plugin.class, (proxy, method, args) -> switch (method.getName()) {
            case "getServer" -> server;
            case "getLogger" -> Logger.getAnonymousLogger();
            default -> throw new UnsupportedOperationException(method.getName());
        });
    }

    private Player player() {
        Map<Object, String> receipts = new HashMap<>();
        PersistentDataContainer data = proxy(PersistentDataContainer.class, (proxy, method, args) -> {
            if (!method.getName().equals("set")) throw new UnsupportedOperationException(method.getName());
            receipts.put(args[0], (String) args[2]);
            return null;
        });
        return proxy(Player.class, (proxy, method, args) -> switch (method.getName()) {
            case "hasPermission" -> mayShop;
            case "isOnline" -> online;
            case "getServer" -> server;
            case "getPersistentDataContainer" -> data;
            case "saveData" -> {
                savePlayerFile(receipts);
                yield null;
            }
            case "sendMessage" -> null;
            default -> method.invoke(account.player, args);
        });
    }

    private void savePlayerFile(Map<Object, String> receipts) throws Exception {
        Path file = directory.resolve("world/playerdata").resolve(account.id + ".dat");
        Files.createDirectories(file.getParent());
        try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(Files.newOutputStream(file)))) {
            for (Map.Entry<Object, String> receipt : receipts.entrySet()) {
                out.writeByte(8);
                out.writeUTF(((NamespacedKey) receipt.getKey()).toString());
                out.writeUTF(receipt.getValue());
            }
        }
        assertNotNull(file);
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, handler));
    }

    private static ItemStack plain(Material type, int amount) {
        return new ItemStack(type, amount) {
            @Override
            public boolean hasItemMeta() {
                return false;
            }
        };
    }

    /** Material and amount as text: enough for plain stacks, and readable without a server. */
    private static final class TextCodec implements ShopService.StackCodec {
        @Override
        public String encode(ItemStack[] items) {
            return Arrays.stream(items).map(item -> item == null ? "-" : item.getType().name() + "*" + item.getAmount())
                .collect(Collectors.joining(","));
        }

        @Override
        public ItemStack[] decode(String data) {
            return Arrays.stream(data.split(",")).map(text -> text.equals("-") ? null
                : plain(Material.valueOf(text.substring(0, text.indexOf('*'))),
                    Integer.parseInt(text.substring(text.indexOf('*') + 1)))).toArray(ItemStack[]::new);
        }
    }

    private final class Bank extends ShopEconomyGateway {
        double balance = 100.0;
        int withdrawals;
        int stoneAtDeposit = -1;
        boolean refuseDeposits;

        Bank() {
            super(null, null);
        }

        @Override
        public boolean has(Player player, double amount) {
            return balance >= amount;
        }

        @Override
        public boolean withdraw(Player player, double amount) {
            withdrawals++;
            balance -= amount;
            return true;
        }

        @Override
        public boolean deposit(Player player, double amount) {
            stoneAtDeposit = account.count(Material.STONE);
            if (refuseDeposits) return false;
            balance += amount;
            return true;
        }
    }
}
