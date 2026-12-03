package me.gorgeousone.paintball.menu;

import me.gorgeousone.paintball.PaintballPlugin;
import me.gorgeousone.paintball.event.PlayerListener;
import me.gorgeousone.paintball.game.PbLobby;
import me.gorgeousone.paintball.game.PbLobbyHandler;
import me.gorgeousone.paintball.util.ItemUtil;
import org.bukkit.Bukkit;
import org.bukkit.UnsafeValues;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCreativeEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.entity.Item;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemFactory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.mockito.MockedStatic;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class MenuCompassTest {
    private static final NamespacedKey COMPASS_KEY = new NamespacedKey("minecraftpaintball", "menu_compass");

    @Rule public TemporaryFolder directory = new TemporaryFolder();

    @Test public void occupiedMiddleSlotDefersEvenWithOtherSlotsFree() {
        try (Fixture f = new Fixture(directory.getRoot())) {
            ItemStack ordinary = f.compass(false);
            f.slots[4] = ordinary;
            f.listener.reconcile(f.player);
            f.listener.reconcile(f.player);
            assertSame(ordinary, f.slots[4]);
            assertEquals(0, Arrays.stream(f.slots).filter(MenuCompassItem::isOwned).count());
            verify(f.player, times(1)).sendMessage(contains("5. yeri"));
            InventoryClickEvent click = f.click(ClickType.LEFT, ordinary);
            f.listener.retryAfterClick(click);
            assertSame(ordinary, f.slots[4]);
            f.slots[4] = null;
            f.tick();
            assertTrue(MenuCompassItem.isOwned(f.slots[4]));
            verify(f.inventory, never()).setHeldItemSlot(anyInt());
        }
    }

    @Test public void quitAndReconnectReplaceStaleCopiesAndKeepOrdinaryCompass() {
        try (Fixture f = new Fixture(directory.getRoot())) {
            ItemStack ordinary = f.compass(false);
            f.slots[0] = ordinary;
            f.slots[1] = f.compass(true);
            f.slots[40] = f.compass(true);
            f.listener.onQuit(new PlayerQuitEvent(f.player, ""));
            assertNull(f.slots[1]);
            assertNull(f.slots[40]);
            f.slots[40] = f.compass(true); // A copy from a previous player-data save.
            f.join();
            f.tick();
            assertSame(ordinary, f.slots[0]);
            assertTrue(MenuCompassItem.isOwned(f.slots[4]));
            assertNull(f.slots[40]);
            assertEquals(1, Arrays.stream(f.slots).filter(MenuCompassItem::isOwned).count());
        }
    }

    @Test public void snapshotsExcludeCompassAndReturnWaitsForInventoryOwnership() throws Exception {
        try (Fixture f = new Fixture(directory.getRoot())) {
            f.enableJoinCleanup();
            f.slots[0] = f.compass(true);
            f.slots[1] = new ItemStack(Material.STONE);
            ItemUtil.saveInventory(f.player, null, f.plugin);
            File file = new File(directory.getRoot(), "backups/inventory/" + f.id + ".yml");
            assertFalse(YamlConfiguration.loadConfiguration(file).contains("items.0"));
            assertNull(f.slots[0]);

            when(f.lobbies.getLobby(f.id)).thenReturn(mock(PbLobby.class));
            f.slots[0] = new ItemStack(Material.IRON_HOE);
            f.join();
            f.tick();
            verify(f.inventory, never()).setContents(any(ItemStack[].class));
            assertEquals(Material.IRON_HOE, f.slots[0].getType());
            when(f.lobbies.getLobby(f.id)).thenReturn(null);
            f.listener.reconcile(f.player);
            assertEquals(Material.IRON_HOE, f.slots[0].getType());

            assertTrue(ItemUtil.loadPlayerBackup(f.player, f.plugin, false));
            assertFalse(file.exists());
            verify(f.player).saveData();
            f.listener.reconcileLater(f.player);
            assertNull(f.slots[0]);
            f.tick();
            assertTrue(MenuCompassItem.isOwned(f.slots[4]));
            assertEquals(Material.STONE, f.slots[1].getType());

            when(f.lobbies.hasPendingEntry(f.id)).thenReturn(true);
            f.listener.reconcile(f.player);
            assertNull(f.slots[4]);
        }
    }

    @Test public void optedInJoinClearsStorageArmorOffhandAndCursorOnce() {
        try (Fixture f = new Fixture(directory.getRoot())) {
            f.enableJoinCleanup();
            Arrays.fill(f.slots, new ItemStack(Material.STONE));
            f.slots[4] = f.compass(false);
            f.slots[10] = f.compass(true);
            when(f.player.getItemOnCursor()).thenReturn(new ItemStack(Material.STONE));

            f.join();
            assertTrue(Arrays.stream(f.slots).allMatch(item -> item == null));
            verify(f.player).setItemOnCursor(null);
            when(f.player.getItemOnCursor()).thenReturn(null);
            f.tick();
            assertTrue(MenuCompassItem.isOwned(f.slots[4]));
            assertEquals(1, Arrays.stream(f.slots).filter(item -> item != null).count());

            ItemStack ordinary = f.compass(false);
            f.slots[0] = ordinary;
            f.join();
            f.listener.reconcileLater(f.player);
            f.tick();
            assertSame(ordinary, f.slots[0]);
            assertTrue(MenuCompassItem.isOwned(f.slots[4]));
            verify(f.inventory, times(1)).setContents(any(ItemStack[].class));
            verify(f.inventory, never()).setHeldItemSlot(anyInt());

            f.listener.onQuit(new PlayerQuitEvent(f.player, ""));
            f.join();
            f.tick();
            assertNull(f.slots[0]);
            assertTrue(MenuCompassItem.isOwned(f.slots[4]));
            verify(f.inventory, times(2)).setContents(any(ItemStack[].class));
        }
    }

    @Test public void backupAtJoinSkipsCleanupEvenIfRestoredBeforeReconciliation() throws Exception {
        EventHandler cleanup = MenuCompass.class.getMethod("onJoin", PlayerJoinEvent.class)
                .getAnnotation(EventHandler.class);
        EventHandler recovery = PlayerListener.class.getMethod("onPlayerJoin", PlayerJoinEvent.class)
                .getAnnotation(EventHandler.class);
        assertTrue(cleanup.priority().compareTo(recovery.priority()) < 0);
        try (Fixture f = new Fixture(directory.getRoot())) {
            f.enableJoinCleanup();
            f.slots[0] = new ItemStack(Material.STONE);
            ItemUtil.saveInventory(f.player, null, f.plugin);
            f.slots[0] = new ItemStack(Material.IRON_HOE);

            f.join();
            assertEquals(Material.IRON_HOE, f.slots[0].getType());
            assertTrue(ItemUtil.loadPlayerBackup(f.player, f.plugin, false));
            f.tick();

            assertEquals(Material.STONE, f.slots[0].getType());
            assertTrue(MenuCompassItem.isOwned(f.slots[4]));
            verify(f.inventory, times(1)).setContents(any(ItemStack[].class));
            verify(f.player, never()).setItemOnCursor(null);
        }
    }

    @Test public void pendingEntryKitSpectatorAndRestoreEachBlockJoinCleanup() {
        for (String owner : List.of("pending entry", "kit", "spectator", "restore")) {
            try (Fixture f = new Fixture(directory.getRoot());
                 MockedStatic<ItemUtil> items = mockStatic(ItemUtil.class)) {
                f.enableJoinCleanup();
                ItemStack ordinary = f.compass(false);
                f.slots[0] = ordinary;
                when(f.lobbies.hasPendingEntry(f.id)).thenReturn(owner.equals("pending entry"), false);
                when(f.lobbies.hasPlayerKit(f.id)).thenReturn(owner.equals("kit"), false);
                when(f.player.getGameMode()).thenReturn(
                        owner.equals("spectator") ? org.bukkit.GameMode.SPECTATOR : org.bukkit.GameMode.SURVIVAL,
                        org.bukkit.GameMode.SURVIVAL);
                items.when(() -> ItemUtil.isRestoring(f.id)).thenReturn(owner.equals("restore"), false);

                f.join();
                f.tick();

                assertSame(owner, ordinary, f.slots[0]);
                assertTrue(owner, MenuCompassItem.isOwned(f.slots[4]));
                verify(f.inventory, never()).setContents(any(ItemStack[].class));
            }
        }
    }

    @Test public void restoreBeforeCompassJoinPreservesInventoryAndCursorForThatConnection() {
        UUID account;
        try (Fixture f = new Fixture(directory.getRoot())) {
            account = f.id;
            f.enableJoinCleanup();
            f.slots[0] = new ItemStack(Material.STONE);
            f.slots[39] = new ItemStack(Material.IRON_HELMET);
            f.slots[40] = new ItemStack(Material.SHIELD);
            ItemUtil.saveInventory(f.player, null, f.plugin);
            Arrays.fill(f.slots, null);

            assertTrue(ItemUtil.loadPlayerBackup(f.player, f.plugin, false));
            assertFalse(ItemUtil.hasPlayerBackup(f.player, f.plugin));
            ItemStack cursor = new ItemStack(Material.APPLE);
            when(f.player.getItemOnCursor()).thenReturn(cursor);
            f.join();
            f.tick();

            assertEquals(Material.STONE, f.slots[0].getType());
            assertEquals(Material.IRON_HELMET, f.slots[39].getType());
            assertEquals(Material.SHIELD, f.slots[40].getType());
            verify(f.inventory, times(1)).setContents(any(ItemStack[].class));
            verify(f.player, never()).setItemOnCursor(null);
            f.listener.onQuit(new PlayerQuitEvent(f.player, ""));
        }

        try (Fixture reconnect = new Fixture(directory.getRoot())) {
            when(reconnect.player.getUniqueId()).thenReturn(account);
            reconnect.enableJoinCleanup();
            reconnect.slots[0] = new ItemStack(Material.STONE);
            reconnect.join();
            reconnect.tick();

            assertNull(reconnect.slots[0]);
            assertTrue(MenuCompassItem.isOwned(reconnect.slots[4]));
        }
    }

    @Test public void additionalAllowedWorldsIssueCompassWithoutJoinCleanup() {
        for (String world : List.of("paintball", "spawn")) {
            try (Fixture f = new Fixture(directory.getRoot())) {
                f.enableJoinCleanup();
                f.plugin.getConfig().set("menu-compass.allowed-worlds", List.of("Spawn", world));
                when(f.player.getWorld().getName()).thenReturn(world);
                ItemStack ordinary = f.compass(false);
                f.slots[0] = ordinary;

                f.join();
                f.tick();

                assertSame(world, ordinary, f.slots[0]);
                assertTrue(world, MenuCompassItem.isOwned(f.slots[4]));
                verify(f.inventory, never()).setContents(any(ItemStack[].class));
                verify(f.player, never()).setItemOnCursor(null);
            }
        }
    }

    @Test public void joinCleanupRequiresEnabledFeaturePermissionAndExactWorld() {
        for (String blocked : List.of("feature", "permission", "world")) {
            try (Fixture f = new Fixture(directory.getRoot())) {
                f.enableJoinCleanup();
                ItemStack ordinary = f.compass(false);
                f.slots[0] = ordinary;
                switch (blocked) {
                    case "feature":
                        f.plugin.getConfig().set("menu-compass.enabled", false);
                        break;
                    case "permission":
                        when(f.player.hasPermission("paintball.play")).thenReturn(false);
                        break;
                    case "world":
                        when(f.player.getWorld().getName()).thenReturn("spawn");
                        break;
                    default:
                        throw new AssertionError(blocked);
                }

                f.join();
                f.tick();
                assertSame(blocked, ordinary, f.slots[0]);
                assertNull(blocked, f.slots[4]);

                f.plugin.getConfig().set("menu-compass.enabled", true);
                when(f.player.hasPermission("paintball.play")).thenReturn(true);
                when(f.player.getWorld().getName()).thenReturn("Spawn");
                f.listener.onWorldChange(new PlayerChangedWorldEvent(f.player, f.player.getWorld()));
                f.tick();
                assertSame(blocked, ordinary, f.slots[0]);
                assertTrue(blocked, MenuCompassItem.isOwned(f.slots[4]));
                verify(f.inventory, never()).setContents(any(ItemStack[].class));
            }
        }
    }

    @Test public void clickChecksCurrentPermissionAndLeavesOrdinaryCompassAlone() {
        try (Fixture f = new Fixture(directory.getRoot())) {
            PlayerInteractEvent ordinary = f.interact(f.compass(false));
            f.listener.onUse(ordinary);
            verify(ordinary, never()).setCancelled(anyBoolean());
            verifyNoInteractions(f.menus);

            PlayerInteractEvent marked = f.interact(f.compass(true));
            f.listener.onUse(marked);
            verify(marked).setCancelled(true);
            verify(f.menus).openPlayer(f.player);
            when(f.player.hasPermission("paintball.play")).thenReturn(false);
            f.listener.onUse(marked);
            verify(f.menus, times(1)).openPlayer(f.player);
        }
    }

    @Test public void omittedEnableSettingCleansOldCompassWithoutIssuingOne() {
        try (Fixture f = new Fixture(directory.getRoot())) {
            f.plugin.getConfig().set("menu-compass.enabled", null);
            f.slots[0] = f.compass(true);
            f.listener.reconcile(f.player);
            assertNull(f.slots[0]);
            assertEquals(0, Arrays.stream(f.slots).filter(MenuCompassItem::isOwned).count());
        }
    }

    @Test public void disableCleansOwnedItemsAndPendingRetryCannotReissue() {
        try (Fixture f = new Fixture(directory.getRoot())) {
            ItemStack ordinary = f.compass(false);
            f.slots[0] = ordinary;
            f.slots[1] = f.compass(true);
            f.listener.reconcileLater(f.player);
            f.listener.shutdown(List.of(f.player));
            f.tick();
            assertSame(ordinary, f.slots[0]);
            assertNull(f.slots[1]);
        }
    }

    @Test public void worldChangeAndDeathCleanOnlyOwnedCopies() {
        try (Fixture f = new Fixture(directory.getRoot())) {
            ItemStack ordinary = f.compass(false);
            ItemStack marked = f.compass(true);
            World spawn = f.player.getWorld();
            World other = mock(World.class);
            when(other.getName()).thenReturn("paintball");
            f.slots[0] = ordinary;
            f.slots[1] = marked;
            when(f.player.getWorld()).thenReturn(other);
            f.listener.onWorldChange(new PlayerChangedWorldEvent(f.player, spawn));
            f.tick();
            assertNull(f.slots[1]);
            assertSame(ordinary, f.slots[0]);

            f.slots[40] = marked;
            PlayerDeathEvent death = mock(PlayerDeathEvent.class);
            List<ItemStack> drops = new ArrayList<>(List.of(marked, ordinary));
            when(death.getDrops()).thenReturn(drops);
            when(death.getEntity()).thenReturn(f.player);
            f.listener.onDeath(death);
            assertEquals(List.of(ordinary), drops);
            assertNull(f.slots[40]);
        }
    }

    @Test public void cleanupRequiresExactMarkerKeyAndByteValue() {
        try (Fixture f = new Fixture(directory.getRoot())) {
            ItemStack zero = f.compass(COMPASS_KEY, (byte) 0);
            ItemStack other = f.compass(COMPASS_KEY, (byte) 2);
            ItemStack wrongKey = f.compass(new NamespacedKey("otherplugin", "menu_compass"), (byte) 1);
            ItemStack ordinary = f.compass(false);
            ItemStack wrongType = f.compass(false);
            PersistentDataContainer data = wrongType.getItemMeta().getPersistentDataContainer();
            when(data.has(COMPASS_KEY, PersistentDataType.INTEGER)).thenReturn(true);
            when(data.get(COMPASS_KEY, PersistentDataType.BYTE))
                    .thenThrow(new IllegalArgumentException("Marker is an integer"));
            f.slots[0] = zero;
            f.slots[1] = other;
            f.slots[2] = wrongKey;
            f.slots[3] = ordinary;
            f.slots[4] = f.compass(true);
            f.slots[5] = wrongType;
            when(f.player.getItemOnCursor()).thenReturn(zero);

            MenuCompassItem.clear(f.player);

            assertSame(zero, f.slots[0]);
            assertSame(other, f.slots[1]);
            assertSame(wrongKey, f.slots[2]);
            assertSame(ordinary, f.slots[3]);
            assertNull(f.slots[4]);
            assertSame(wrongType, f.slots[5]);
            verify(f.player, never()).setItemOnCursor(null);
        }
    }

    @Test public void protectsCreativePlacementCursorDropsAndDoubleClicks() {
        try (Fixture f = new Fixture(directory.getRoot())) {
            ItemStack marked = f.compass(true);
            ItemStack ordinary = f.compass(false);
            InventoryCreativeEvent creative = mock(InventoryCreativeEvent.class);
            when(creative.getWhoClicked()).thenReturn(f.player);
            when(creative.getClick()).thenReturn(ClickType.CREATIVE);
            when(creative.getCursor()).thenReturn(marked);
            f.listener.onClick(creative);
            verify(creative).setCancelled(true);

            InventoryClickEvent cursorDrop = f.click(ClickType.WINDOW_BORDER_LEFT, null);
            when(cursorDrop.getCursor()).thenReturn(marked);
            f.listener.onClick(cursorDrop);
            verify(cursorDrop).setCancelled(true);

            InventoryClickEvent slotDrop = f.click(ClickType.DROP, marked);
            f.listener.onClick(slotDrop);
            verify(slotDrop).setCancelled(true);

            InventoryClickEvent collect = f.click(ClickType.DOUBLE_CLICK, null);
            when(collect.getCursor()).thenReturn(marked);
            f.listener.onClick(collect);
            verify(collect).setCancelled(true);

            InventoryClickEvent ordinaryCollect = f.click(ClickType.DOUBLE_CLICK, null);
            when(ordinaryCollect.getCursor()).thenReturn(ordinary);
            f.listener.onClick(ordinaryCollect);
            verify(ordinaryCollect, never()).setCancelled(anyBoolean());
        }
    }

    @Test public void protectsMarkedTransfersIncludingHiddenSwapSources() {
        try (Fixture f = new Fixture(directory.getRoot())) {
            ItemStack marked = f.compass(true);
            ItemStack ordinary = f.compass(false);
            InventoryClickEvent shift = f.click(ClickType.SHIFT_LEFT, marked);
            f.listener.onClick(shift);
            verify(shift).setCancelled(true);
            InventoryClickEvent number = f.click(ClickType.NUMBER_KEY, ordinary);
            when(number.getHotbarButton()).thenReturn(3);
            f.slots[3] = marked;
            f.listener.onClick(number);
            verify(number).setCancelled(true);
            InventoryClickEvent offhand = f.click(ClickType.SWAP_OFFHAND, ordinary);
            when(f.inventory.getItemInOffHand()).thenReturn(marked);
            f.listener.onClick(offhand);
            verify(offhand).setCancelled(true);
            InventoryDragEvent drag = mock(InventoryDragEvent.class);
            when(drag.getOldCursor()).thenReturn(marked);
            f.listener.onDrag(drag);
            verify(drag).setCancelled(true);
            PlayerSwapHandItemsEvent swap = mock(PlayerSwapHandItemsEvent.class);
            when(swap.getOffHandItem()).thenReturn(marked);
            f.listener.onSwap(swap);
            verify(swap).setCancelled(true);
            Item entity = mock(Item.class);
            PlayerDropItemEvent drop = mock(PlayerDropItemEvent.class);
            when(drop.getItemDrop()).thenReturn(entity);
            when(entity.getItemStack()).thenReturn(marked);
            f.listener.onDrop(drop);
            verify(drop).setCancelled(true);

            InventoryClickEvent normal = f.click(ClickType.SHIFT_LEFT, ordinary);
            f.listener.onClick(normal);
            verify(normal, never()).setCancelled(anyBoolean());
        }
    }

    private static final class Fixture implements AutoCloseable {
        final MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
        final PaintballPlugin plugin = mock(PaintballPlugin.class);
        final PbLobbyHandler lobbies = mock(PbLobbyHandler.class);
        final PaintballMenus menus = mock(PaintballMenus.class);
        final Player player = mock(Player.class);
        final PlayerInventory inventory = mock(PlayerInventory.class);
        final UUID id = UUID.randomUUID();
        final ItemStack[] slots = new ItemStack[41];
        final List<Runnable> tasks = new ArrayList<>();
        final MenuCompass listener;

        Fixture(File dataFolder) {
            YamlConfiguration config = new YamlConfiguration();
            config.set("menu-compass.enabled", true);
            config.set("menu-compass.allowed-worlds", List.of("Spawn"));
            when(plugin.getConfig()).thenReturn(config);
            when(plugin.getDataFolder()).thenReturn(dataFolder);
            Server server = mock(Server.class);
            BukkitScheduler scheduler = mock(BukkitScheduler.class);
            when(plugin.getServer()).thenReturn(server);
            when(server.getScheduler()).thenReturn(scheduler);
            when(scheduler.runTask(eq(plugin), any(Runnable.class))).thenAnswer(call -> {
                tasks.add(call.getArgument(1));
                return null;
            });

            World world = mock(World.class);
            when(world.getName()).thenReturn("Spawn");
            when(player.getWorld()).thenReturn(world);
            when(player.getUniqueId()).thenReturn(id);
            when(player.isOnline()).thenReturn(true);
            when(player.hasPermission("paintball.play")).thenReturn(true);
            when(player.getInventory()).thenReturn(inventory);
            when(player.getGameMode()).thenReturn(org.bukkit.GameMode.SURVIVAL);
            when(player.getAttribute(org.bukkit.attribute.Attribute.GENERIC_MAX_HEALTH))
                    .thenReturn(mock(org.bukkit.attribute.AttributeInstance.class));
            InventoryView view = mock(InventoryView.class);
            when(player.getOpenInventory()).thenReturn(view);
            when(view.getType()).thenReturn(InventoryType.CRAFTING);
            when(inventory.getSize()).thenReturn(slots.length);
            when(inventory.getContents()).thenAnswer(call -> slots.clone());
            when(inventory.getItem(anyInt())).thenAnswer(call -> slots[call.getArgument(0)]);
            doAnswer(call -> {
                slots[call.getArgument(0)] = call.getArgument(1);
                return null;
            }).when(inventory).setItem(anyInt(), nullable(ItemStack.class));

            doAnswer(call -> {
                ItemStack[] restored = call.getArgument(0);
                System.arraycopy(restored, 0, slots, 0, slots.length);
                return null;
            }).when(inventory).setContents(any(ItemStack[].class));

            UnsafeValues unsafe = mock(UnsafeValues.class);
            when(unsafe.getDataVersion()).thenReturn(2860);
            when(unsafe.getMaterial(anyString(), anyInt())).thenAnswer(call -> Material.getMaterial(call.getArgument(0)));
            bukkit.when(Bukkit::getUnsafe).thenReturn(unsafe);
            when(plugin.getLogger()).thenReturn(java.util.logging.Logger.getAnonymousLogger());
            ItemFactory factory = mock(ItemFactory.class, call -> {
                if (call.getMethod().getName().equals("updateMaterial")) return call.getArgument(1);
                return RETURNS_DEFAULTS.answer(call);
            });
            ItemMeta createdMeta = meta();
            bukkit.when(Bukkit::getItemFactory).thenReturn(factory);
            when(factory.getItemMeta(Material.COMPASS)).thenReturn(createdMeta);
            when(factory.equals(isNull(), isNull())).thenReturn(true);
            when(factory.isApplicable(any(), any(ItemStack.class))).thenReturn(true);
            when(factory.isApplicable(any(), any(Material.class))).thenReturn(true);
            when(factory.asMetaFor(any(), any(Material.class))).thenAnswer(call -> call.getArgument(0));
            when(factory.asMetaFor(any(), any(ItemStack.class))).thenAnswer(call -> call.getArgument(0));
            listener = new MenuCompass(plugin, lobbies, menus);
        }

        ItemMeta meta() {
            ItemMeta meta = mock(ItemMeta.class);
            PersistentDataContainer pdc = mock(PersistentDataContainer.class);
            Map<NamespacedKey, Byte> bytes = new HashMap<>();
            when(meta.clone()).thenReturn(meta);
            when(meta.getPersistentDataContainer()).thenReturn(pdc);
            when(pdc.get(any(NamespacedKey.class), eq(PersistentDataType.BYTE)))
                    .thenAnswer(call -> bytes.get(call.getArgument(0)));
            when(pdc.has(any(NamespacedKey.class), eq(PersistentDataType.BYTE)))
                    .thenAnswer(call -> bytes.containsKey(call.getArgument(0)));
            doAnswer(call -> {
                bytes.put(call.getArgument(0), call.getArgument(2));
                return null;
            }).when(pdc).set(any(), eq(PersistentDataType.BYTE), anyByte());
            return meta;
        }

        ItemStack compass(boolean owned) {
            return compass(owned ? COMPASS_KEY : null, (byte) 1);
        }

        ItemStack compass(NamespacedKey key, byte value) {
            ItemStack item = mock(ItemStack.class);
            when(item.getType()).thenReturn(Material.COMPASS);
            when(item.getAmount()).thenReturn(1);
            ItemMeta meta = meta();
            when(item.getItemMeta()).thenReturn(meta);
            if (key != null) meta.getPersistentDataContainer().set(key, PersistentDataType.BYTE, value);
            return item;
        }

        PlayerInteractEvent interact(ItemStack item) {
            PlayerInteractEvent event = mock(PlayerInteractEvent.class);
            when(event.getPlayer()).thenReturn(player);
            when(event.getItem()).thenReturn(item);
            when(event.getAction()).thenReturn(Action.RIGHT_CLICK_AIR);
            return event;
        }

        InventoryClickEvent click(ClickType type, ItemStack current) {
            InventoryClickEvent event = mock(InventoryClickEvent.class);
            when(event.getWhoClicked()).thenReturn(player);
            when(event.getClick()).thenReturn(type);
            when(event.getCurrentItem()).thenReturn(current);
            return event;
        }

        void enableJoinCleanup() {
            plugin.getConfig().set("menu-compass.clear-inventory-on-join", true);
        }

        void join() {
            PlayerJoinEvent event = mock(PlayerJoinEvent.class);
            when(event.getPlayer()).thenReturn(player);
            listener.onJoin(event);
        }

        void tick() {
            List<Runnable> pending = List.copyOf(tasks);
            tasks.clear();
            pending.forEach(Runnable::run);
        }

        @Override public void close() {
            bukkit.close();
        }
    }
}
