package dev.linqfy.bigCasares.modules.auctionhouse;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The claim box keeps the receipt of a live auction's delivery in the same write as the item. */
class AuctionDeliveryReceiptTest {
    private static final UUID ANA = UUID.fromString("00000000-0000-0000-0000-000000000001");

    @Test
    void theSameReceiptIsDeliveredOnceEvenAfterARestart() {
        Store store = new Store();
        var market = market(store);
        assertTrue(market.deliver(ANA, "espada", "r1"));
        assertFalse(market.deliver(ANA, "espada", "r1"));
        assertEquals(List.of("espada"), market.claims(ANA));
        assertEquals(Set.of("r1"), store.saved.deliveries(), "written with the item");

        var restarted = market(store);
        assertTrue(restarted.delivered("r1"));
        assertFalse(restarted.deliver(ANA, "espada", "r1"));
        assertEquals(List.of("espada"), restarted.claims(ANA));

        // Once the auction has no such sale under review, the mark goes with the next write.
        restarted.retainDeliveries(Set.of());
        restarted.addClaims(ANA, List.of("pico"));
        assertTrue(store.saved.deliveries().isEmpty());
    }

    @Test
    void aDeliveryThatCannotBeSavedLeavesNoReceipt() {
        Store store = new Store();
        var market = market(store);
        store.fail = true;
        assertThrows(IllegalStateException.class, () -> market.deliver(ANA, "espada", "r1"));
        assertFalse(market.delivered("r1"));
        assertTrue(market.claims(ANA).isEmpty());
    }

    @Test
    void theFileKeepsTheReceiptsAndRefusesADamagedList(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("data").resolve("auction-house.yml");
        var store = new YamlAuctionStore(file, Logger.getAnonymousLogger());
        store.saveListing(AuctionSnapshot.<org.bukkit.inventory.ItemStack>empty().withDeliveries(Set.of("r1", "r2")));
        assertEquals(Set.of("r1", "r2"), store.load().deliveries());
        store.saveListing(AuctionSnapshot.empty());
        assertFalse(YamlConfiguration.loadConfiguration(file.toFile()).contains("live-deliveries"), "nothing to keep, nothing written");
        Files.writeString(file, "live-deliveries: hola\n");
        assertThrows(IllegalStateException.class, store::load);
    }

    private static AuctionHouseService<String> market(Store store) {
        return new AuctionHouseService<>(AuctionHouseSettings.defaults(), new AuctionBank() {
            @Override
            public long balance(UUID player) {
                return 0;
            }

            @Override
            public boolean withdraw(UUID player, long amount) {
                return false;
            }

            @Override
            public boolean deposit(UUID player, long amount) {
                return false;
            }
        }, store, Clock.systemUTC());
    }

    private static final class Store implements AuctionStore<String> {
        AuctionSnapshot<String> saved = AuctionSnapshot.empty();
        boolean fail;

        @Override
        public AuctionSnapshot<String> load() {
            return saved;
        }

        @Override
        public void save(AuctionSnapshot<String> snapshot) {
            if (fail) throw new IllegalStateException("disk full");
            saved = snapshot;
        }
    }
}
