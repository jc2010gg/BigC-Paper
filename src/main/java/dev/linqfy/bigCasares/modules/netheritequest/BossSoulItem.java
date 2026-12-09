package dev.linqfy.bigCasares.modules.netheritequest;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** "Alma de Boss": dropped to the top three damage dealers of a boss; it remembers which boss it came from. */
public final class BossSoulItem {

    /**
     * Item models that a boss module registers for its own soul (namespaced in that module's assets). Only the look
     * changes: the soul is still an echo shard with the same boss key, so it counts and is protected like any other.
     */
    private static final Map<String, NamespacedKey> REGISTERED_MODELS = new ConcurrentHashMap<>();

    /** The key every soul carries; fixed so other modules can recognise souls without the quest module running. */
    private static final NamespacedKey SOUL_KEY = new NamespacedKey("bigcasares", "boss_soul");

    private final NamespacedKey bossKey;

    public BossSoulItem(NamespacedKey bossKey) {
        this.bossKey = Objects.requireNonNull(bossKey, "bossKey");
    }

    public ItemStack create(String bossId, String bossName, int amount) {
        ItemStack stack = new ItemStack(Material.ECHO_SHARD, Math.max(1, amount));
        ItemMeta meta = stack.getItemMeta();
        meta.setDisplayName("§5§lAlma de " + bossName);
        meta.setLore(List.of(
            "§7Se gana quedando en el top 3 de daño.",
            "§7Activa una misión de armadura de netherita.",
            "§8Cada boss sirve para una sola pieza.",
            "§8Boss: " + bossId));
        meta.setEnchantmentGlintOverride(true);
        NamespacedKey model = REGISTERED_MODELS.get(bossId);
        if (model != null) {
            meta.setItemModel(model);
        }
        meta.getPersistentDataContainer().set(bossKey, PersistentDataType.STRING, bossId);
        stack.setItemMeta(meta);
        return stack;
    }

    /** Lets a boss module give its soul its own item model (still an echo shard); remove it when the module stops. */
    public static void registerModel(String bossId, NamespacedKey model) {
        REGISTERED_MODELS.put(Objects.requireNonNull(bossId, "bossId"), Objects.requireNonNull(model, "model"));
    }

    public static void unregisterModel(String bossId) {
        REGISTERED_MODELS.remove(bossId);
    }

    /** The model a boss module registered for its soul, if any. */
    static Optional<NamespacedKey> registeredModel(String bossId) {
        return Optional.ofNullable(REGISTERED_MODELS.get(bossId));
    }

    /**
     * Souls are built on echo shards, so every feature that spends, converts or drops echo shards by material has to
     * skip them. It reads the soul's PDC identity, never its model, so souls made before a model existed still count.
     */
    public static boolean isSoul(ItemStack stack) {
        return stack != null && stack.getType() == Material.ECHO_SHARD && stack.hasItemMeta()
            && stack.getItemMeta().getPersistentDataContainer().has(SOUL_KEY, PersistentDataType.STRING);
    }

    public Optional<String> bossOf(ItemStack stack) {
        if (stack == null || stack.getType() != Material.ECHO_SHARD || !stack.hasItemMeta()) {
            return Optional.empty();
        }
        return Optional.ofNullable(stack.getItemMeta().getPersistentDataContainer()
            .get(bossKey, PersistentDataType.STRING));
    }
}
