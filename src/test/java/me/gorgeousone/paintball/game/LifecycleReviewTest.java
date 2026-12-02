package me.gorgeousone.paintball.game;

import me.gorgeousone.paintball.CommandTrigger;
import me.gorgeousone.paintball.GameBoard;
import me.gorgeousone.paintball.Message;
import me.gorgeousone.paintball.ConfigSettings;
import me.gorgeousone.paintball.arena.PbArena;
import me.gorgeousone.paintball.command.game.GameLeaveCommand;
import me.gorgeousone.paintball.event.PlayerListener;
import me.gorgeousone.paintball.event.ProjectileListener;
import me.gorgeousone.paintball.kit.AbstractKit;
import me.gorgeousone.paintball.kit.KitType;
import me.gorgeousone.paintball.kit.PbKitHandler;
import me.gorgeousone.paintball.team.TeamType;
import me.gorgeousone.paintball.util.ConfigUtil;
import me.gorgeousone.paintball.util.LocationUtil;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.UnsafeValues;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.ThrownPotion;
import org.bukkit.event.entity.PotionSplashEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemFactory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.Team;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;

import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class LifecycleReviewTest {
	@org.junit.BeforeClass
	public static void loadMessages() {
		Message.loadLanguage(YamlConfiguration.loadConfiguration(new InputStreamReader(
				LifecycleReviewTest.class.getResourceAsStream("/language.yml"), StandardCharsets.UTF_8)));
	}

	@Rule public TemporaryFolder directory = new TemporaryFolder();

	@Test
	public void crossWorldAdmissionDoesNotTeleportOrTouchEitherInventory() throws Exception {
		try (Fixture f = new Fixture()) {
			World otherWorld = mock(World.class);
			PbLobby other = f.handler.createLobby("other", new Location(otherWorld, 0, 0, 0));
			ItemStack[] source = personalInventory(Material.IRON_HELMET, Material.SHIELD);
			ItemStack[] target = personalInventory(Material.DIAMOND_HELMET, Material.TOTEM_OF_UNDYING);
			f.contents.set(source);
			when(f.player.teleport(any(Location.class))).thenAnswer(call -> {
				// Model the destination profile being installed as part of the world switch.
				f.position.set(call.getArgument(0));
				f.contents.set(target);
				return true;
			});
			assertThrows(IllegalStateException.class, () -> other.joinPlayer(f.player));
			verify(f.player, never()).teleport(any(Location.class));
			verify(f.inventory, never()).setContents(any(ItemStack[].class));
			assertSame(source, f.contents.get());
			assertFalse(f.backup.exists());
		}
	}

	@Test
	public void quitDuringAdmissionRestoresOnceAndDoesNotCommitRosterOrBoard() throws Exception {
		try (Fixture f = new Fixture()) {
			doAnswer(call -> {
				assertSame(f.lobby, f.handler.getLobby(f.id));
				f.listener.onPlayerQuit(new PlayerQuitEvent(f.player, ""));
				return null;
			}).when(f.player).setGameMode(GameMode.ADVENTURE);
			assertThrows(IllegalStateException.class, () -> f.lobby.joinPlayer(f.player));
			assertNull(f.handler.getLobby(f.id));
			assertEquals(0, f.lobby.getGame().size());
			verify(f.boards.constructed().get(0), never()).addPlayer(f.player);
			Player reconnected = mock(Player.class);
			when(reconnected.getUniqueId()).thenReturn(f.id);
			f.listener.onPlayerJoin(new PlayerJoinEvent(reconnected, ""));
			verify(reconnected, never()).saveData();
			verify(f.player).saveData();
			assertFalse(f.backup.exists());
		}
	}

	@Test
	public void shutdownDuringAdmissionFindsAndRestoresPendingPlayer() throws Exception {
		try (Fixture f = new Fixture()) {
			doAnswer(call -> { f.handler.closeLobbies(); return null; }).when(f.player).setGameMode(GameMode.ADVENTURE);
			assertThrows(IllegalStateException.class, () -> f.lobby.joinPlayer(f.player));
			assertNull(f.handler.getLobby(f.id));
			assertEquals(0, f.lobby.getGame().size());
			verify(f.player).saveData();
			assertFalse(f.backup.exists());
		}
	}

	@Test
	public void scoreboardFailureRollsBackAdmissionAndRestoresArmorAndOffhand() throws Exception {
		try (Fixture f = new Fixture()) {
			ItemStack[] original = personalInventory(Material.IRON_HELMET, Material.SHIELD);
			f.contents.set(original);
			GameBoard board = f.boards.constructed().get(0);
			doThrow(new IllegalStateException("scoreboard failed")).when(board).addPlayer(f.player);
			assertThrows(IllegalStateException.class, () -> f.lobby.joinPlayer(f.player));
			verify(board).removePlayer(f.player);
			verify(f.player).saveData();
			assertNull(f.handler.getLobby(f.id));
			assertArrayEquals(original, f.contents.get());
		}
	}

	@Test
	public void ordinaryWorldTeleportWorksOnlyAfterOwnershipIsReleased() throws Exception {
		try (Fixture f = new Fixture()) {
			Location destination = new Location(mock(World.class), 5, 5, 5);
			f.lobby.joinPlayer(f.player);
			PlayerTeleportEvent blocked = new PlayerTeleportEvent(f.player, f.origin, destination);
			f.listener.onOwnedWorldChange(blocked);
			assertTrue(blocked.isCancelled());
			PlayerPortalEvent blockedPortal = new PlayerPortalEvent(f.player, f.origin, destination);
			f.listener.onOwnedPortal(blockedPortal);
			assertTrue(blockedPortal.isCancelled());
			f.leave();
			PlayerTeleportEvent allowed = new PlayerTeleportEvent(f.player, f.origin, destination);
			f.listener.onOwnedWorldChange(allowed);
			assertFalse(allowed.isCancelled());
		}
	}

	@Test
	public void inPlaceRecoveryWorksWithTeleportStillCancelledOnlyInSnapshotWorld() throws Exception {
		try (Fixture f = new Fixture()) {
			f.lobby.joinPlayer(f.player);
			f.teleportAllowed.set(false);
			f.leave();
			Location sameWorld = f.position.get();
			f.position.set(new Location(mock(World.class), 0, 0, 0));
			f.leave("--here");
			assertTrue(f.backup.exists());
			f.position.set(sameWorld);
			f.leave("--here");
			verify(f.player).saveData();
			assertFalse(f.backup.exists());
		}
	}

	private static ItemStack[] personalInventory(Material helmet, Material offhand) {
		ItemStack[] contents = new ItemStack[41];
		contents[0] = new ItemStack(Material.APPLE, 3);
		contents[39] = new ItemStack(helmet);
		contents[40] = new ItemStack(offhand);
		return contents;
	}

	@Test
	public void cancelledSameWorldRestoreRetainsBackupUntilExplicitLeaveRetry() throws Exception {
		try (Fixture f = new Fixture()) {
			f.lobby.joinPlayer(f.player);
			f.teleportAllowed.set(false);
			f.leave();
			assertNull(f.handler.getLobby(f.id));
			assertTrue(f.backup.exists());
			verify(f.player, never()).saveData();
			f.teleportAllowed.set(true);
			f.leave();
			verify(f.player).saveData();
			assertFalse(f.backup.exists());
		}
	}

	@Test
	public void failedPlayerSaveRetainsBackupAndOriginalItemsStayInSnapshotUntilRetry() throws Exception {
		try (Fixture f = new Fixture()) {
			ItemStack[] original = personalInventory(Material.IRON_HELMET, Material.SHIELD);
			f.contents.set(original);
			f.lobby.joinPlayer(f.player);
			doThrow(new IllegalStateException("could not save player data")).doNothing().when(f.player).saveData();
			f.leave();
			assertTrue(f.backup.exists());
			assertNull(f.contents.get()[40]);
			assertNull(f.handler.getLobby(f.id));
			f.leave();
			assertFalse(f.backup.exists());
			assertArrayEquals(original, f.contents.get());
		}
	}

	@Test
	public void cancelledCrossWorldRestoreAlsoRetriesThroughLeave() throws Exception {
		try (Fixture f = new Fixture()) {
			f.lobby.joinPlayer(f.player);
			f.position.set(new Location(mock(World.class), 0, 0, 0));
			f.teleportAllowed.set(false);
			f.leave();
			assertNull(f.handler.getLobby(f.id));
			assertTrue(f.backup.exists());
			f.teleportAllowed.set(true);
			f.leave();
			verify(f.player).saveData();
			assertFalse(f.backup.exists());
			assertSame(f.world, f.position.get().getWorld());
		}
	}

	@Test
	public void leaveInsideArenaTeleportDoesNotReequipOrKeepTeamMembership() throws Exception {
		try (Fixture f = new Fixture()) {
			f.lobby.joinPlayer(f.player);
			Location spawn = new Location(f.world, 20, 5, 0);
			PbArena arena = f.arena(spawn);
			when(f.player.teleport(spawn)).thenAnswer(call -> {
				f.leave();
				return true;
			});
			f.lobby.getGame().start(arena, new TeamQueue(), 10, true);
			assertNull(f.handler.getLobby(f.id));
			assertNull(f.lobby.getGame().getTeam(f.id));
			assertEquals(GameState.LOBBYING, f.lobby.getGame().getState());
			assertEquals(1, f.boards.constructed().size());
			verify(f.player).saveData();
			verify(f.inventory, never()).setArmorContents(any());
		}
	}

	@Test
	public void projectileFailureDoesNotSkipRemainingCleanupOrPermitStaleCountdown() throws Exception {
		try (Fixture f = new Fixture()) {
			PbGame game = f.lobby.getGame();
			PbArena arena = f.arena(new Location(f.world, 20, 5, 0));
			f.lobby.joinPlayer(f.player);
			game.start(arena, new TeamQueue(), 10, true);
			Projectile first = mock(Projectile.class);
			Projectile second = mock(Projectile.class);
			doThrow(new IllegalStateException("remove failed")).when(first).remove();
			doThrow(new IllegalStateException("remove failed")).when(second).remove();
			game.trackProjectile(first);
			game.trackProjectile(second);
			doThrow(new IllegalStateException("paste failed")).when(arena).resetSchemAfterRound();
			game.reset();
			verify(first).remove();
			verify(second).remove();
			assertNull(game.getTeam(f.id));
			verify(f.kitHandler).clearKitState(f.id);
			verify(f.boards.constructed().get(1)).clearPlayers();
			verify(arena).resetSchemAfterRound();
			f.roundTask.get().run();
			assertEquals(GameState.LOBBYING, game.getState());
		}
	}

	@Test
	public void resultsCleanupReturnsToLobbyAfterComponentFailures() throws Exception {
		try (Fixture f = new Fixture()) {
			PbGame game = f.lobby.getGame();
			f.lobby.joinPlayer(f.player);
			PbArena arena = f.arena(new Location(f.world, 20, 5, 0));
			game.start(arena, new TeamQueue(), 10, true);
			for (int tick = 0; tick < 80; tick++) f.roundTask.get().run();
			assertEquals(GameState.OVER, game.getState());

			Projectile projectile = mock(Projectile.class);
			doThrow(new IllegalStateException("projectile failed")).when(projectile).remove();
			game.trackProjectile(projectile);
			GameBoard roundBoard = f.boards.constructed().get(1);
			doThrow(new IllegalStateException("board failed")).when(roundBoard).clearPlayers();
			doThrow(new IllegalStateException("paste failed")).when(arena).resetSchemAfterRound();
			Runnable results = f.resultsTask.get();
			results.run();
			results.run();

			var order = inOrder(projectile, roundBoard, arena, f.boards.constructed().get(0));
			order.verify(projectile).remove();
			order.verify(roundBoard).clearPlayers();
			order.verify(arena).resetSchemAfterRound();
			order.verify(f.boards.constructed().get(0)).addPlayer(f.player);
			verify(f.commandTrigger).triggerGameEndCommands();
			verify(f.kitHandler).clearKitState(f.id);
			assertEquals(GameState.LOBBYING, game.getState());
			assertNull(game.getTeam(f.id));
		}
	}

	@Test
	public void previouslyTrackedBombCannotSplashInReplacementRound() throws Exception {
		try (Fixture f = new Fixture()) {
			PbGame game = f.lobby.getGame();
			f.lobby.joinPlayer(f.player);
			PbArena arena = f.arena(new Location(f.world, 20, 5, 0));
			game.start(arena, new TeamQueue(), 10, true);
			ThrownPotion potion = mock(ThrownPotion.class);
			when(potion.getShooter()).thenReturn(f.player);
			game.trackProjectile(potion);
			game.stopRound();
			game.start(arena, new TeamQueue(), 10, true);
			new ProjectileListener(f.plugin, f.handler).onPotionSplash(new PotionSplashEvent(potion, Map.of()));
			verify(potion, never()).getLocation();
			verify(potion).remove();
		}
	}

	private class Fixture implements AutoCloseable {
		final UUID id = UUID.randomUUID();
		final World world = mock(World.class);
		final Location origin = new Location(world, 1, 2, 3);
		final AtomicReference<GameMode> mode = new AtomicReference<>(GameMode.SURVIVAL);
		final AtomicReference<Location> position = new AtomicReference<>(origin);
		final AtomicBoolean teleportAllowed = new AtomicBoolean(true);
		final AtomicReference<Runnable> roundTask = new AtomicReference<>();
		final AtomicReference<Runnable> resultsTask = new AtomicReference<>();
		final CommandTrigger commandTrigger = mock(CommandTrigger.class);
		final JavaPlugin plugin = mock(JavaPlugin.class);
		final Player player = mock(Player.class);
		final AtomicReference<ItemStack[]> contents = new AtomicReference<>(new ItemStack[41]);
		final PbKitHandler kitHandler = mock(PbKitHandler.class);
		final PlayerInventory inventory = mock(PlayerInventory.class);
		final File backup = new File(directory.getRoot(), "backups/inventory/" + id + ".yml");
		final MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
		final MockedStatic<PbKitHandler> kits = mockStatic(PbKitHandler.class);
		final MockedStatic<ConfigUtil> config = mockStatic(ConfigUtil.class);
		final MockedConstruction<GameBoard> boards = mockConstruction(GameBoard.class,
				(board, context) -> when(board.createTeam(anyString(), any())).thenAnswer(call -> mock(Team.class)));
		final PbLobbyHandler handler;
		final PbLobby lobby;
		final PlayerListener listener;
		final int originalMax = ConfigSettings.MAX_PLAYERS;
		final int originalMin = ConfigSettings.MIN_PLAYERS;
		final HashMap<Enum<?>, Object> originals = new HashMap<>();

		Fixture() throws Exception {
			ConfigSettings.MAX_PLAYERS = 8;
			ConfigSettings.MIN_PLAYERS = 2;
			when(plugin.getDataFolder()).thenReturn(directory.getRoot());
			when(plugin.getLogger()).thenReturn(Logger.getLogger("paintball-test"));
			when(world.getUID()).thenReturn(UUID.randomUUID());
			when(world.getName()).thenReturn("test");
			when(world.getSpawnLocation()).thenReturn(origin);
			bukkit.when(() -> Bukkit.getWorld("test")).thenReturn(world);
			UnsafeValues unsafe = mock(UnsafeValues.class);
			when(unsafe.getDataVersion()).thenReturn(2860);
			when(unsafe.getMaterial(anyString(), anyInt())).thenAnswer(call -> Material.getMaterial(call.getArgument(0)));
			bukkit.when(Bukkit::getUnsafe).thenReturn(unsafe);
			ItemFactory itemFactory = mock(ItemFactory.class);
			bukkit.when(Bukkit::getItemFactory).thenReturn(itemFactory);
			when(itemFactory.getItemMeta(any())).thenAnswer(call ->
					mock(org.bukkit.inventory.meta.LeatherArmorMeta.class,
							withSettings().extraInterfaces(org.bukkit.inventory.meta.Damageable.class)));
			when(itemFactory.equals(nullable(org.bukkit.inventory.meta.ItemMeta.class), isNull())).thenReturn(true);
			when(itemFactory.isApplicable(any(), any(ItemStack.class))).thenReturn(true);
			when(itemFactory.asMetaFor(any(), any(ItemStack.class))).thenAnswer(call -> call.getArgument(0));
			initializeItem(KitType.RIFLE, "gunItem");
			for (TeamType team : TeamType.values()) initializeItem(team, "joinItem");
			kits.when(PbKitHandler::getWaterBombs).thenReturn(new ItemStack(Material.SPLASH_POTION));
			kits.when(() -> PbKitHandler.getKit(KitType.RIFLE)).thenReturn(mock(AbstractKit.class));
			config.when(() -> ConfigUtil.loadConfig("lobbies", plugin)).thenReturn(new YamlConfiguration());
			config.when(() -> ConfigUtil.loadConfig(anyString(), eq("player_stats"), eq(plugin))).thenReturn(new YamlConfiguration());
			config.when(() -> ConfigUtil.spawnToYmlString(any(), anyBoolean())).thenReturn("spawn");
			BukkitScheduler scheduler = mock(BukkitScheduler.class);
			bukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
			when(scheduler.runTaskTimer(eq(plugin), any(Runnable.class), anyLong(), anyLong())).thenAnswer(call -> {
				roundTask.set(call.getArgument(1));
				return mock(BukkitTask.class);
			});
			when(scheduler.runTaskLater(eq(plugin), any(Runnable.class), anyLong())).thenAnswer(call -> {
				resultsTask.set(call.getArgument(1));
				return mock(BukkitTask.class);
			});
			when(player.getUniqueId()).thenReturn(id);
			when(player.getName()).thenReturn("tester");
			when(player.getLocation()).thenAnswer(call -> position.get());
			when(player.getWorld()).thenAnswer(call -> position.get().getWorld());
			when(player.getInventory()).thenReturn(inventory);
			when(inventory.getSize()).thenReturn(41);
			when(inventory.getContents()).thenAnswer(call -> contents.get().clone());
			doAnswer(call -> { contents.set(call.getArgument(0)); return null; })
					.when(inventory).setContents(any(ItemStack[].class));
			when(player.getGameMode()).thenAnswer(call -> mode.get());
			doAnswer(call -> { mode.set(call.getArgument(0)); return null; }).when(player).setGameMode(any());
			when(player.getAttribute(Attribute.GENERIC_MAX_HEALTH)).thenReturn(mock(AttributeInstance.class));
			when(player.isOnline()).thenReturn(true);
			when(player.teleport(any(Location.class))).thenAnswer(call -> {
				if (!teleportAllowed.get()) return false;
				position.set(call.getArgument(0));
				return true;
			});
			bukkit.when(() -> Bukkit.getPlayer(id)).thenReturn(player);
			bukkit.when(() -> Bukkit.getOfflinePlayer(id)).thenReturn(player);
			when(kitHandler.getKitType(id)).thenReturn(KitType.RIFLE);
			handler = new PbLobbyHandler(plugin, kitHandler, commandTrigger);
			lobby = handler.createLobby("test", origin.clone());
			listener = new PlayerListener(plugin, handler, kitHandler);
			LocationUtil.createTpMarker(plugin);
		}

		void initializeItem(Enum<?> owner, String name) throws Exception {
			Field field = owner.getClass().getDeclaredField(name);
			field.setAccessible(true);
			// The enum is server-initialized in production.
			originals.put(owner, field.get(owner));
			field.set(owner, new ItemStack(Material.STONE));
		}

		PbArena arena(Location spawn) {
			PbArena arena = mock(PbArena.class);
			for (TeamType team : TeamType.values()) when(arena.getSpawns(team)).thenReturn(List.of(spawn));
			when(arena.getSpacedName()).thenReturn("test");
			return arena;
		}

		void leave(String... args) {
			new GameLeaveCommand(handler).onCommand(player, args);
		}

		@Override public void close() throws Exception {
			ConfigSettings.MAX_PLAYERS = originalMax;
			ConfigSettings.MIN_PLAYERS = originalMin;
			boards.close();
			config.close();
			kits.close();
			bukkit.close();
			for (var entry : originals.entrySet()) {
				Enum<?> owner = entry.getKey();
				Field field = owner.getClass().getDeclaredField(owner instanceof KitType ? "gunItem" : "joinItem");
				field.setAccessible(true);
				field.set(owner, entry.getValue());
			}
		}
	}
}
