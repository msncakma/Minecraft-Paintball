package me.gorgeousone.paintball.menu;

import me.gorgeousone.paintball.ConfigSettings;
import me.gorgeousone.paintball.PaintballPlugin;
import me.gorgeousone.paintball.arena.PbArena;
import me.gorgeousone.paintball.arena.PbArenaHandler;
import me.gorgeousone.paintball.game.PbLobby;
import me.gorgeousone.paintball.game.PbLobbyHandler;
import me.gorgeousone.paintball.game.RoundRules;
import me.gorgeousone.paintball.kit.PbKitHandler;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemFactory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.PluginManager;
import org.junit.Test;
import org.mockito.MockedStatic;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class PaintballMenusTest {
    @Test public void failedRotationAddDoesNotChangeNextClickOnSameMenu() {
        try (Fixture f = new Fixture()) {
            when(f.player.hasPermission("paintball.configure")).thenReturn(true);
            PbArena first = f.arena("a");
            PbArena second = f.arena("b");
            when(f.arenas.getArenas()).thenReturn(List.of(first, second));
            doThrow(new IllegalStateException("disk failure")).when(f.lobbies).replaceRotation(f.lobby, List.of(first));
            f.openLobby();
            f.click(31);
            ChestMenu rotation = f.open;
            assertThrows(IllegalStateException.class, () -> rotation.activate(f.player, 0, ClickType.LEFT));
            rotation.activate(f.player, 1, ClickType.LEFT);
            verify(f.lobbies).replaceRotation(f.lobby, List.of(second));
        }
    }

    @Test public void lobbyActionsFollowSeparatePermissionsAndRandomRoundRechecksOnConfirmation() {
        try (Fixture f = new Fixture()) {
            when(f.player.hasPermission("paintball.configure")).thenReturn(true);
            f.openLobby();
            assertTrue(f.open.actions.containsKey(29));
            assertFalse(f.open.actions.containsKey(10));
            when(f.player.hasPermission("paintball.configure")).thenReturn(false);
            when(f.player.hasPermission("paintball.moderator")).thenReturn(true);
            f.openLobby();
            assertFalse(f.open.actions.containsKey(29));
            assertTrue(f.open.actions.containsKey(10));
            f.click(16);
            when(f.player.hasPermission("paintball.moderator")).thenReturn(false);
            assertThrows(IllegalStateException.class, () -> f.click(22));
            verify(f.lobby, never()).startGame(anyBoolean());
            when(f.player.hasPermission("paintball.moderator")).thenReturn(true);
            f.click(22);
            verify(f.lobby).startGame(true);
        }
    }

    @Test public void numericMenuDisplaysAndEditsTheEffectiveValue() {
        int previous = ConfigSettings.COUNTDOWN_SECS;
        try (Fixture f = new Fixture()) {
            ConfigSettings.COUNTDOWN_SECS = 600;
            var raw = new org.bukkit.configuration.file.YamlConfiguration();
            raw.set("countdown.seconds", 999);
            when(f.plugin.getConfig()).thenReturn(raw);
            when(f.player.hasPermission("paintball.configure")).thenReturn(true);

            f.menus.openAdmin(f.player, 0);
            f.click(48);
            assertTrue(f.labels.contains("§6Geri sayım (sn) · 600"));
            assertTrue(f.labels.contains("§6Geri sayım (sn) · 30'lu adım · 600"));
            f.open.activate(f.player, 10, ClickType.RIGHT);
            verify(f.plugin).saveTuning(Map.of("countdown.seconds", 599));
        } finally {
            ConfigSettings.COUNTDOWN_SECS = previous;
        }
    }

    private static final class Fixture implements AutoCloseable {
        final PaintballPlugin plugin = mock(PaintballPlugin.class);
        final PbLobbyHandler lobbies = mock(PbLobbyHandler.class);
        final PbArenaHandler arenas = mock(PbArenaHandler.class);
        final PbLobby lobby = mock(PbLobby.class);
        final Player player = mock(Player.class);
        final MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
        final PaintballMenus menus;
        final List<String> labels = new ArrayList<>();
        ChestMenu open;

        Fixture() {
            Server server = mock(Server.class);
            when(plugin.getServer()).thenReturn(server);
            when(server.getPluginManager()).thenReturn(mock(PluginManager.class));
            ItemFactory factory = mock(ItemFactory.class);
            bukkit.when(Bukkit::getItemFactory).thenReturn(factory);
            when(factory.getItemMeta(any())).thenAnswer(call -> {
                ItemMeta meta = mock(ItemMeta.class);
                doAnswer(edit -> { labels.add(edit.getArgument(0)); return null; })
                        .when(meta).setDisplayName(anyString());
                return meta;
            });
            when(factory.isApplicable(any(), any(org.bukkit.inventory.ItemStack.class))).thenReturn(true);
            when(factory.asMetaFor(any(), any(org.bukkit.inventory.ItemStack.class))).thenAnswer(call -> call.getArgument(0));
            bukkit.when(() -> Bukkit.createInventory(any(ChestMenu.class), eq(54), anyString())).thenAnswer(call -> {
                Inventory inventory = mock(Inventory.class);
                when(inventory.getHolder()).thenReturn(call.getArgument(0));
                return inventory;
            });
            when(player.getUniqueId()).thenReturn(UUID.randomUUID());
            when(player.hasPermission("paintball.play")).thenReturn(true);
            when(player.openInventory(any(Inventory.class))).thenAnswer(call -> {
                Inventory inventory = call.getArgument(0);
                open = (ChestMenu) inventory.getHolder();
                return null;
            });
            World world = mock(World.class);
            when(world.getName()).thenReturn("world");
            when(lobby.getJoinSpawn()).thenReturn(new Location(world, 0, 0, 0));
            when(lobby.getRules()).thenReturn(RoundRules.defaults());
            when(lobby.getName()).thenReturn("test");
            when(lobby.sessionStatus()).thenReturn("Bekliyor");
            when(lobby.getArenas()).thenAnswer(call -> new ArrayList<>());
            when(lobbies.getLobby("test")).thenReturn(lobby);
            when(lobbies.getLobbies()).thenReturn(List.of(lobby));
            menus = new PaintballMenus(plugin, lobbies, arenas, mock(PbKitHandler.class));
        }

        PbArena arena(String name) {
            PbArena arena = mock(PbArena.class);
            when(arena.getName()).thenReturn(name);
            when(arena.getSpacedName()).thenReturn(name);
            when(arenas.getArena(name)).thenReturn(arena);
            when(lobbies.availableFor(lobby, arena)).thenReturn(true);
            return arena;
        }

        void openLobby() {
            menus.openAdmin(player, 0);
            click(0);
        }

        void click(int slot) {
            open.activate(player, slot, ClickType.LEFT);
        }

        @Override public void close() {
            bukkit.close();
        }
    }
}
