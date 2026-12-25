package dev.linqfy.bigCasares.items;

import dev.linqfy.bigCasares.items.catalog.CatalogItemStackFactory;
import dev.linqfy.bigCasares.items.catalog.CustomItemCatalog;
import dev.linqfy.bigCasares.items.catalog.CustomItemDefinition;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

public final class CustomItemRegistry {

    /** Marks other modules put on plain vanilla stacks to follow them; they do not make the stack a custom item. */
    private static final java.util.Set<String> TRACKING_KEYS =
        java.util.Set.of("item_uid", "end_event_drop", "end_event_drop_owner");

    private final Map<Integer, CustomItem> itemsByModelData = new LinkedHashMap<>();
    private final Map<String, CustomItem> itemsById = new LinkedHashMap<>();
    private final CatalogItemStackFactory stackFactory;
    private final java.util.List<java.util.function.Consumer<CustomItemCatalog>> catalogListeners =
        new java.util.concurrent.CopyOnWriteArrayList<>();
    private CustomItemCatalog catalog;

    public CustomItemRegistry() {
        this(new CatalogItemStackFactory());
    }

    public CustomItemRegistry(CatalogItemStackFactory stackFactory) {
        this.stackFactory = java.util.Objects.requireNonNull(stackFactory, "stackFactory");
    }

    public void register(CustomItem item) {
        int modelData = item.getCustomModelData();
        if (itemsByModelData.containsKey(modelData)) {
            throw new IllegalArgumentException("Duplicate CustomModelData: " + modelData);
        }

        String normalizedId = normalizeId(item.getId());
        if (itemsById.containsKey(normalizedId)) {
            throw new IllegalArgumentException("Duplicate custom item id: " + item.getId());
        }

        itemsByModelData.put(modelData, item);
        itemsById.put(normalizedId, item);
    }

    public void unregister(String itemId) {
        String normalizedId = normalizeId(itemId);
        CustomItem item = itemsById.remove(normalizedId);
        if (item != null) {
            itemsByModelData.remove(item.getCustomModelData());
        }
    }

    public Optional<CustomItem> findByModelData(int modelData) {
        return Optional.ofNullable(itemsByModelData.get(modelData));
    }

    public Optional<CustomItem> findById(String itemId) {
        String normalized = normalizeId(itemId);
        CustomItem registered = itemsById.get(normalized);
        if (registered != null) {
            return Optional.of(registered);
        }
        return catalogHandle(normalized);
    }

    public Optional<CustomItem> findByItemStack(ItemStack itemStack) {
        if (itemStack == null || !itemStack.hasItemMeta()) {
            return Optional.empty();
        }

        Optional<String> canonicalId = resolveCanonicalId(itemStack);
        if (canonicalId.isPresent()) {
            return findById(canonicalId.orElseThrow());
        }

        return findByLegacyItemStack(itemStack);
    }

    public Collection<CustomItem> getAllItems() {
        LinkedHashMap<String, CustomItem> all = new LinkedHashMap<>();
        all.putAll(itemsById);
        for (CustomItem item : catalogHandles()) {
            all.putIfAbsent(item.getId(), item);
        }
        return Collections.unmodifiableCollection(all.values());
    }

    public int getRegisteredItemCount() {
        return itemsById.size();
    }

    public void installCatalog(CustomItemCatalog catalog) {
        this.catalog = java.util.Objects.requireNonNull(catalog, "catalog");
        for (java.util.function.Consumer<CustomItemCatalog> listener : catalogListeners) {
            try {
                listener.accept(catalog);
            } catch (RuntimeException failure) {
                java.util.logging.Logger.getLogger(CustomItemRegistry.class.getName())
                    .log(java.util.logging.Level.WARNING, "Falló un oyente de catálogo de objetos", failure);
            }
        }
    }

    /** Runs after every catalog install (load or reload). The returned handle removes the listener. */
    public Runnable addCatalogListener(java.util.function.Consumer<CustomItemCatalog> listener) {
        java.util.Objects.requireNonNull(listener, "listener");
        catalogListeners.add(listener);
        return () -> catalogListeners.remove(listener);
    }

    public Optional<CustomItemCatalog> catalog() {
        return Optional.ofNullable(catalog);
    }

    public ItemStack createItemStack(String itemId, int amount) {
        CustomItemCatalog activeCatalog = catalog;
        if (activeCatalog == null) {
            throw new IllegalStateException("custom item catalog is not active");
        }
        CustomItemDefinition definition = activeCatalog.require(itemId);
        return stackFactory.create(definition, activeCatalog.revision(), amount);
    }

