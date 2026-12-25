package dev.linqfy.bigCasares.modules.auctionhouse;

import dev.linqfy.bigCasares.module.runtime.AsyncPersistence;
import dev.linqfy.bigCasares.module.runtime.InventoryCore;
import dev.linqfy.bigCasares.module.runtime.InventoryCustody;
import dev.linqfy.bigCasares.module.runtime.InventoryPayloadLimit;
import dev.linqfy.bigCasares.module.runtime.ItemTransferPolicy;
import dev.linqfy.bigCasares.module.runtime.PlayerDataCheckpoint;
import dev.linqfy.bigCasares.modules.auth.AuthReadiness;
import dev.linqfy.bigCasares.modules.inventorylimit.InventoryLimitModule;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.logging.Level;

/** Player-facing actions of the auction house shared by the command and the menus. */
final class AuctionHouseController {

    private final Plugin plugin;
    private final Server server;
    private final AuctionHouseService<ItemStack> service;
    private final AuctionMenus menus;
    private final NamespacedKey receiptKey;
    private final NamespacedKey listingReceiptKey;
    private final AsyncPersistence persistence;
    private final Executor mainThread;
    private final Set<UUID> inFlight = ConcurrentHashMap.newKeySet();
    private final InventoryCustody custody = inFlight::contains;
    /** How an inventory is written in the records; a parameter because Paper's format needs a running server. */
    private final Function<Player, String> snapshots;
    /** A stack as it is stored, to measure it; a parameter for the same reason. */
    private final Function<ItemStack, byte[]> bytes;
    /** Told when a hand-over that was being saved ends, well or not: a claims screen drawn meanwhile is out of date. */
    private Consumer<Player> claimEnded = this::refreshClaims;
    /** The full-screen panels, when the tideframe-ui module offers them; the chest menus otherwise. */
    private AuctionPanels panels;

    AuctionHouseController(Plugin plugin, Server server, AuctionHouseService<ItemStack> service, AuctionMenus menus) {
        this(plugin, server, service, menus, AsyncPersistence.direct(), Runnable::run);
    }

    AuctionHouseController(Plugin plugin, Server server, AuctionHouseService<ItemStack> service, AuctionMenus menus,
                           AsyncPersistence persistence, Executor mainThread) {
        this(plugin, server, service, menus, persistence, mainThread, AuctionHouseController::inventorySnapshot,
            ItemStack::serializeAsBytes);
    }

    AuctionHouseController(Plugin plugin, Server server, AuctionHouseService<ItemStack> service, AuctionMenus menus,
                           AsyncPersistence persistence, Executor mainThread, Function<Player, String> snapshots,
                           Function<ItemStack, byte[]> bytes) {
        this.bytes = bytes;
        this.snapshots = snapshots;
        this.plugin = plugin;
        this.server = server;
        this.service = service;
        this.menus = menus;
        this.persistence = persistence;
        this.mainThread = mainThread;
        this.receiptKey = new NamespacedKey(plugin, "auction_claim_receipt");
        this.listingReceiptKey = new NamespacedKey(plugin, "auction_listing_receipt");
    }

    InventoryCustody custody() {
        return custody;
    }

    void shutdown() {
        persistence.drain(Duration.ofSeconds(10));
        inFlight.clear();
    }

    AuctionHouseService<ItemStack> service() {
        return service;
    }

    AuctionMenus menus() {
        return menus;
    }

    AuctionPanels panels() {
        return panels;
    }

    void panels(AuctionPanels panels) {
        this.panels = panels;
    }

    void onClaimEnded(Consumer<Player> listener) {
        claimEnded = listener;
    }

    private void refreshClaims(Player player) {
        if (panels != null) panels.claimEnded(player);
        menus.claimEnded(player);
    }

    /** What the player's claim box can do right now. */
    AuctionPanelPage.ClaimState claimState(UUID playerId) {
        return AuctionPanelPage.ClaimState.of(service.claims(playerId).size(), service.hasPendingClaim(playerId),
            inFlight.contains(playerId));
    }

    /** The browse screen: the panel for a Java player with the pack, otherwise the chest menu. */
    void openBrowse(Player player) {
        if (panels == null || !panels.openBrowse(player)) menus.openBrowse(player, 0);
    }

    void openMine(Player player) {
        if (panels == null || !panels.openMine(player)) menus.openMine(player);
    }

