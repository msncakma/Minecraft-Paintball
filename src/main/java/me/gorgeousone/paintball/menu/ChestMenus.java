package me.gorgeousone.paintball.menu;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.Arrays;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.Collectors;

final class ChestMenus implements Listener {
    private final Consumer<Runnable> nextTick;

    ChestMenus(Consumer<Runnable> nextTick) {
        this.nextTick = nextTick;
    }

    ChestMenu create(Player player, String title, Predicate<Player> access, BooleanSupplier current) {
        ChestMenu menu = new ChestMenu(player.getUniqueId(), access, current);
        menu.checkAccess(player);
        menu.inventory = Bukkit.createInventory(menu, 54, "§6Paintball §8· §0" + title);
        return menu;
    }

    static void button(ChestMenu menu, int slot, Material icon, String label, ChestMenu.Action action, String... lore) {
        button(menu, slot, new ItemStack(icon), label, action, lore);
    }

    static void button(ChestMenu menu, int slot, ItemStack stack, String label, ChestMenu.Action action, String... lore) {
        ItemMeta meta = stack.getItemMeta();
        meta.setDisplayName("§6" + label);
        meta.setLore(Arrays.stream(lore).map(line -> "§7" + line).collect(Collectors.toList()));
        stack.setItemMeta(meta);
        menu.inventory.setItem(slot, stack);
        if (action != null) menu.actions.put(slot, action);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void click(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof ChestMenu)) return;
        event.setCancelled(true);
        ChestMenu menu = (ChestMenu) event.getView().getTopInventory().getHolder();
        ClickType click = event.getClick();
        int slot = event.getRawSlot();
        if ((click != ClickType.LEFT && click != ClickType.RIGHT) || slot < 0 || slot >= menu.inventory.getSize()
                || !(event.getWhoClicked() instanceof Player)) return;
        Player player = (Player) event.getWhoClicked();
        nextTick.accept(() -> {
            if (!player.isOnline() || player.getOpenInventory().getTopInventory() != menu.inventory) return;
            try {
                menu.activate(player, slot, click);
            } catch (IllegalArgumentException | IllegalStateException e) {
                Presentation.send(player, e.getMessage());
            }
        });
    }

    @EventHandler
    public void drag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof ChestMenu) event.setCancelled(true);
    }
}
