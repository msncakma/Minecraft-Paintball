package me.gorgeousone.paintball.menu;

import me.gorgeousone.paintball.PaintballPlugin;
import me.gorgeousone.paintball.command.game.MenuCommand;
import me.gorgeousone.paintball.game.PbLobbyHandler;
import me.gorgeousone.paintball.util.ItemUtil;
import org.bukkit.GameMode;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryPickupItemEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemBreakEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

public final class MenuCompass implements Listener {
    private static final int MENU_SLOT = 4;
    private static final long NOTICE_INTERVAL = TimeUnit.SECONDS.toNanos(30);

    private final PaintballPlugin plugin;
    private final PbLobbyHandler lobbies;
    private final PaintballMenus menus;
    private final Set<Player> joined = new HashSet<>();
    private final Set<Player> scheduled = new HashSet<>();
    private final Set<Player> deferred = new HashSet<>();
    private final Map<Player, Long> notices = new HashMap<>();
    private boolean stopped;

    public MenuCompass(PaintballPlugin plugin, PbLobbyHandler lobbies, PaintballMenus menus) {
        this.plugin = plugin;
        this.lobbies = lobbies;
        this.menus = menus;
    }

    private boolean eligible(Player player) {
        return MenuCompassItem.supported()
                && plugin.getConfig().getBoolean("menu-compass.enabled")
                && plugin.getConfig().getStringList("menu-compass.allowed-worlds").contains(player.getWorld().getName())
                && player.isOnline() && !player.isDead() && player.getGameMode() != GameMode.SPECTATOR
                && player.hasPermission("paintball.play")
                && !lobbies.isClosing() && !lobbies.hasPendingEntry(player.getUniqueId())
                && lobbies.getLobby(player.getUniqueId()) == null && !lobbies.hasPlayerKit(player.getUniqueId())
                && !ItemUtil.isRestoring(player.getUniqueId()) && !ItemUtil.hasPlayerBackup(player, plugin);
    }