    /**
     * The item in the player's hand if it may leave it for a sale, or null after telling them why not. Shared by the
     * market and the live auction, whose lots end up in the same claim box: the login is done, no other operation owns
     * the inventory, and the item can change hands and be stored.
     */
    ItemStack sellableHand(Player player, String emptyHand) {
        if (!AuthReadiness.requireReady(plugin, player, custody)) {
            return null;
        }
        if (inFlight.contains(player.getUniqueId())) {
            player.sendMessage("§eTenés una operación en curso en el mercado.");
            return null;
        }
        ItemStack item = InventoryCore.mainHand(player);
        if (item == null || InventoryCore.isAir(item.getType()) || item.getAmount() <= 0) {
            player.sendMessage(emptyHand);
            return null;
        }
        if (!ItemTransferPolicy.canTrade(item)) {
            player.sendMessage("§cEse ítem no se puede vender ni subastar.");
            return null;
        }
        try {
            InventoryPayloadLimit.requireSize(bytes.apply(item), InventoryPayloadLimit.ITEM_BYTES);
        } catch (IllegalStateException oversized) {
            player.sendMessage("§cEse ítem supera el tamaño permitido.");
            return null;
        }
        return item;
    }

    /** Takes the player's inventory for one operation, seen by every module through {@link #custody}. */
    boolean begin(UUID playerId) {
        return inFlight.add(playerId);
    }

    void end(UUID playerId) {
        inFlight.remove(playerId);
    }

    void sell(Player player, long price) {
        ItemStack item = sellableHand(player, "§cTenés que tener en la mano el item que querés vender.");
        if (item == null) {
            return;
        }
        UUID playerId = player.getUniqueId();
        if (service.pendingListing(playerId).isPresent()) {
            player.sendMessage("§cTenés una publicación pendiente de revisión. Contactá a un administrador.");
            return;
        }
        String before = checkedInventorySnapshot(player);
        if (before == null) {
            return;
        }
        AuctionHouseService.ListingPreparation prepared = service.prepareListing(
            playerId, player.getName(), item, price, before);
        switch (prepared.status()) {
            case LISTED -> {
                if (!inFlight.add(playerId)) {
                    player.sendMessage("§eTenés una operación en curso en el mercado.");
                    return;
                }
                PlayerDataCheckpoint.PendingSave pendingSave;
                try {
                    InventoryCore.setItemInMainHand(player, null);
                    service.recordListingOutcome(prepared.id(), snapshots.apply(player));
                    String receipt = service.pendingListing(playerId).orElseThrow().getValue().receiptId();
                    pendingSave = PlayerDataCheckpoint.prepareSave(player, listingReceiptKey, receipt);
                } catch (RuntimeException failure) {
                    inFlight.remove(playerId);
                    server.getLogger().log(Level.SEVERE,
                        "[AuctionHouse] Listing deposit needs review for " + playerId, failure);
                    player.sendMessage("§cTu publicación quedó pendiente de revisión. Contactá a un administrador.");
                    return;
                }
                PlayerDataCheckpoint.confirmAsync(pendingSave, persistence).whenCompleteAsync((ignored, error) -> {
                    inFlight.remove(playerId);
                    if (error != null) {
                        server.getLogger().log(Level.SEVERE,
                            "[AuctionHouse] Listing deposit needs review for " + playerId, error);
                        if (player.isOnline()) {
                            player.sendMessage("§cTu publicación quedó pendiente de revisión. Contactá a un administrador.");
                        }
                        return;
                    }
                    service.finishListing(prepared.id());
                    if (player.isOnline()) {
                        long tax = service.settings().taxOf(price);
                        player.sendMessage("§aPublicaste §f" + item.getAmount() + "x " + describe(item)
                            + " §apor §f" + AuctionFormat.money(price) + "§a."
                            + (tax > 0 ? " §7(Impuesto al vender: " + AuctionFormat.money(tax) + ")" : ""));
                    }
                }, mainThread);
            }
            case PRICE_TOO_LOW -> player.sendMessage("§cEl precio mínimo es "
                + AuctionFormat.money(service.settings().minPrice()) + ".");
            case PRICE_TOO_HIGH -> player.sendMessage("§cEl precio máximo es "
                + AuctionFormat.money(service.settings().maxPrice()) + ".");
            case TOO_MANY_LISTINGS -> player.sendMessage("§cYa tenés "
                + service.settings().maxListingsPerPlayer() + " publicaciones. Retirá alguna con /ah mis.");
        }
    }

