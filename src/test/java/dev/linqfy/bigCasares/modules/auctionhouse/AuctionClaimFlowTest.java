package dev.linqfy.bigCasares.modules.auctionhouse;

import dev.linqfy.bigCasares.module.runtime.AsyncPersistence;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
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
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * "Reclamar todo" with the real controller and service. The save's callback waits in a queue, as it waits for the next
 * tick in game, so what a screen drawn right after the click would show can be checked.
 */
class AuctionClaimFlowTest {
    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-000000000001");

    @TempDir
    Path directory;

    private final ArrayDeque<Runnable> mainThread = new ArrayDeque<>();
    private final List<ItemStack> received = new ArrayList<>();
    private final List<String> messages = new ArrayList<>();
    private final List<AuctionPanelPage.ClaimState> redrawnWith = new ArrayList<>();
    private final MemoryStore store = new MemoryStore();
    private boolean receiptReachesTheFile = true;
    private boolean online = true;

    /** The review case: the click draws "delivering", and the screen is drawn again once the save ends. */
    @Test
    void theClaimsScreenIsDrawnAgainWhenTheHandOverIsSaved() {
        AuctionHouseController controller = controllerWithOneClaim();
        assertEquals(AuctionPanelPage.ClaimState.READY, controller.claimState(PLAYER));
        controller.claim(player);
        assertEquals(1, received.size());
        assertEquals(AuctionPanelPage.ClaimState.DELIVERING, controller.claimState(PLAYER), "what the click's redraw sees");
        assertTrue(redrawnWith.isEmpty());

        mainThread.poll().run();
        assertEquals(List.of(AuctionPanelPage.ClaimState.EMPTY), redrawnWith);
        assertEquals("§aReclamaste 1 item(s).", messages.getLast());
    }

    @Test
    void aHandOverThatCannotBeConfirmedIsDrawnAsUnderReview() {
        receiptReachesTheFile = false;
        AuctionHouseController controller = controllerWithOneClaim();
        controller.claim(player);
        mainThread.poll().run();
        assertEquals(List.of(AuctionPanelPage.ClaimState.REVIEW), redrawnWith);
        assertEquals("§cTu entrega quedó pendiente de revisión. Contactá a un administrador.", messages.getLast());
    }

    /** Closing the hand-over failed on disk: it used to end in silence, with the button waiting for ever. */
    @Test
    void aHandOverThatCannotBeClosedIsAlsoDrawnAndSaid() {
        AuctionHouseController controller = controllerWithOneClaim();
        controller.claim(player);
        store.fail = true;
        mainThread.poll().run();
        assertEquals(List.of(AuctionPanelPage.ClaimState.REVIEW), redrawnWith);
        assertEquals("§cTu entrega quedó pendiente de revisión. Contactá a un administrador.", messages.getLast());
    }

    /** The claims tab opened while a hand-over from before a restart is being checked: it is drawn again however it ends. */
    @Test
    void aRecoveredHandOverIsDrawnAgainWhetherItIsConfirmedOrNot() {
        AuctionHouseController controller = controllerWithOneClaim();
        controller.claim(player);
        mainThread.clear(); // the server stopped before the answer
        AuctionHouseController restarted = controllerFromDisk();
        restarted.recoverClaim(player);
        assertEquals(AuctionPanelPage.ClaimState.DELIVERING, restarted.claimState(PLAYER));
        mainThread.poll().run();
        assertEquals(List.of(AuctionPanelPage.ClaimState.EMPTY), redrawnWith);

        redrawnWith.clear();
        receiptReachesTheFile = false;
        controller = controllerWithOneClaim();
        controller.claim(player);
        mainThread.clear();
        restarted = controllerFromDisk();
        restarted.recoverClaim(player);
        mainThread.poll().run();
        assertEquals(List.of(AuctionPanelPage.ClaimState.REVIEW), redrawnWith, "no longer \"Guardando tu entrega\"");
    }