    public void reconcileLater(Player player) {
        if (stopped || !scheduled.add(player)) return;
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (scheduled.remove(player) && !stopped && player.isOnline()) reconcile(player);
        });
    }

    void reconcile(Player player) {
        deferred.remove(player);
        if (stopped || !eligible(player)) {
            MenuCompassItem.clear(player);
            return;
        }

        PlayerInventory inventory = player.getInventory();
        if (MenuCompassItem.clean(player, MENU_SLOT)) return;
        if (player.getOpenInventory().getType() != InventoryType.CRAFTING || !empty(player.getItemOnCursor())) {
            deferred.add(player);
            return;
        }

        if (empty(inventory.getItem(MENU_SLOT))) {
            inventory.setItem(MENU_SLOT, MenuCompassItem.create());
            return;
        }
        deferred.add(player);
        long now = System.nanoTime();
        Long last = notices.get(player);
        if (last == null || now - last >= NOTICE_INTERVAL) {
            notices.put(player, now);
            player.sendMessage("Paintball Menüsü pusulası için hızlı erişim çubuğundaki 5. yeri boşalt. Menüye /pb menu ile de ulaşabilirsin.");
        }
    }

    private static boolean empty(ItemStack item) {
        return item == null || item.getType().isAir();
    }

    public void shutdown(Iterable<? extends Player> players) {
        stopped = true;
        joined.clear();
        scheduled.clear();
        deferred.clear();
        notices.clear();
        for (Player player : players) MenuCompassItem.clear(player);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (stopped || !joined.add(player)) return;

        // Eligibility protects pending backups and the receipt protects earlier synchronous restores.
        if (plugin.getConfig().getBoolean("menu-compass.clear-inventory-on-join")
                && "Spawn".equals(player.getWorld().getName()) && eligible(player)
                && !ItemUtil.restoredOnConnection(player)) {
            PlayerInventory inventory = player.getInventory();
            inventory.setContents(new ItemStack[inventory.getSize()]);
            player.setItemOnCursor(null);
        }
        reconcileLater(player);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        joined.remove(player);
        scheduled.remove(player);
        deferred.remove(player);
        notices.remove(player);
        MenuCompassItem.clear(player);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        MenuCompassItem.clear(event.getPlayer());
        reconcileLater(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDeath(PlayerDeathEvent event) {
        event.getDrops().removeIf(MenuCompassItem::isOwned);
        MenuCompassItem.clear(event.getEntity());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent event) {
        reconcileLater(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGameModeChange(PlayerGameModeChangeEvent event) {
        reconcileLater(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onUse(PlayerInteractEvent event) {
        if (!MenuCompassItem.isOwned(event.getItem())) return;
        event.setCancelled(true);
        if (event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Player player = event.getPlayer();
        if (!eligible(player)) {
            MenuCompassItem.clear(player);
            if (!player.hasPermission("paintball.play")) Presentation.send(player, Presentation.NO_ACCESS);
            return;
        }
        if (event.getHand() == EquipmentSlot.OFF_HAND
                && MenuCompassItem.isOwned(player.getInventory().getItemInMainHand())) return;
        MenuCommand.openPlayer(menus, player);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player)) return;
        PlayerInventory inventory = ((Player) event.getWhoClicked()).getInventory();
        int hotbar = event.getHotbarButton();
        if (MenuCompassItem.isOwned(event.getCurrentItem()) || MenuCompassItem.isOwned(event.getCursor())
                || (event.getClick() == ClickType.NUMBER_KEY && hotbar >= 0
                    && MenuCompassItem.isOwned(inventory.getItem(hotbar)))
                || ("SWAP_OFFHAND".equals(event.getClick().name()) && MenuCompassItem.isOwned(inventory.getItemInOffHand()))) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDrag(InventoryDragEvent event) {
        if (MenuCompassItem.isOwned(event.getOldCursor()) || MenuCompassItem.isOwned(event.getCursor())
                || event.getNewItems().values().stream().anyMatch(MenuCompassItem::isOwned)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onSwap(PlayerSwapHandItemsEvent event) {
        if (MenuCompassItem.isOwned(event.getMainHandItem()) || MenuCompassItem.isOwned(event.getOffHandItem())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDrop(PlayerDropItemEvent event) {
        if (MenuCompassItem.isOwned(event.getItemDrop().getItemStack())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPickup(EntityPickupItemEvent event) {
        if (!MenuCompassItem.isOwned(event.getItem().getItemStack())) return;
        event.setCancelled(true);
        event.getItem().remove();
        if (event.getEntity() instanceof Player) reconcileLater((Player) event.getEntity());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onHopperPickup(InventoryPickupItemEvent event) {
        if (!MenuCompassItem.isOwned(event.getItem().getItemStack())) return;
        event.setCancelled(true);
        event.getItem().remove();
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onEntityUse(PlayerInteractEntityEvent event) {
        PlayerInventory inventory = event.getPlayer().getInventory();
        ItemStack item = event.getHand() == EquipmentSlot.OFF_HAND
                ? inventory.getItemInOffHand() : inventory.getItemInMainHand();
        if (MenuCompassItem.isOwned(item)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onEntityUseAt(PlayerInteractAtEntityEvent event) {
        onEntityUse(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onArmorStand(PlayerArmorStandManipulateEvent event) {
        if (MenuCompassItem.isOwned(event.getPlayerItem()) || MenuCompassItem.isOwned(event.getArmorStandItem())) {
            event.setCancelled(true);
        }
    }

    private void retry(HumanEntity viewer) {
        if (viewer instanceof Player && deferred.contains(viewer)) reconcileLater((Player) viewer);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void retryAfterClick(InventoryClickEvent event) {
        retry(event.getWhoClicked());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void retryAfterDrag(InventoryDragEvent event) {
        retry(event.getWhoClicked());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void retryAfterClose(InventoryCloseEvent event) {
        retry(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void retryAfterDrop(PlayerDropItemEvent event) {
        retry(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void retryAfterSwap(PlayerSwapHandItemsEvent event) {
        retry(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void retryAfterConsume(PlayerItemConsumeEvent event) {
        retry(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void retryAfterPlace(BlockPlaceEvent event) {
        retry(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void retryAfterBreak(PlayerItemBreakEvent event) {
        retry(event.getPlayer());
    }
}