    AuctionHouseService.BuyStatus buy(Player player, long listingId) {
        if (!AuthReadiness.requireReady(plugin, player, custody)) {
            return AuctionHouseService.BuyStatus.BLOCKED;
        }
        if (service.find(listingId).filter(listing -> !ItemTransferPolicy.canTrade(listing.item())).isPresent()) {
            player.sendMessage("§cEse item está reservado para que lo retire su dueño.");
            return AuctionHouseService.BuyStatus.BLOCKED;
        }
        AuctionHouseService.BuyResult<ItemStack> result = service.buy(player.getUniqueId(), listingId);
        AuctionListing<ItemStack> listing = result.listing();
        switch (result.status()) {
            case BOUGHT -> {
                player.sendMessage("§aCompraste §f" + listing.item().getAmount() + "x " + describe(listing.item())
                    + " §apor §f" + AuctionFormat.money(listing.price()) + "§a.");
                claim(player);
                Player seller = server.getPlayer(listing.seller());
                if (seller != null) {
                    long payout = listing.price() - service.settings().taxOf(listing.price());
                    seller.sendMessage("§a" + player.getName() + " compró tu " + describe(listing.item())
                        + ". Recibiste §f" + AuctionFormat.money(payout) + "§a.");
                }
            }
            case NOT_FOUND -> player.sendMessage("§cEsa publicación ya no está disponible.");
            case OWN_LISTING -> player.sendMessage("§cNo podés comprar tu propia publicación.");
            case INSUFFICIENT_FUNDS -> player.sendMessage("§cNo tenés suficiente dinero. Cuesta "
                + AuctionFormat.money(listing.price()) + ".");
            case PAYMENT_PENDING -> player.sendMessage("§cEl pago quedó pendiente de revisión. Contactá a un administrador.");
            case PAYMENT_FAILED -> player.sendMessage("§cNo se pudo completar el pago. Intentá de nuevo.");
        }
        return result.status();
    }

    void cancel(Player player, long listingId) {
        Optional<ItemStack> item = service.cancel(player.getUniqueId(), listingId);
        if (item.isEmpty()) {
            player.sendMessage("§cEsa publicación ya no está disponible.");
            return;
        }
        player.sendMessage("§eRetiraste " + describe(item.get()) + " del mercado.");
        claim(player);
    }

    void claim(Player player) {
        if (!AuthReadiness.requireReady(plugin, player, custody)) {
            return;
        }
        UUID playerId = player.getUniqueId();
        if (inFlight.contains(playerId)) {
            player.sendMessage("§eTenés una operación en curso en el mercado.");
            return;
        }
        if (service.hasPendingClaim(playerId)) {
            player.sendMessage("§cTu entrega quedó pendiente de revisión. Contactá a un administrador.");
            return;
        }
        String before = checkedInventorySnapshot(player);
        if (before == null) {
            return;
        }
        List<ItemStack> items = service.takeClaims(playerId, before);
        if (items.isEmpty()) {
            player.sendMessage("§7No tenés items pendientes para reclamar.");
            return;
        }
        if (!inFlight.add(playerId)) {
            player.sendMessage("§eTenés una operación en curso en el mercado.");
            return;
        }
        List<ItemStack> leftovers = new ArrayList<>();
        PlayerDataCheckpoint.PendingSave pendingSave;
        try {
            for (ItemStack item : items) {
                if (InventoryLimitModule.allowsDelivery(plugin, player, item)) {
                    leftovers.addAll(InventoryCore.addItem(player, item).values());
                } else {
                    leftovers.add(item);
                }
            }
            service.recordClaimOutcome(playerId, snapshots.apply(player), leftovers);
            String receipt = service.pendingClaim(playerId).orElseThrow().receiptId();
            pendingSave = PlayerDataCheckpoint.prepareSave(player, receiptKey, receipt);
        } catch (RuntimeException failure) {
            inFlight.remove(playerId);
            player.sendMessage("§cTu entrega quedó pendiente de revisión. Contactá a un administrador.");
            server.getLogger().log(Level.SEVERE,
                "[AuctionHouse] Item handoff needs review for " + playerId, failure);
            return;
        }
        int delivered = items.size() - leftovers.size();
        int remainingLeftovers = leftovers.size();
        PlayerDataCheckpoint.confirmAsync(pendingSave, persistence).whenCompleteAsync((ignored, error) -> {
            inFlight.remove(playerId);
            Throwable failure = error;
            if (failure == null) {
                try {
                    service.finishClaim(playerId);
                } catch (RuntimeException notClosed) {
                    failure = notClosed;
                }
            }
            if (failure != null) {
                server.getLogger().log(Level.SEVERE,
                    "[AuctionHouse] Item handoff needs review for " + playerId, failure);
            }
            if (!player.isOnline()) {
                return;
            }
            if (failure != null) {
                player.sendMessage("§cTu entrega quedó pendiente de revisión. Contactá a un administrador.");
            } else {
                player.sendMessage(remainingLeftovers == 0
                    ? "§aReclamaste " + delivered + " item(s)."
                    : "§eReclamaste " + delivered + " item(s); " + remainingLeftovers + " siguen pendientes por espacio o límite de inventario.");
            }
            claimEnded.accept(player);
        }, mainThread);
    }