    @Test
    void aPlayerWhoLeftIsNeitherMessagedNorRedrawn() {
        AuctionHouseController controller = controllerWithOneClaim();
        controller.claim(player);
        messages.clear();
        online = false;
        mainThread.poll().run();
        assertTrue(messages.isEmpty() && redrawnWith.isEmpty());
        assertEquals(AuctionPanelPage.ClaimState.EMPTY, controller.claimState(PLAYER));
    }

    private AuctionHouseController controllerWithOneClaim() {
        service().addClaims(PLAYER, List.of(new ItemStack(Material.STONE, 3)));
        return controllerFromDisk();
    }

    private AuctionHouseService<ItemStack> service() {
        return new AuctionHouseService<>(
            new AuctionHouseSettings(1, 1_000_000, 0, 5, Duration.ofHours(48)), bank, store, Clock.systemUTC());
    }

    private AuctionHouseController controllerFromDisk() {
        AuctionHouseService<ItemStack> service = service();
        AuctionHouseController controller = new AuctionHouseController(plugin, server, service, null,
            AsyncPersistence.direct(), mainThread::add, who -> "inventory", item -> new byte[0]);
        controller.onClaimEnded(who -> redrawnWith.add(controller.claimState(who.getUniqueId())));
        return controller;
    }

    private final AuctionBank bank = proxy(AuctionBank.class, (proxy, method, args) -> {
        throw new UnsupportedOperationException("claiming moves no money");
    });
    private final Server server = proxy(Server.class, (proxy, method, args) -> switch (method.getName()) {
        case "getLogger" -> Logger.getAnonymousLogger();
        case "getServicesManager" -> proxy(ServicesManager.class, (services, call, none) -> List.of());
        case "getWorlds" -> List.of(proxy(World.class, (world, call, none) -> directory.resolve("world").toFile()));
        default -> throw new UnsupportedOperationException(method.getName());
    });
    private final Plugin plugin = proxy(Plugin.class, (proxy, method, args) -> switch (method.getName()) {
        case "getServer" -> server;
        case "getName" -> "BigCasares";
        case "namespace" -> "bigcasares";
        default -> throw new UnsupportedOperationException(method.getName());
    });
    private final Map<Object, String> receipts = new HashMap<>();
    private final PersistentDataContainer data = proxy(PersistentDataContainer.class, (proxy, method, args) -> {
        receipts.put(args[0], (String) args[2]);
        return null;
    });
    private final PlayerInventory inventory = proxy(PlayerInventory.class, (proxy, method, args) -> {
        if (!method.getName().equals("addItem")) throw new UnsupportedOperationException(method.getName());
        received.addAll(List.of((ItemStack[]) args[0]));
        return new HashMap<>();
    });
    private final Player player = proxy(Player.class, (proxy, method, args) -> switch (method.getName()) {
        case "getUniqueId" -> PLAYER;
        case "getName" -> "Ana";
        case "isOnline" -> online;
        case "getServer" -> server;
        case "getInventory" -> inventory;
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
        Path file = directory.resolve("world/playerdata").resolve(PLAYER + ".dat");
        Files.createDirectories(file.getParent());
        try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(Files.newOutputStream(file)))) {
            if (!receiptReachesTheFile) return;
            for (Map.Entry<Object, String> receipt : receipts.entrySet()) {
                out.writeByte(8);
                out.writeUTF(((NamespacedKey) receipt.getKey()).toString());
                out.writeUTF(receipt.getValue());
            }
        }
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, handler));
    }

    private static final class MemoryStore implements AuctionStore<ItemStack> {
        AuctionSnapshot<ItemStack> saved = AuctionSnapshot.empty();
        boolean fail;

        @Override
        public AuctionSnapshot<ItemStack> load() {
            return saved;
        }

        @Override
        public void save(AuctionSnapshot<ItemStack> snapshot) {
            if (fail) throw new IllegalStateException("disk full");
            saved = snapshot;
        }
    }
}