    public Optional<String> resolveItemId(ItemStack itemStack) {
        if (itemStack == null || !itemStack.hasItemMeta()) {
            return Optional.empty();
        }
        Optional<String> canonicalId = resolveCanonicalId(itemStack);
        if (canonicalId.isPresent()) {
            return canonicalId;
        }
        return findByLegacyItemStack(itemStack).map(CustomItem::getId);
    }

    /**
     * What a stack says it is, for callers that must never take a custom item for the vanilla one it is built on.
     * {@link #resolveItemId} only knows items of the active catalog; this also reports a stack whose item was retired
     * from it, an item of another module and a stack with its own model. Empty only for a plain vanilla stack.
     */
    public Optional<String> customIdentity(ItemStack itemStack) {
        if (itemStack == null || !itemStack.hasItemMeta()) {
            return Optional.empty();
        }
        var meta = itemStack.getItemMeta();
        var data = meta.getPersistentDataContainer();
        String rawId = data.get(stackFactory.itemIdKey(), PersistentDataType.STRING);
        if (rawId != null) {
            return Optional.of(normalizeId(rawId));
        }
        Optional<String> known = resolveItemId(itemStack);
        if (known.isPresent()) {
            return known;
        }
        for (NamespacedKey key : data.getKeys()) {
            if (key.getNamespace().equals(stackFactory.itemIdKey().getNamespace()) && !TRACKING_KEYS.contains(key.getKey())) {
                return Optional.of(key.toString());
            }
        }
        if (meta.hasItemModel()) {
            return Optional.of("item_model:" + meta.getItemModel());
        }
        // The whole component: a model can also be chosen by text, flags or colours, without any number.
        return meta.hasCustomModelDataComponent() || meta.hasCustomModelData()
            ? Optional.of("custom_model_data") : Optional.empty();
    }

    public CatalogItemStackFactory stackFactory() {
        return stackFactory;
    }

    private Optional<String> resolveCanonicalId(ItemStack itemStack) {
        CustomItemCatalog activeCatalog = catalog;
        if (activeCatalog == null || itemStack == null || !itemStack.hasItemMeta()) {
            return Optional.empty();
        }
        String rawId = itemStack.getItemMeta().getPersistentDataContainer().get(
            stackFactory.itemIdKey(), PersistentDataType.STRING);
        if (rawId == null) {
            return Optional.empty();
        }
        return activeCatalog.find(rawId).map(CustomItemDefinition::id);
    }

    private Optional<CustomItem> findByLegacyItemStack(ItemStack itemStack) {
        var meta = itemStack.getItemMeta();
        var modelData = ModelDataUtil.readCustomModelData(meta);
        if (modelData.isEmpty()) {
            return Optional.empty();
        }

        CustomItem candidate = itemsByModelData.get(modelData.getAsInt());
        if (candidate == null || !candidate.matchesLegacy(itemStack)) {
            return Optional.empty();
        }
        return Optional.of(candidate);
    }

    private Optional<CustomItem> catalogHandle(String id) {
        CustomItemCatalog activeCatalog = catalog;
        if (activeCatalog == null) {
            return Optional.empty();
        }
        return activeCatalog.find(id).map(definition -> new CatalogHandle(this, definition));
    }

    private java.util.List<CustomItem> catalogHandles() {
        CustomItemCatalog activeCatalog = catalog;
        if (activeCatalog == null) {
            return java.util.List.of();
        }
        return activeCatalog.definitions().values().stream()
            .map(definition -> (CustomItem) new CatalogHandle(this, definition))
            .toList();
    }

    private String normalizeId(String itemId) {
        return itemId.toLowerCase(Locale.ROOT).trim();
    }

    /**
     * Lightweight {@link CustomItem} view over a catalog definition that has no
     * dedicated gameplay mechanic module. Identity is the catalog persistent-data
     * id, so catalog-only items are reachable through {@link #findById} and
     * {@link #getAllItems} (for example {@code /bigcasares give potassium_nitrate}).
     */
    private static final class CatalogHandle implements CustomItem {

        private final CustomItemRegistry registry;
        private final CustomItemDefinition definition;

        private CatalogHandle(CustomItemRegistry registry, CustomItemDefinition definition) {
            this.registry = registry;
            this.definition = definition;
        }

        @Override
        public String getId() {
            return definition.id();
        }

        @Override
        public int getCustomModelData() {
            return definition.legacyCustomModelData().orElse(0);
        }

        @Override
        public NamespacedKey getItemKey() {
            return registry.stackFactory().itemIdKey();
        }

        @Override
        public ItemStack createItemStack(int amount) {
            return registry.createItemStack(getId(), amount);
        }

        @Override
        public void onConsume(org.bukkit.entity.Player player, ItemStack consumedItem) {
            // Catalog-only items have no gameplay mechanic yet.
        }

        @Override
        public boolean matches(ItemStack item) {
            return registry.resolveItemId(item).map(getId()::equals).orElse(false);
        }
    }
}
