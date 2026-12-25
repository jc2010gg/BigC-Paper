package dev.linqfy.bigCasares.modules.missions;

import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The module checks the permissions itself, so no screen (the shop's tab, the chest menu, the panel) can skip them. */
class MissionPermissionTest {
    private final MissionModule module = new MissionModule(null);
    private final List<String> messages = new ArrayList<>();

    @Test
    void openingTheMissionsNeedsItsPermissionFromAnyScreen() {
        for (MissionHudView view : MissionHudView.values()) {
            messages.clear();
            module.openHud(player(Set.of(MissionModule.CLAIM_PERMISSION)), view);
            assertEquals(List.of("§cNo tenés permiso para abrir las misiones."), messages);
        }
        messages.clear();
        module.openHud(player(Set.of(MissionModule.OPEN_PERMISSION)), MissionHudView.DAILY_LIST);
        assertEquals(List.of("§cEl sistema de misiones no esta disponible."), messages, "past the permission check");
    }

    @Test
    void claimingNeedsItsPermission() {
        assertFalse(module.claimAll(player(Set.of(MissionModule.OPEN_PERMISSION))));
        assertEquals(List.of("§cNo tenés permiso para reclamar recompensas."), messages);
    }

    /** The review case: both claim buttons of the chest menu. The player double would fail on any menu opened after. */
    @Test
    void theChestMenusClaimButtonsPayNothingWithoutThePermission() {
        MissionHudController menu = new MissionHudController(module, null);
        for (MissionHudView view : List.of(MissionHudView.MAIN_MENU, MissionHudView.CLAIMABLES)) {
            messages.clear();
            InventoryClickEvent click = click(view, 31, player(Set.of(MissionModule.OPEN_PERMISSION)));
            menu.onInventoryClick(click);
            assertTrue(click.isCancelled());
            assertEquals(List.of("§cNo tenés permiso para reclamar recompensas."), messages, view.name());
        }
    }

    private static InventoryClickEvent click(MissionHudView view, int slot, Player player) {
        Inventory top = proxy(Inventory.class, (proxy, method, args) -> switch (method.getName()) {
            case "getHolder" -> new MissionHudController.MissionMenuHolder(view);
            case "getSize" -> 54;
            default -> throw new UnsupportedOperationException(method.getName());
        });
        InventoryView open = proxy(InventoryView.class, (proxy, method, args) -> switch (method.getName()) {
            case "getTopInventory", "getInventory" -> top;
            case "getPlayer" -> player;
            case "convertSlot" -> args[0];
            default -> throw new UnsupportedOperationException(method.getName());
        });
        return new InventoryClickEvent(open, InventoryType.SlotType.CONTAINER, slot, ClickType.LEFT, InventoryAction.PICKUP_ALL);
    }

    private Player player(Set<String> permissions) {
        return proxy(Player.class, (proxy, method, args) -> switch (method.getName()) {
            case "hasPermission" -> permissions.contains(args[0]);
            case "sendMessage" -> messages.add((String) args[0]) ? null : null;
            default -> throw new UnsupportedOperationException(method.getName());
        });
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, handler));
    }
}
