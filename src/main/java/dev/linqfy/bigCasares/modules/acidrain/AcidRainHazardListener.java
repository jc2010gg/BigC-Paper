package dev.linqfy.bigCasares.modules.acidrain;

import org.bukkit.FluidCollisionMode;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityPotionEffectEvent;
import org.bukkit.event.entity.PotionSplashEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/** Player events of the storm hazards: drinking milk or an antacid, filling the flask, the flask breaking. */
final class AcidRainHazardListener implements Listener {
    private final AcidRainRuntime runtime;

    AcidRainHazardListener(AcidRainRuntime runtime) {
        this.runtime = runtime;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDrink(PlayerItemConsumeEvent event) {
        if (event.getItem().getType() == Material.MILK_BUCKET) {
            runtime.onMilk(event.getPlayer());
            return;
        }
        runtime.onConsume(event.getPlayer(), event.getItem());
    }

    /** Tells the acid's own effects from the ones that come from anywhere else. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEffect(EntityPotionEffectEvent event) {
        if (event.getEntity() instanceof Player) {
            runtime.onEffectChanged(event);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onUseBottle(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        if (refused(event)) {
            return;
        }
        EquipmentSlot hand = event.getHand();
        ItemStack held = event.getItem();
        if (hand == null || held == null || held.getType() != Material.GLASS_BOTTLE) {
            return;
        }
        Player player = event.getPlayer();
        // Pointing at water keeps the vanilla water bottle.
        Block target = player.getTargetBlockExact(5, FluidCollisionMode.ALWAYS);
        if (target != null && (target.getType() == Material.WATER || target.isLiquid())) {
            return;
        }
        if (event.getAction() == Action.RIGHT_CLICK_BLOCK && event.getClickedBlock() != null
            && event.getClickedBlock().getType().isInteractable()) {
            return;
        }
        if (runtime.tryFillFlask(player, held, hand)) {
            event.setCancelled(true);
        }
    }

    /**
     * A protection or another plugin cancelled using the item. {@code isCancelled()} cannot tell: it is about the block,
     * so the game's own click on the air, which has none, always reads as cancelled.
     */
    static boolean refused(PlayerInteractEvent event) {
        return event.useItemInHand() == Event.Result.DENY;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSplash(PotionSplashEvent event) {
        runtime.onFlaskSplash(event.getPotion(), event.getAffectedEntities(), event::setIntensity);
    }
}
