package me.gorgeousone.paintball.menu;

import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.junit.Test;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class ChestMenuTest {
    @Test public void onlyPlainTopClicksDispatchAndOrdinaryInventoriesAreUntouched() {
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        Inventory top = mock(Inventory.class);
        InventoryView view = mock(InventoryView.class);
        when(view.getTopInventory()).thenReturn(top);
        InventoryClickEvent event = mock(InventoryClickEvent.class);
        when(event.getView()).thenReturn(view);
        when(event.getWhoClicked()).thenReturn(player);
        ChestMenus menus = new ChestMenus(Runnable::run);
        menus.click(event);
        verify(event, never()).setCancelled(true);

        ChestMenu menu = new ChestMenu(player.getUniqueId(), p -> true, () -> true);
        when(top.getHolder()).thenReturn(menu);
        menu.inventory = top;
        when(top.getSize()).thenReturn(54);
        when(player.getOpenInventory()).thenReturn(view);
        when(player.isOnline()).thenReturn(true);
        when(player.hasPermission("paintball.play")).thenReturn(true);
        ChestMenu.Action action = mock(ChestMenu.Action.class);
        menu.actions.put(4, action);
        for (ClickType click : new ClickType[]{ClickType.SHIFT_LEFT, ClickType.NUMBER_KEY,
                ClickType.DOUBLE_CLICK, ClickType.SWAP_OFFHAND, ClickType.DROP}) {
            when(event.getClick()).thenReturn(click);
            when(event.getRawSlot()).thenReturn(4);
            menus.click(event);
        }
        when(event.getClick()).thenReturn(ClickType.LEFT);
        when(event.getRawSlot()).thenReturn(58);
        menus.click(event);
        verifyNoInteractions(action);
        when(event.getRawSlot()).thenReturn(4);
        menus.click(event);
        verify(action).run(player, ClickType.LEFT);
        verify(event, times(7)).setCancelled(true);
    }

    @Test public void confirmationRechecksPermissionAndCapturedState() {
        Player player = mock(Player.class);
        UUID id = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        when(player.hasPermission("paintball.play")).thenReturn(true);
        AtomicBoolean fresh = new AtomicBoolean(true);
        ChestMenu confirmation = new ChestMenu(id, p -> p.hasPermission("paintball.moderator"), fresh::get);
        ChestMenu.Action stop = mock(ChestMenu.Action.class);
        confirmation.actions.put(22, stop);
        assertThrows(IllegalStateException.class, () -> confirmation.activate(player, 22, ClickType.LEFT));
        when(player.hasPermission("paintball.moderator")).thenReturn(true);
        fresh.set(false);
        assertThrows(IllegalStateException.class, () -> confirmation.activate(player, 22, ClickType.LEFT));
        verifyNoInteractions(stop);
        fresh.set(true);
        confirmation.activate(player, 22, ClickType.LEFT);
        verify(stop).run(player, ClickType.LEFT);
    }

    @Test public void dragIsCancelledOnlyForPaintballInventory() {
        Inventory top = mock(Inventory.class);
        InventoryView view = mock(InventoryView.class);
        when(view.getTopInventory()).thenReturn(top);
        org.bukkit.event.inventory.InventoryDragEvent event = mock(org.bukkit.event.inventory.InventoryDragEvent.class);
        when(event.getView()).thenReturn(view);
        ChestMenus listener = new ChestMenus(Runnable::run);
        listener.drag(event);
        verify(event, never()).setCancelled(true);
        when(top.getHolder()).thenReturn(new ChestMenu(UUID.randomUUID(), p -> true, () -> true));
        listener.drag(event);
        verify(event).setCancelled(true);
    }

    @Test public void deferredClickDoesNotRunAfterCloseOrDisconnect() {
        Player player = mock(Player.class);
        UUID id = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        when(player.hasPermission("paintball.play")).thenReturn(true);
        Inventory top = mock(Inventory.class);
        InventoryView original = mock(InventoryView.class);
        InventoryView ordinary = mock(InventoryView.class);
        when(original.getTopInventory()).thenReturn(top);
        when(ordinary.getTopInventory()).thenReturn(mock(Inventory.class));
        ChestMenu confirmation = new ChestMenu(id, p -> true, () -> true);
        confirmation.inventory = top;
        when(top.getHolder()).thenReturn(confirmation);
        when(top.getSize()).thenReturn(54);
        ChestMenu.Action action = mock(ChestMenu.Action.class);
        confirmation.actions.put(22, action);
        InventoryClickEvent event = mock(InventoryClickEvent.class);
        when(event.getClick()).thenReturn(ClickType.LEFT);
        when(event.getView()).thenReturn(original);
        when(event.getRawSlot()).thenReturn(22);
        when(event.getWhoClicked()).thenReturn(player);
        java.util.List<Runnable> queued = new java.util.ArrayList<>();
        ChestMenus menus = new ChestMenus(queued::add);
        menus.click(event);
        when(player.isOnline()).thenReturn(false);
        queued.remove(0).run();
        menus.click(event);
        when(player.isOnline()).thenReturn(true);
        when(player.getOpenInventory()).thenReturn(ordinary);
        queued.remove(0).run();
        verifyNoInteractions(action);
    }

    @Test public void numericEditsStayTypedAndBounded() {
        Setting speed = Setting.byPath("kit-settings.rifle.bullet-speed");
        assertEquals(1.30, speed.adjust(1.25, true), 0.000001);
        assertEquals(5.0, speed.adjust(5.0, true), 0);
        assertEquals(2.0, Setting.byPath("game.min-players").adjust(2, false), 0);
    }
}