    void recoverClaim(Player player) {
        UUID playerId = player.getUniqueId();
        service.pendingClaim(playerId).ifPresent(receipt -> {
            if (receipt.inventoryAfter() == null) {
                player.sendMessage("§cTenés una entrega pendiente de revisión. Contactá a un administrador.");
                return;
            }
            if (!inFlight.add(playerId)) {
                return;
            }
            PlayerDataCheckpoint.containsAsync(player, receiptKey, receipt.receiptId(), persistence)
                .thenCompose(present -> {
                    if (!Boolean.TRUE.equals(present)) {
                        return CompletableFuture.completedFuture(false);
                    }
                    return PlayerDataCheckpoint.confirmAsync(player, receiptKey, receipt.receiptId(), persistence)
                        .thenApply(ignored -> true);
                })
                .whenCompleteAsync((confirmed, error) -> {
                    inFlight.remove(playerId);
                    boolean finished = false;
                    Throwable failure = error;
                    if (failure == null && Boolean.TRUE.equals(confirmed)) {
                        try {
                            service.finishClaim(playerId);
                            finished = true;
                        } catch (RuntimeException notClosed) {
                            failure = notClosed;
                        }
                    }
                    if (failure != null) {
                        server.getLogger().log(Level.SEVERE,
                            "[AuctionHouse] Could not verify pending claim for " + playerId, failure);
                    }
                    if (player.isOnline()) {
                        player.sendMessage(finished ? "§aSe confirmó tu entrega pendiente del mercado."
                            : "§cTenés una entrega pendiente de revisión. Contactá a un administrador.");
                        claimEnded.accept(player);
                    }
                }, mainThread);
        });
    }

    void recoverListing(Player player) {
        UUID playerId = player.getUniqueId();
        service.pendingListing(playerId).ifPresent(pending -> {
            AuctionListingHold hold = pending.getValue();
            if (hold.inventoryAfter() == null) {
                player.sendMessage("§cTenés una publicación pendiente de revisión. Contactá a un administrador.");
                return;
            }
            if (!inFlight.add(playerId)) {
                return;
            }
            PlayerDataCheckpoint.containsAsync(player, listingReceiptKey, hold.receiptId(), persistence)
                .thenCompose(present -> {
                    if (!Boolean.TRUE.equals(present)) {
                        return CompletableFuture.completedFuture(false);
                    }
                    return PlayerDataCheckpoint.confirmAsync(player, listingReceiptKey, hold.receiptId(), persistence)
                        .thenApply(ignored -> true);
                })
                .whenCompleteAsync((confirmed, error) -> {
                    inFlight.remove(playerId);
                    if (error != null) {
                        server.getLogger().log(Level.SEVERE,
                            "[AuctionHouse] Could not verify listing deposit for " + playerId, error);
                        if (player.isOnline()) {
                            player.sendMessage("§cTenés una publicación pendiente de revisión. Contactá a un administrador.");
                        }
                        return;
                    }
                    if (Boolean.TRUE.equals(confirmed)) {
                        service.finishListing(pending.getKey());
                        if (player.isOnline()) {
                            player.sendMessage("§aSe confirmó tu publicación pendiente en el mercado.");
                        }
                    } else if (player.isOnline()) {
                        player.sendMessage("§cTenés una publicación pendiente de revisión. Contactá a un administrador.");
                    }
                }, mainThread);
        });
    }

    private String checkedInventorySnapshot(Player player) {
        try {
            return snapshots.apply(player);
        } catch (IllegalStateException oversized) {
            player.sendMessage("§cTu inventario supera el tamaño permitido para la transacción.");
            return null;
        }
    }

    private static String inventorySnapshot(Player player) {
        ItemStack[] items = InventoryCore.snapshot(player);
        for (int slot = 0; slot < items.length; slot++) {
            if (items[slot] == null) items[slot] = ItemStack.empty();
        }
        return InventoryPayloadLimit.encode(ItemStack.serializeItemsAsBytes(items), InventoryPayloadLimit.INVENTORY_BYTES);
    }

    static String describe(ItemStack item) {
        if (item.hasItemMeta() && item.getItemMeta().hasDisplayName()) {
            return item.getItemMeta().getDisplayName();
        }
        return item.getType().getKey().getKey().replace('_', ' ');
    }
}
