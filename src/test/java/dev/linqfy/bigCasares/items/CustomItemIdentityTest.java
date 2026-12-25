package dev.linqfy.bigCasares.items;

import dev.linqfy.bigCasares.items.catalog.CustomItemCatalog;
import dev.linqfy.bigCasares.items.catalog.CustomItemDefinition;
import dev.linqfy.bigCasares.items.catalog.ItemAppearanceDefinition;
import dev.linqfy.bigCasares.items.catalog.ItemDisplayDefinition;
import dev.linqfy.bigCasares.modules.shop.ShopEntry;
import dev.linqfy.bigCasares.modules.shop.ShopItemResolver;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What the shop takes for a vanilla product, with the real registry reading the tags stored on each stack. */
class CustomItemIdentityTest {
    private static final ShopEntry STICK = new ShopEntry("stick", 0, Material.STICK, null, 1, 1, 1, "Palo", List.of());
    private static final NamespacedKey ITEM_ID = new NamespacedKey("bigcasares", "item_id");

    private boolean customModelData;
    private final CustomItemRegistry registry = new CustomItemRegistry();
    private final ShopItemResolver shop = new ShopItemResolver(registry);

    CustomItemIdentityTest() {
        registry.installCatalog(new CustomItemCatalog(Map.of("magic_wand", definition("magic_wand"))));
    }

    /** The review case: the item was removed from the catalog, and its old stacks still carry its id. */
    @Test
    void anItemRetiredFromTheCatalogIsNeverSoldAsTheVanillaItem() {
        ItemStack retired = tagged(Map.of(ITEM_ID, "Old_Wand"), null);
        assertEquals(Optional.empty(), registry.resolveItemId(retired), "the active catalog no longer knows it");
        assertEquals(Optional.of("old_wand"), registry.customIdentity(retired));
        assertFalse(shop.matches(retired, STICK));
    }

    @Test
    void aRegisteredItemKeepsItsIdentityAndIsNotTheVanillaItem() {
        ItemStack wand = tagged(Map.of(ITEM_ID, "magic_wand"), null);
        assertEquals(registry.resolveItemId(wand), registry.customIdentity(wand));
        assertFalse(shop.matches(wand, STICK));
        assertTrue(shop.matches(wand, new ShopEntry("wand", 0, null, "magic_wand", 1, 1, 1, "Varita", List.of())));
    }

    @Test
    void itemsOfOtherModulesAndStacksWithTheirOwnModelAreNotVanillaEither() {
        assertFalse(shop.matches(tagged(Map.of(new NamespacedKey("bigcasares", "content_id"), "bigcasares:rod"), null), STICK));
        assertFalse(shop.matches(tagged(Map.of(new NamespacedKey("bigcasares", "legacy_item_id"), "rod"), null), STICK));
        assertFalse(shop.matches(tagged(Map.of(), new NamespacedKey("bigcasares", "rod")), STICK));
        customModelData = true; // chosen by text, a flag or a colour: there is no number to read
        assertFalse(shop.matches(tagged(Map.of(), null), STICK));
    }

    @Test
    void plainStacksStillSellEvenWithTheMarksThatOnlyFollowThem() {
        assertTrue(shop.matches(tagged(Map.of(), null), STICK), "renamed or enchanted, but vanilla");
        assertTrue(shop.matches(tagged(Map.of(new NamespacedKey("bigcasares", "item_uid"), "x"), null), STICK), "anti-dupe id");
        assertTrue(shop.matches(tagged(Map.of(new NamespacedKey("bigcasares", "end_event_drop"), (byte) 1), null), STICK));
        assertTrue(shop.matches(tagged(Map.of(new NamespacedKey("essentials", "note"), "x"), null), STICK), "another plugin");
    }

    private static CustomItemDefinition definition(String id) {
        return new CustomItemDefinition(id, "none", "STICK", "bigcasares:" + id, OptionalInt.empty(),
            new ItemDisplayDefinition("item.bigcasares." + id, id, List.of()), 64, null, null, null, null,
            new ItemAppearanceDefinition("java/assets/bigcasares/items/" + id + ".json", "bedrock/textures/item/" + id + ".png"));
    }

    /** A stick whose metadata holds exactly {@code tags} and, if not null, its own item model. */
    private ItemStack tagged(Map<NamespacedKey, Object> tags, NamespacedKey model) {
        Map<NamespacedKey, Object> stored = new HashMap<>(tags);
        PersistentDataContainer data = (PersistentDataContainer) Proxy.newProxyInstance(
            PersistentDataContainer.class.getClassLoader(), new Class<?>[] {PersistentDataContainer.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "get" -> stored.get(args[0]);
                case "has" -> stored.containsKey(args[0]);
                case "getKeys" -> stored.keySet();
                default -> throw new UnsupportedOperationException(method.getName());
            });
        ItemMeta meta = (ItemMeta) Proxy.newProxyInstance(ItemMeta.class.getClassLoader(), new Class<?>[] {ItemMeta.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getPersistentDataContainer" -> data;
                case "hasItemModel" -> model != null;
                case "getItemModel" -> model;
                case "hasCustomModelDataComponent" -> customModelData;
                case "hasCustomModelData" -> false;
                default -> throw new UnsupportedOperationException(method.getName());
            });
        return new ItemStack(Material.STICK, 1) {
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
}
