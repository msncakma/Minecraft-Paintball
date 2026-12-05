package me.gorgeousone.paintball.game;

import me.gorgeousone.paintball.CommandTrigger;
import me.gorgeousone.paintball.GameBoard;
import me.gorgeousone.paintball.Message;
import me.gorgeousone.paintball.ConfigSettings;
import me.gorgeousone.paintball.arena.PbArena;
import me.gorgeousone.paintball.arena.PbArenaHandler;
import me.gorgeousone.paintball.command.game.GameJoinCommand;
import me.gorgeousone.paintball.command.game.GameLeaveCommand;
import me.gorgeousone.paintball.command.lobby.LobbySetExitCommand;
import me.gorgeousone.paintball.command.lobby.LobbySetSpawnCommand;
import me.gorgeousone.paintball.event.MovementListener;
import me.gorgeousone.paintball.event.PlayerListener;
import me.gorgeousone.paintball.event.ProjectileListener;
import me.gorgeousone.paintball.kit.AbstractKit;
import me.gorgeousone.paintball.kit.KitType;
import me.gorgeousone.paintball.kit.PbKitHandler;
import me.gorgeousone.paintball.menu.PaintballMenus;
import me.gorgeousone.paintball.menu.Presentation;
import me.gorgeousone.paintball.papi.PresentationSnapshots;
import me.gorgeousone.paintball.team.TeamType;
import me.gorgeousone.paintball.util.ConfigUtil;
import me.gorgeousone.paintball.util.LocationUtil;
import me.gorgeousone.paintball.util.StringUtil;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Server;
import org.bukkit.EntityEffect;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.block.Block;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.UnsafeValues;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.ThrownPotion;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PotionSplashEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemFactory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.Team;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;

import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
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
	public void commandFromSpawnSnapshotsOnlyTheDestinationInventory() throws Exception {
		try (Fixture f = new Fixture()) {
			f.beginInSpawn();
			ItemStack[] destinationItems = personalInventory(Material.DIAMOND_HELMET, Material.TOTEM_OF_UNDYING);
			f.join();
			f.assertWaitingForEntry();
			verify(f.player, never()).setMetadata(eq(LocationUtil.TELEPORT_MARKER), any());
			// Model a world inventory hook finishing before the scheduled admission.
			f.contents.set(destinationItems);
			f.nextTick.get(0).run();
			assertSame(f.lobby, f.handler.getLobby(f.id));
			assertTrue(f.lobby.hasPlayer(f.id));
			assertTrue(f.backup.exists());
			f.leave();
			assertArrayEquals(destinationItems, f.contents.get());
			assertSame(f.world, f.position.get().getWorld());
			assertFalse(f.backup.exists());
		}
	}

	@Test
	public void menuFromSpawnUsesTheSameDeferredAdmission() throws Exception {
		try (Fixture f = new Fixture()) {
			f.beginInSpawn();
			Runnable clickLobby = f.openLobbyList();

			when(f.player.hasPermission("paintball.play")).thenReturn(false);
			clickLobby.run();
			f.nextTick.get(1).run();
			verify(f.player, never()).teleport(any(Location.class));

			when(f.player.hasPermission("paintball.play")).thenReturn(true);
			clickLobby.run();
			f.nextTick.get(2).run(); // Select Paintball from the lobby list.
			f.assertWaitingForEntry();
			assertEquals(4, f.nextTick.size());
			f.nextTick.get(3).run();
			assertSame(f.lobby, f.handler.getLobby(f.id));
			assertTrue(f.lobby.hasPlayer(f.id));
			assertTrue(f.backup.exists());
		}
	}

	@Test
	public void menuEntryRejectsPlayPermissionRevokedDuringWorldTransfer() throws Exception {
		try (Fixture f = new Fixture()) {
			Location spawn = f.beginInSpawn();
			when(f.player.hasPermission("paintball.play")).thenAnswer(call -> f.position.get().getWorld() == spawn.getWorld());
			Runnable clickLobby = f.openLobbyList();
			clickLobby.run();
			f.nextTick.get(1).run();

			f.assertWaitingForEntry();
			assertFalse(f.player.hasPermission("paintball.play"));
			assertEquals(3, f.nextTick.size());
			f.nextTick.get(2).run();

			f.assertNoEntry();
			verify(f.player).sendMessage(Presentation.NO_ACCESS);
		}
	}

	@Test
	public void leaveInvalidatesLobbyClickBeforeTheMenuCallbackRuns() throws Exception {
		try (Fixture f = new Fixture()) {
			Location spawn = f.beginInSpawn();
			ItemStack[] original = f.contents.get();
			Runnable clickLobby = f.openLobbyList();
			Inventory oldMenu = f.player.getOpenInventory().getTopInventory();
			clickLobby.run();
			assertEquals(2, f.nextTick.size());
			f.assertNoEntry();
			f.leave();

			for (int i = 1; i < f.nextTick.size(); i++) f.nextTick.get(i).run();

			verify(f.player).closeInventory();
			assertNotSame(oldMenu, f.player.getOpenInventory().getTopInventory());
			verify(f.player, never()).teleport(any(Location.class));
			assertSame(spawn, f.position.get());
			assertSame(original, f.contents.get());
			f.assertNoEntry();
		}
	}

	@Test
	public void cancelledWorldTransferLeavesInventoryAndOwnershipUntouched() throws Exception {
		try (Fixture f = new Fixture()) {
			Location spawn = f.beginInSpawn();
			ItemStack[] original = f.contents.get();
			f.teleportAllowed.set(false);
			f.join();
			assertSame(spawn, f.position.get());
			assertTrue(f.nextTick.isEmpty());
			assertSame(original, f.contents.get());
			f.assertNoEntry();
			verify(f.player).sendMessage("Paintball dünyasına geçiş iptal edildi.");
			f.teleportAllowed.set(true);
			f.join();
			f.assertWaitingForEntry();
		}
	}

	@Test
	public void quitInvalidatesCallbackEvenAfterPlayerIsOnlineAgain() throws Exception {
		try (Fixture f = new Fixture()) {
			f.beginInSpawn();
			f.join();
			f.listener.onPlayerQuit(new PlayerQuitEvent(f.player, ""));
			Player reconnected = mock(Player.class);
			f.bukkit.when(() -> Bukkit.getPlayer(f.id)).thenReturn(reconnected);
			verify(f.nextTickHandles.get(0)).cancel();
			f.nextTick.get(0).run();
			verifyNoInteractions(reconnected);
			f.assertNoEntry();
		}
	}

	@Test
	public void leaveCancelsBeforeRosterMembershipExists() throws Exception {
		try (Fixture f = new Fixture()) {
			f.beginInSpawn();
			f.join();
			f.leave();
			verify(f.nextTickHandles.get(0)).cancel();
			verify(f.player).sendMessage("Paintball katılımı iptal edildi.");
			f.nextTick.get(0).run();
			f.assertNoEntry();
		}
	}

	@Test
	public void staleCallbackCannotConsumeAReplacementEntry() throws Exception {
		try (Fixture f = new Fixture()) {
			Location spawn = f.beginInSpawn();
			f.join();
			f.join();
			assertEquals(1, f.nextTick.size());
			verify(f.player).teleport(any(Location.class));
			f.leave();
			f.position.set(spawn);
			f.join();
			assertEquals(2, f.nextTick.size());
			f.nextTick.get(0).run();
			f.assertWaitingForEntry();
			f.nextTick.get(1).run();
			assertTrue(f.lobby.hasPlayer(f.id));
		}
	}

	@Test
	public void leaveInsideWorldTransferPreventsReentrantOrDeferredAdmission() throws Exception {
		try (Fixture f = new Fixture()) {
			f.beginInSpawn();
			when(f.player.teleport(any(Location.class))).thenAnswer(call -> {
				f.position.set(call.getArgument(0));
				f.leave();
				f.join();
				return true;
			});
			f.join();
			assertTrue(f.nextTick.isEmpty());
			f.assertNoEntry();
		}
	}

	@Test
	public void disableCancelsPendingEntry() throws Exception {
		try (Fixture f = new Fixture()) {
			f.beginInSpawn();
			f.join();
			Runnable noop = () -> {};
			Map<String, Object> fields = Map.of("lobbyHandler", f.handler, "stopGlow", noop, "unhookPapi", noop);
			for (var entry : fields.entrySet()) {
				Field field = me.gorgeousone.paintball.PaintballPlugin.class.getDeclaredField(entry.getKey());
				field.setAccessible(true);
				field.set(f.plugin, entry.getValue());
			}
			doCallRealMethod().when(f.plugin).onDisable();
			f.plugin.onDisable();
			verify(f.nextTickHandles.get(0)).cancel();
			f.nextTick.get(0).run();
			f.assertNoEntry();
		}
	}

	@Test
	public void movedLobbySpawnInvalidatesPendingEntry() throws Exception {
		try (Fixture f = new Fixture()) {
			f.beginInSpawn();
			f.join();
			f.lobby.setJoinSpawn(f.lobby.getJoinSpawn().clone().add(10, 0, 0));
			f.nextTick.get(0).run();
			f.assertNoEntry();
		}
	}

	@Test
	public void deletedLobbyCannotFinalizeAgainstItsReplacement() throws Exception {
		try (Fixture f = new Fixture()) {
			f.beginInSpawn();
			f.join();
			Location destination = f.lobby.getJoinSpawn();
			f.handler.deleteLobby(f.lobby);
			PbLobby replacement = f.handler.createLobby("Paintball", destination);
			f.nextTick.get(0).run();
			f.assertNoEntry();
			assertFalse(replacement.hasPlayer(f.id));
		}
	}

	@Test
	public void leavingTheDestinationWorldInvalidatesPendingEntry() throws Exception {
		try (Fixture f = new Fixture()) {
			Location spawn = f.beginInSpawn();
			f.join();
			f.position.set(spawn);
			f.nextTick.get(0).run();
			assertSame(spawn, f.position.get());
			f.assertNoEntry();
		}
	}

	@Test
	public void sameWorldCommandAdmitsImmediately() throws Exception {
		try (Fixture f = new Fixture()) {
			new GameJoinCommand(f.handler).execute(f.player, new String[] {"test"});
			assertTrue(f.nextTick.isEmpty());
			assertTrue(f.lobby.hasPlayer(f.id));
			assertTrue(f.backup.exists());
		}
	}

	@Test
	public void crossWorldRejoinDuringSessionAdmitsAsSpectator() throws Exception {
		try (Fixture f = new Fixture()) {
			f.startMatch(RoundRules.Mode.DM, f.opponent(), 5);
			f.leave();
			f.position.set(new Location(mock(World.class), 0, 65, 0));
			new GameJoinCommand(f.handler).execute(f.player, new String[] {"test"});
			assertNull(f.handler.getLobby(f.id));
			assertFalse(f.backup.exists());
			f.nextTick.get(0).run();
			assertTrue(f.lobby.isSpectating(f.id));
			assertFalse(f.lobby.getGame().hasPlayer(f.id));
			assertEquals(GameMode.SPECTATOR, f.mode.get());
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
			when(f.player.teleport(argThat((Location location) -> location != null && location.getBlockX() >= 20))).thenAnswer(call -> {
				f.leave();
				f.position.set(call.getArgument(0));
				return true;
			});
			f.lobby.getGame().start(arena, new TeamQueue(), 10, true);
			assertNull(f.handler.getLobby(f.id));
			assertNull(f.lobby.getGame().getTeam(f.id));
			assertEquals(f.origin, f.position.get());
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

	@Test
	public void neutralRoundScoresOnceAndRetiresCallbacksBeforeReplacement() throws Exception {
		try (Fixture f = new Fixture()) {
			PbGame game = f.lobby.getGame();
			Player opponent = f.opponent();
			PbArena arena = f.arena(new Location(f.world, 20, 5, 0));
			when(arena.getNeutralSpawns()).thenReturn(List.of(new Location(f.world, 20, 5, 0),
					new Location(f.world, 24, 5, 0)));
			f.lobby.joinPlayer(f.player);
			game.joinPlayer(opponent.getUniqueId());
			RoundRules rules = new RoundRules(RoundRules.Mode.DM, 0, 8, 2, 30, 1, 2);
			game.start(arena, Map.of(), rules, 10);
			for (int tick = 0; tick < 80; tick++) f.roundTask.get().run();
			assertNull(game.getTeam(f.id));
			game.healPlayer(opponent, f.player);
			verify(opponent, times(1)).setFoodLevel(20);
			game.damagePlayer(opponent, f.player, 20);
			Runnable respawn = f.resultsTask.get();
			game.damagePlayer(opponent, f.player, 20);
			assertEquals(1, game.getRoundStats().getKills(f.id));
			Projectile lateBullet = mock(Projectile.class);
			when(lateBullet.getShooter()).thenReturn(f.player);
			when(lateBullet.getCustomName()).thenReturn("20");
			game.trackProjectile(lateBullet);
			game.stopRound();
			game.start(arena, Map.of(), rules, 10);
			clearInvocations(opponent);
			respawn.run();
			verify(opponent, never()).teleport(any(Location.class));
			f.runCountdown();
			new ProjectileListener(f.plugin, f.handler).onProjectileHit(new ProjectileHitEvent(lateBullet, opponent));
			verify(lateBullet).remove();
			assertEquals(0, game.getRoundStats().getKills(f.id));
		}
	}

	@Test
	public void configuredExactRosterRejectsBeforeBoardOrArenaMutation() throws Exception {
		try (Fixture f = new Fixture()) {
			PbArena arena = f.arena(new Location(f.world, 20, 5, 0));
			when(arena.isIdle()).thenReturn(true);
			f.lobby.linkArena(arena);
			f.lobby.joinPlayer(f.player);
			f.lobby.configure(new RoundRules(RoundRules.Mode.TDM, 2, 8, 3, 30, 1, 2),
					new SessionSettings(2, 0, TeamQueue.Policy.PRESERVE));
			assertThrows(IllegalStateException.class, f.lobby::startSession);
			verify(arena, never()).reserve();
			verify(f.boards.constructed().get(0), never()).removePlayer(f.player);
			assertTrue(f.backup.exists());
		}
	}

	@Test
	public void savedProfileRestartsEligibleCountdownAndRollsBackWhenWriteFails() throws Exception {
		try (Fixture f = new Fixture()) {
			Player second = f.opponent();
			f.lobby.joinPlayer(f.player);
			f.lobby.joinPlayer(second);
			Runnable oldCountdown = f.lobbyTask.get();
			assertNotNull(oldCountdown);
			RoundRules rules = new RoundRules(RoundRules.Mode.TDM, 1, 8, 5, 30, 1, 2);
			f.lobby.configure(rules, SessionSettings.DEFAULT);
			assertNotSame(oldCountdown, f.lobbyTask.get());
			assertTrue(f.lobby.usesServerTuning());
			f.lobby.saveProfile(1);
			assertSame(rules, f.lobby.savedProfile(1).round);
			f.config.when(() -> ConfigUtil.saveAtomically(anyString(), eq("lobbies"), eq(f.plugin)))
					.thenThrow(new IllegalStateException("test disk failure"));
			assertThrows(IllegalStateException.class, () -> f.lobby.configure(null, SessionSettings.DEFAULT));
			assertSame(rules, f.lobby.getRules());
			assertTrue(f.lobby.usesServerTuning());
		}
	}

	@Test
	public void rejectedSessionDoesNotStartOrPersistAndStandaloneRoundCanStillStart() throws Exception {
		try (Fixture f = new Fixture()) {
			f.configureMatch(RoundRules.Mode.TDM, f.opponent(), 5);
			when(f.stats.reserveSession()).thenReturn(null);
			assertThrows(IllegalStateException.class, f.lobby::startSession);
			assertEquals(GameState.LOBBYING, f.lobby.getGame().getState());
			assertTrue(f.snapshots.isEmpty());
			verify(f.stats, never()).reserve();
			f.lobby.startGame();
			assertEquals(GameState.COUNTING_DOWN, f.lobby.getGame().getState());
			verify(f.stats).reserve();
		}
	}

	@Test
	public void sessionRotatesAfterCleanupAndPromotesLateObserverWithoutWritingBackupsAgain() throws Exception {
		try (Fixture f = new Fixture()) {
			PbArena first = f.arena(new Location(f.world, 20, 5, 0));
			PbArena quarantined = f.arena(new Location(f.world, 30, 5, 0));
			when(quarantined.isIdle()).thenReturn(false);
			PbArena second = f.arena(new Location(f.world, 40, 5, 0));
			when(second.getSpawns(TeamType.EMBER)).thenReturn(List.of(
					new Location(f.world, 40, 5, 0), new Location(f.world, 42, 5, 0)));
			when(second.getSpawns(TeamType.ICE)).thenReturn(List.of(
					new Location(f.world, 48, 5, 0), new Location(f.world, 50, 5, 0)));
			f.lobby.linkArena(first);
			f.lobby.linkArena(quarantined);
			f.lobby.linkArena(second);
			f.lobby.configure(new RoundRules(RoundRules.Mode.TDM, 0, 4, 5, 1, 1, 2),
					new SessionSettings(2, 0, TeamQueue.Policy.PRESERVE));
			Player opponent = f.opponent();
			Player observer = f.opponent();
			f.lobby.joinPlayer(f.player);
			f.lobby.joinPlayer(opponent);
			f.lobby.startSession();
			TeamType originalTeam = f.lobby.getGame().getTeam(f.id).getType();
			byte[] backup = java.nio.file.Files.readAllBytes(f.backup.toPath());
			f.lobby.joinPlayer(observer);
			assertTrue(f.lobby.isSpectating(observer.getUniqueId()));
			assertEquals(2, f.lobby.getGame().size());
			f.lobby.pauseSession();
			f.runCountdown();
			assertEquals(GameState.COUNTING_DOWN, f.lobby.getGame().getState());
			f.lobby.resumeSession();
			f.runCountdown();
			f.runClock(20);
			assertEquals(GameState.OVER, f.lobby.getGame().getState());
			f.resultsTask.get().run();
			assertFalse(f.lobby.isSpectating(observer.getUniqueId()));
			assertEquals(GameMode.ADVENTURE, observer.getGameMode());
			f.lobbyTask.get().run();
			assertSame(second, f.lobby.getGame().getPlayedArena());
			assertEquals(originalTeam, f.lobby.getGame().getTeam(f.id).getType());
			assertEquals(3, f.lobby.getGame().size());
			verify(quarantined, never()).reserve();
			var order = inOrder(first, observer, second);
			order.verify(first).resetSchemAfterRound();
			order.verify(observer).setGameMode(GameMode.ADVENTURE);
			order.verify(second).reserve();
			assertArrayEquals(backup, java.nio.file.Files.readAllBytes(f.backup.toPath()));
			verify(f.player, never()).saveData();
			f.lobby.stopSession();
			assertEquals(GameState.LOBBYING, f.lobby.getGame().getState());
			verify(second).resetSchemAfterRound();
			f.leave();
			verify(f.player).saveData();
		}
	}

	@Test
	public void exactSessionWaitsAfterQuitAndRejoinCanOnlyEnterTheNextRound() throws Exception {
		try (Fixture f = new Fixture()) {
			PbArena arena = f.arena(new Location(f.world, 20, 5, 0));
			f.lobby.linkArena(arena);
			f.lobby.configure(new RoundRules(RoundRules.Mode.TDM, 1, 8, 5, 1, 1, 2),
					new SessionSettings(2, 0, TeamQueue.Policy.PRESERVE));
			Player opponent = f.opponent();
			f.lobby.joinPlayer(f.player);
			f.lobby.joinPlayer(opponent);
			f.lobby.startSession();
			f.runCountdown();
			f.listener.onPlayerQuit(new PlayerQuitEvent(opponent, ""));
			assertNull(f.handler.getLobby(opponent.getUniqueId()));
			f.runClock(20);
			f.resultsTask.get().run();
			assertTrue(f.lobby.sessionStatus().contains("Kadro bekleniyor"));
			verify(arena).reserve();
			f.lobby.joinPlayer(opponent);
			f.lobbyTask.get().run();
			verify(arena, times(2)).reserve();
			assertEquals(GameState.COUNTING_DOWN, f.lobby.getGame().getState());
		}
	}

	@Test
	public void deathmatchRetriesUnsafeRespawnOnceThenAbortsAndCleans() throws Exception {
		try (Fixture f = new Fixture()) {
			PbGame game = f.lobby.getGame();
			Player opponent = f.opponent();
			PbArena arena = f.arena(new Location(f.world, 20, 5, 0));
			when(arena.getNeutralSpawns()).thenReturn(List.of(new Location(f.world, 20, 5, 0),
					new Location(f.world, 24, 5, 0)));
			f.lobby.joinPlayer(f.player);
			game.joinPlayer(opponent.getUniqueId());
			game.start(arena, Map.of(), new RoundRules(RoundRules.Mode.DM, 0, 8, 5, 30, 1, 2), 10);
			f.runCountdown();
			game.damagePlayer(opponent, f.player, 20);
			when(f.world.getWorldBorder().isInside(any(Location.class))).thenReturn(false);
			Runnable first = f.resultsTask.get();
			first.run();
			assertEquals(GameState.RUNNING, game.getState());
			Runnable retry = f.resultsTask.get();
			assertNotSame(first, retry);
			retry.run();
			assertEquals(GameState.LOBBYING, game.getState());
			verify(arena).resetSchemAfterRound();
		}
	}

	@Test
	public void teamResultsUseRoundAssignmentsEvenAfterParticipantLeaves() throws Exception {
		try (Fixture f = new Fixture()) {
			Location spawn = new Location(f.world, 20, 5, 0);
			PbArena arena = f.arena(spawn);
			when(arena.getSpawns(TeamType.EMBER)).thenReturn(List.of(spawn, spawn.clone().add(2, 0, 0)));
			when(arena.getSpawns(TeamType.ICE)).thenReturn(List.of(spawn.clone().add(8, 0, 0), spawn.clone().add(10, 0, 0)));
			f.lobby.linkArena(arena);
			f.lobby.configure(new RoundRules(RoundRules.Mode.TDM, 0, 4, 5, 1, 1, 0), SessionSettings.DEFAULT);
			Player recipient = f.opponent();
			Player other = f.opponent();
			for (Player player : List.of(f.player, recipient, other)) f.lobby.joinPlayer(player);
			f.lobby.startSession();
			f.runCountdown();
			PbGame game = f.lobby.getGame();
			TeamType departedTeam = game.getTeam(f.id).getType();
			TeamType recipientTeam = game.getTeam(recipient.getUniqueId()).getType();
			f.leave();
			assertNull(game.getTeam(f.id));
			f.runClock(20);

			assertParticipantResult(recipient, f.player, departedTeam, "0/0");
			assertParticipantResult(recipient, recipient, recipientTeam, "0/0");
		}
	}

	@Test
	public void teamResultsAndScoresStayRoundSpecificAcrossSession() throws Exception {
		try (Fixture f = new Fixture()) {
			Player opponent = f.opponent();
			f.configureMatch(RoundRules.Mode.TDM, opponent, 1);
			f.lobby.configure(f.lobby.getRules(), new SessionSettings(2, 0, TeamQueue.Policy.BALANCED));
			f.lobby.startSession();
			f.runCountdown();
			PbGame game = f.lobby.getGame();
			Player winner = game.getTeam(f.id).getType() == TeamType.ICE ? f.player : opponent;
			Player victim = winner == f.player ? opponent : f.player;

			game.damagePlayer(victim, winner, 20);
			assertParticipantResult(f.player, winner, TeamType.ICE, "1/0");
			assertParticipantResult(f.player, victim, TeamType.EMBER, "0/1");
			f.resultsTask.get().run();
			f.lobbyTask.get().run();
			f.runCountdown();
			assertEquals(TeamType.EMBER, game.getTeam(winner.getUniqueId()).getType());
			assertEquals(TeamType.ICE, game.getTeam(victim.getUniqueId()).getType());
			clearInvocations(f.player);
			game.damagePlayer(victim, winner, 20);
			assertParticipantResult(f.player, winner, TeamType.EMBER, "1/0");
			assertParticipantResult(f.player, victim, TeamType.ICE, "0/1");

			var rounds = f.snapshots.stream().filter(row -> row.kind.equals("ROUND")).toList();
			assertEquals(2, rounds.size());
			assertEquals(0, rounds.get(0).emberScore);
			assertEquals(1, rounds.get(0).iceScore);
			assertEquals(1, rounds.get(1).emberScore);
			assertEquals(0, rounds.get(1).iceScore);
		}
	}

	private static void assertParticipantResult(Player recipient, Player participant, TeamType team, String score) {
		String name = participant.getName();
		ArgumentCaptor<String> messages = ArgumentCaptor.forClass(String.class);
		verify(recipient, atLeastOnce()).sendMessage(messages.capture());
		List<String> rows = messages.getAllValues().stream().map(ChatColor::stripColor)
				.filter(line -> line.contains(name) && line.endsWith(score)).toList();
		assertEquals("Expected one results row for " + name, 1, rows.size());
		String row = rows.get(0);
		for (TeamType candidate : TeamType.values()) {
			assertEquals(row, candidate == team, row.contains(ChatColor.stripColor(candidate.displayName)));
		}
	}

	@Test
	public void respawnDeathFeedbackIsImmediateVictimOnlyAndDeduplicated() throws Exception {
		try (Fixture f = new Fixture()) {
			Player killer = f.opponent();
			Player observer = f.opponent();
			f.startMatch(RoundRules.Mode.DM, killer, 5);
			f.lobby.joinPlayer(observer);
			PbGame game = f.lobby.getGame();
			clearInvocations(f.player, killer, observer);

			game.damagePlayer(f.player, killer, 20);
			game.damagePlayer(f.player, killer, 20);

			String killerName = killer.getName();
			verify(f.player).sendTitle(eq("Elendin"), argThat(subtitle -> subtitle != null && subtitle.contains(killerName)));
			verify(f.player, times(1)).sendTitle(anyString(), anyString());
			verify(killer, never()).sendTitle(anyString(), anyString());
			verify(observer, never()).sendTitle(anyString(), anyString());
			verify(f.player, never()).teleport(any(Location.class));
			verify(f.player, never()).setSpectatorTarget(any());
			verify(f.player, never()).showPlayer(f.plugin, killer);
			assertFalse(game.isAlive(f.id));

			f.runClock(20);
			assertParticipantResult(killer, f.player, null, "0/1");
			assertParticipantResult(killer, killer, null, "1/0");
		}
	}

	@Test
	public void lethalHitRecordsTeamScoreBeforeShooterLeavesFromSound() throws Exception {
		try (Fixture f = new Fixture()) {
			Player killer = f.opponent();
			f.startMatch(RoundRules.Mode.TDM, killer, 5);
			PbGame game = f.lobby.getGame();
			UUID killerId = killer.getUniqueId();
			TeamType killerTeam = game.getTeam(killerId).getType();
			doAnswer(call -> {
				assertFalse(game.isAlive(f.id));
				assertEquals(1, game.getRoundStats().getDeaths(f.id));
				assertEquals(1, game.getRoundStats().getKills(killerId));
				assertEquals(killerTeam == TeamType.EMBER ? "Skor Ember 1 · Ice 0 / 5" : "Skor Ember 0 · Ice 1 / 5",
						game.roundPresentation().score());
				game.damagePlayer(f.player, killer, 20);
				f.lobby.removePlayer(killer, false);
				return null;
			}).when(killer).playSound(nullable(Location.class), eq(Sound.ENTITY_EXPERIENCE_ORB_PICKUP), eq(1f), eq(2f));

			game.damagePlayer(f.player, killer, 20);

			assertFalse(game.hasPlayer(killerId));
			assertEquals(1, game.getRoundStats().getDeaths(f.id));
			assertEquals(1, game.getRoundStats().getKills(killerId));
			f.resultsTask.get().run();
			assertTrue(game.isAlive(f.id));
		}
	}

	@Test
	public void scoreLimitCommitsBeforeFeedbackCanScoreAgainOrRemoveVictim() throws Exception {
		try (Fixture f = new Fixture()) {
			Player killer = f.opponent();
			f.startMatch(RoundRules.Mode.TDM, killer);
			PbGame game = f.lobby.getGame();
			AtomicBoolean feedback = new AtomicBoolean();
			doAnswer(call -> {
				feedback.set(true);
				assertEquals(GameState.OVER, game.getState());
				game.damagePlayer(killer, f.player, 20);
				f.leave();
				return null;
			}).when(killer).playSound(nullable(Location.class), eq(Sound.ENTITY_EXPERIENCE_ORB_PICKUP), eq(1f), eq(2f));

			game.damagePlayer(f.player, killer, 20);

			assertTrue(feedback.get());
			assertFalse(game.hasPlayer(f.id));
			f.verifyStats(killer, 1, 1, 0);
			f.verifyStats(f.player, 0, 0, 1);
		}
	}

	@Test
	public void deathmatchScoreLimitAwardsOnlyTheIndividualKiller() throws Exception {
		try (Fixture f = new Fixture()) {
			Player killer = f.opponent();
			Player bystander = f.opponent();
			f.configureMatch(RoundRules.Mode.DM, killer, 1);
			f.addThirdDeathmatchSpawn();
			f.lobby.joinPlayer(bystander);
			f.lobby.startSession();
			f.runCountdown();
			PbGame game = f.lobby.getGame();

			game.damagePlayer(f.player, killer, 20);

			var feedback = inOrder(f.player);
			feedback.verify(f.player).sendMessage(ChatColor.RED + "Elendin. Seni eleyen: " + killer.getName());
			feedback.verify(f.player).sendTitle(Message.UI_TITLE_WINNER.format(killer.getName() + ChatColor.WHITE), "");
			verify(f.player, never()).sendTitle(eq("Elendin"), anyString());

			assertEquals(GameState.OVER, game.getState());
			assertNull(game.getResult().teamWinner());
			assertEquals(killer.getUniqueId(), game.getResult().individualWinner());
			var snapshot = f.snapshots.stream().filter(row -> row.kind.equals("ROUND")).findFirst().orElseThrow();
			assertNull(snapshot.winningTeam);
			assertEquals(killer.getUniqueId(), snapshot.winner);
			f.verifyStats(killer, 1, 1, 0);
			f.verifyStats(f.player, 0, 0, 1);
			f.verifyStats(bystander, 0, 0, 0);
			f.resultsTask.get().run();
			verify(f.commandTrigger).triggerIndividualWinCommands(killer.getUniqueId());
			verify(f.commandTrigger, never()).triggerPlayerWinCommands(anyList());
		}
	}

	@Test
	public void nestedNonlethalHitsFromArmorSynchronizeBukkitHealthWithoutDamageTicks() throws Exception {
		try (Fixture f = new Fixture()) {
			ConfigSettings.PLAYER_HEALTH_POINTS = 4;
			Player killer = f.opponent();
			f.startMatch(RoundRules.Mode.DM, killer, 5);
			PbGame game = f.lobby.getGame();
			when(f.inventory.getArmorContents()).thenReturn(new ItemStack[4]);
			AtomicReference<Double> health = new AtomicReference<>(8.0);
			doAnswer(call -> {
				health.set(call.getArgument(0));
				return null;
			}).when(f.player).setHealth(anyDouble());
			AtomicBoolean nested = new AtomicBoolean();
			doAnswer(call -> {
				if (nested.compareAndSet(false, true)) game.damagePlayer(f.player, killer, 1);
				return null;
			}).when(f.inventory).setArmorContents(any(ItemStack[].class));

			game.damagePlayer(f.player, killer, 1);

			assertTrue(nested.get());
			assertTrue(game.isAlive(f.id));
			assertEquals(4.0, health.get(), 0.0);
		}
	}

	@Test
	public void paintballHitUsesFeedbackWithoutDispatchingOrChangingNativeDamageState() throws Exception {
		try (Fixture f = new Fixture()) {
			ConfigSettings.PLAYER_HEALTH_POINTS = 4;
			Player shooter = f.opponent();
			f.startMatch(RoundRules.Mode.DM, shooter, 5);
			when(f.inventory.getArmorContents()).thenReturn(new ItemStack[4]);
			when(f.player.getHealth()).thenReturn(8.0);
			clearInvocations(f.player, f.damageEvents);

			f.lobby.getGame().damagePlayer(f.player, shooter, 1);

			verify(f.player).setHealth(6.0);
			verify(f.player).playEffect(EntityEffect.HURT);
			verify(f.world).playSound(any(Location.class), eq(Sound.ENTITY_PLAYER_HURT), eq(1f), eq(1f));
			verify(f.damageEvents, never()).callEvent(any());
			verify(f.player, never()).damage(anyDouble());
			verify(f.player, never()).damage(anyDouble(), any());
			verify(f.player, never()).setLastDamageCause(any(EntityDamageEvent.class));
			verify(f.player, never()).setLastDamage(anyDouble());
			verify(f.player, never()).setNoDamageTicks(anyInt());
		}
	}

	@Test
	public void nativeHealthChangeDuringArmorUpdateSurvivesPaintballHit() throws Exception {
		try (Fixture f = new Fixture()) {
			ConfigSettings.PLAYER_HEALTH_POINTS = 4;
			Player shooter = f.opponent();
			f.startMatch(RoundRules.Mode.DM, shooter, 5);
			PbGame game = f.lobby.getGame();
			when(f.inventory.getArmorContents()).thenReturn(new ItemStack[4]);
			AtomicReference<Double> health = new AtomicReference<>(8.0);
			when(f.player.getHealth()).thenAnswer(call -> health.get());
			doAnswer(call -> {
				health.set(call.getArgument(0));
				return null;
			}).when(f.player).setHealth(anyDouble());
			doAnswer(call -> {
				f.player.setHealth(5.0);
				return null;
			}).when(f.inventory).setArmorContents(any(ItemStack[].class));
			clearInvocations(f.player);

			game.damagePlayer(f.player, shooter, 1);

			assertEquals(5.0, health.get(), 0.0);
			verify(f.player, times(1)).setHealth(anyDouble());
			assertTrue(game.isAlive(f.id));
			game.damagePlayer(f.player, shooter, 3);
			assertFalse(game.isAlive(f.id));
		}
	}

	@Test
	public void nestedNonlethalHitsFromSoundApplyCumulativeHealth() throws Exception {
		try (Fixture f = new Fixture()) {
			ConfigSettings.PLAYER_HEALTH_POINTS = 4;
			Player killer = f.opponent();
			f.startMatch(RoundRules.Mode.DM, killer, 5);
			PbGame game = f.lobby.getGame();
			when(f.inventory.getArmorContents()).thenReturn(new ItemStack[4]);
			AtomicBoolean nested = new AtomicBoolean();
			doAnswer(call -> {
				if (nested.compareAndSet(false, true)) game.damagePlayer(f.player, killer, 1);
				return null;
			}).when(killer).playSound(nullable(Location.class), eq(Sound.ENTITY_EXPERIENCE_ORB_PICKUP), eq(1f), eq(2f));

			clearInvocations(f.player);
			game.damagePlayer(f.player, killer, 1);

			var health = inOrder(f.player);
			health.verify(f.player).setHealth(2.0 * (ConfigSettings.PLAYER_HEALTH_POINTS - 1));
			health.verify(f.player).setHealth(2.0 * (ConfigSettings.PLAYER_HEALTH_POINTS - 2));
			verify(f.player, times(2)).setHealth(anyDouble());
			assertTrue(game.isAlive(f.id));
		}
	}

	@Test
	public void nestedLethalHitFromHurtSoundLeavesNoLaterHealthWrite() throws Exception {
		try (Fixture f = new Fixture()) {
			ConfigSettings.PLAYER_HEALTH_POINTS = 4;
			Player killer = f.opponent();
			f.startMatch(RoundRules.Mode.DM, killer, 5);
			PbGame game = f.lobby.getGame();
			when(f.inventory.getArmorContents()).thenReturn(new ItemStack[4]);
			doAnswer(call -> {
				game.damagePlayer(f.player, killer, 20);
				return null;
			}).when(f.world).playSound(any(Location.class), eq(Sound.ENTITY_PLAYER_HURT), eq(1f), eq(1f));

			clearInvocations(f.player);
			game.damagePlayer(f.player, killer, 1);

			var feedback = inOrder(f.player, f.world);
			feedback.verify(f.player).setHealth(2.0 * (ConfigSettings.PLAYER_HEALTH_POINTS - 1));
			feedback.verify(f.world).playSound(any(Location.class), eq(Sound.ENTITY_PLAYER_HURT), eq(1f), eq(1f));
			verify(f.player, times(1)).setHealth(anyDouble());
			assertFalse(game.isAlive(f.id));
			assertEquals(1, game.getRoundStats().getDeaths(f.id));
		}
	}

	@Test
	public void respawnDeathWithoutAnotherKillerUsesGenericFeedbackAndAwardsNoKill() throws Exception {
		try (Fixture f = new Fixture()) {
			Player opponent = f.opponent();
			f.startMatch(RoundRules.Mode.TDM, opponent, 5);
			PbGame game = f.lobby.getGame();
			clearInvocations(f.player, opponent);

			// The debug kill entry point represents a forced death without another attacker.
			game.damagePlayer(f.player, f.player, 9001);

			String victimName = f.player.getName();
			String opponentName = opponent.getName();
			verify(f.player).sendTitle(eq("Elendin"), argThat(subtitle ->
					subtitle != null && !subtitle.contains(victimName) && !subtitle.contains(opponentName)));
			verify(opponent, never()).sendTitle(anyString(), anyString());
			assertFalse(game.isAlive(f.id));
			assertEquals(0, game.getRoundStats().getKills(f.id));
			assertEquals(1, game.getRoundStats().getDeaths(f.id));
			assertEquals("Skor Ember 0 · Ice 0 / 5", game.roundPresentation().score());
		}
	}

	@Test
	public void respawnVictimLosesKitWhenShooterSoundEndsRound() throws Exception {
		try (Fixture f = new Fixture()) {
			ItemStack[] original = personalInventory(Material.IRON_HELMET, Material.SHIELD);
			f.contents.set(original);
			Player shooter = f.opponent();
			Player otherVictim = f.opponent();
			f.configureMatch(RoundRules.Mode.DM, shooter, 2);
			f.addThirdDeathmatchSpawn();
			f.lobby.joinPlayer(otherVictim);
			f.lobby.startSession();
			f.runCountdown();
			f.trackRoundInventory();
			f.contents.set(personalInventory(Material.LEATHER_HELMET, Material.SNOWBALL));
			byte[] saved = java.nio.file.Files.readAllBytes(f.backup.toPath());
			PbGame game = f.lobby.getGame();
			AtomicBoolean nested = new AtomicBoolean();
			doAnswer(call -> {
				if (nested.compareAndSet(false, true)) {
					assertEquals(GameState.RUNNING, game.getState());
					assertFalse(game.isAlive(f.id));
					game.damagePlayer(otherVictim, shooter, 20);
					assertEquals(GameState.OVER, game.getState());
					assertArrayEquals(new ItemStack[41], f.contents.get());
				}
				return null;
			}).when(shooter).playSound(nullable(Location.class), eq(Sound.ENTITY_EXPERIENCE_ORB_PICKUP), eq(1f), eq(2f));

			game.damagePlayer(f.player, shooter, 20);

			assertTrue(nested.get());
			assertEquals(GameState.OVER, game.getState());
			assertEquals(shooter.getUniqueId(), game.getResult().individualWinner());
			assertFalse(game.isAlive(f.id));
			assertArrayEquals(new ItemStack[41], f.contents.get());
			assertArrayEquals(saved, java.nio.file.Files.readAllBytes(f.backup.toPath()));
			f.verifyStats(shooter, 1, 2, 0);
			f.verifyStats(f.player, 0, 0, 1);
			f.verifyStats(otherVictim, 0, 0, 1);
			f.leave();
			assertArrayEquals(original, f.contents.get());
			assertFalse(f.backup.exists());
		}
	}

	@Test
	public void deathHideFinishesAcrossScoreLimitOnlyWhileVictimIsStillOwned() throws Exception {
		for (boolean leaves : List.of(false, true)) {
			try (Fixture f = new Fixture()) {
				ItemStack[] original = personalInventory(Material.IRON_HELMET, Material.SHIELD);
				f.contents.set(original);
				Player shooter = f.opponent();
				Player otherVictim = f.opponent();
				f.configureMatch(RoundRules.Mode.DM, shooter, 2);
				f.addThirdDeathmatchSpawn();
				f.lobby.joinPlayer(otherVictim);
				f.lobby.startSession();
				f.runCountdown();
				PbGame game = f.lobby.getGame();
				clearInvocations(shooter, otherVictim);
				doAnswer(call -> {
					game.damagePlayer(otherVictim, shooter, 20);
					assertEquals(GameState.OVER, game.getState());
					if (leaves) {
						f.leave();
						assertArrayEquals(original, f.contents.get());
					}
					return null;
				}).when(f.player).setFlying(true);

				game.damagePlayer(f.player, shooter, 20);

				assertEquals(GameState.OVER, game.getState());
				assertEquals(!leaves, game.hasPlayer(f.id));
				verify(shooter, times(leaves ? 0 : 1)).hidePlayer(f.plugin, f.player);
				verify(otherVictim, times(leaves ? 0 : 1)).hidePlayer(f.plugin, f.player);
				if (leaves) assertArrayEquals(original, f.contents.get());
			}
		}
	}

	@Test
	public void waitingForRespawnClearsKitAndPreservesPersonalBackupThroughQuitAndJoin() throws Exception {
		try (Fixture f = new Fixture()) {
			ItemStack[] original = personalInventory(Material.IRON_HELMET, Material.SHIELD);
			f.contents.set(original);
			Player killer = f.opponent();
			f.startMatch(RoundRules.Mode.DM, killer, 5);
			PbGame game = f.lobby.getGame();
			var backup = f.backup.toPath();
			byte[] saved = java.nio.file.Files.readAllBytes(backup);
			f.trackRoundInventory();
			f.contents.set(personalInventory(Material.LEATHER_HELMET, Material.SNOWBALL));

			game.damagePlayer(f.player, killer, 20);
			assertArrayEquals(new ItemStack[41], f.contents.get());
			assertArrayEquals(saved, java.nio.file.Files.readAllBytes(backup));
			f.resultsTask.get().run();
			assertTrue(game.isAlive(f.id));
			assertEquals(KitType.RIFLE.getGun(), f.contents.get()[0]);

			game.damagePlayer(f.player, killer, 20);
			Runnable staleRespawn = f.resultsTask.get();
			assertArrayEquals(new ItemStack[41], f.contents.get());
			f.teleportAllowed.set(false);
			f.listener.onPlayerQuit(new PlayerQuitEvent(f.player, ""));
			assertArrayEquals(saved, java.nio.file.Files.readAllBytes(backup));
			f.teleportAllowed.set(true);
			f.listener.onPlayerJoin(new PlayerJoinEvent(f.player, ""));
			assertFalse(f.backup.exists());
			staleRespawn.run();
			assertArrayEquals(original, f.contents.get());
		}
	}

	@Test
	public void roundEndingEliminationClearsKitBeforeResultsAndRestoresOnExit() throws Exception {
		try (Fixture f = new Fixture()) {
			ItemStack[] original = personalInventory(Material.IRON_HELMET, Material.SHIELD);
			f.contents.set(original);
			f.mockReviveStand();
			Player killer = f.opponent();
			f.startMatch(RoundRules.Mode.ELIMINATION, killer);
			f.trackRoundInventory();
			f.contents.set(personalInventory(Material.LEATHER_HELMET, Material.SNOWBALL));
			byte[] saved = java.nio.file.Files.readAllBytes(f.backup.toPath());
			PbGame game = f.lobby.getGame();

			game.damagePlayer(f.player, killer, 20);

			assertEquals(GameState.OVER, game.getState());
			assertArrayEquals(new ItemStack[41], f.contents.get());
			assertArrayEquals(saved, java.nio.file.Files.readAllBytes(f.backup.toPath()));
			f.leave();
			assertArrayEquals(original, f.contents.get());
			assertFalse(f.backup.exists());
		}
	}

	@Test
	public void lastKnockoutClearsVictimKitWhenEliminatedTeammateLeavesDuringTeleport() throws Exception {
		try (Fixture f = new Fixture()) {
			ItemStack[] original = personalInventory(Material.IRON_HELMET, Material.SHIELD);
			f.contents.set(original);
			PbGame game = startFourPlayerElimination(f);
			var team = game.getTeam(f.id);
			Player victim = Bukkit.getPlayer(team.getPlayers().stream().filter(id -> !id.equals(f.id)).findFirst().orElseThrow());
			Player enemy = Bukkit.getPlayer(game.playerIds().stream().filter(id -> !team.hasPlayer(id)).findFirst().orElseThrow());
			PlayerInventory victimInventory = victim.getInventory();
			f.mockReviveStand();
			game.damagePlayer(f.player, enemy, 20);
			assertEquals(GameState.RUNNING, game.getState());
			assertFalse(game.isAlive(f.id));
			assertEquals(KitType.RIFLE.getGun(), f.contents.get()[0]);
			// Round equipment and the team loadout both write the gun into slot zero.
			verify(victimInventory, times(2)).setItem(0, KitType.RIFLE.getGun());
			clearInvocations(victimInventory);

			AtomicBoolean leftDuringTeleport = new AtomicBoolean();
			doAnswer(call -> {
				if (leftDuringTeleport.compareAndSet(false, true)) {
					assertFalse(game.isAlive(victim.getUniqueId()));
					assertEquals(GameState.RUNNING, game.getState());
					f.leave();
					assertEquals(GameState.OVER, game.getState());
					assertArrayEquals(original, f.contents.get());
				}
				return true;
			}).when(victim).teleport(any(Location.class));

			game.damagePlayer(victim, enemy, 20);

			assertTrue(leftDuringTeleport.get());
			assertEquals(GameState.OVER, game.getState());
			assertEquals(team.getType() == TeamType.ICE ? TeamType.EMBER : TeamType.ICE, game.getResult().teamWinner());
			assertFalse(game.hasPlayer(f.id));
			assertTrue(game.hasPlayer(victim.getUniqueId()));
			verify(victimInventory).setContents(argThat(items -> java.util.Arrays.equals(new ItemStack[41], items)));
			assertArrayEquals(original, f.contents.get());
			assertFalse(f.backup.exists());
		}
	}

	@Test
	public void nestedLethalHitDuringLastKnockoutTeleportCannotReverseWinner() throws Exception {
		try (Fixture f = new Fixture()) {
			f.mockReviveStand();
			Player enemy = f.opponent();
			f.startMatch(RoundRules.Mode.ELIMINATION, enemy);
			PbGame game = f.lobby.getGame();
			TeamType winner = game.getTeam(enemy.getUniqueId()).getType();
			AtomicBoolean nested = new AtomicBoolean();
			when(f.player.teleport(any(Location.class))).thenAnswer(call -> {
				nested.set(true);
				assertFalse(game.isAlive(f.id));
				game.damagePlayer(enemy, f.player, 20);
				f.position.set(call.getArgument(0));
				return true;
			});

			game.damagePlayer(f.player, enemy, 20);

			assertTrue(nested.get());
			assertEquals(GameState.OVER, game.getState());
			assertEquals(winner, game.getResult().teamWinner());
			f.verifyStats(enemy, 1, 1, 0);
			f.verifyStats(f.player, 0, 0, 1);
		}
	}

	@Test
	public void lastKnockoutKeepsKitWhenTeammateRevivesDuringTeleport() throws Exception {
		try (Fixture f = new Fixture()) {
			PbGame game = startFourPlayerElimination(f);
			var team = game.getTeam(f.id);
			Player teammate = Bukkit.getPlayer(team.getPlayers().stream().filter(id -> !id.equals(f.id)).findFirst().orElseThrow());
			Player enemy = Bukkit.getPlayer(game.playerIds().stream().filter(id -> !team.hasPlayer(id)).findFirst().orElseThrow());
			ArmorStand firstStand = f.mockReviveStand();
			game.damagePlayer(teammate, enemy, 20);

			ArmorStand secondStand = f.mockReviveStand();
			doAnswer(call -> {
				// Debug revival can be requested by the player being knocked out.
				game.revivePlayer(firstStand, f.player);
				f.position.set(call.getArgument(0));
				return true;
			}).when(f.player).teleport(any(Location.class));
			game.damagePlayer(f.player, enemy, 20);

			assertEquals(GameState.RUNNING, game.getState());
			assertTrue(game.isAlive(teammate.getUniqueId()));
			assertFalse(game.isAlive(f.id));
			assertEquals(KitType.RIFLE.getGun(), f.contents.get()[0]);
			game.revivePlayer(secondStand, teammate);
			assertTrue(game.isAlive(f.id));
			assertEquals(KitType.RIFLE.getGun(), f.contents.get()[0]);
		}
	}

	@Test
	public void cancelledReviveCanRetryAndReentrantClaimCreditsOnlyOnce() throws Exception {
		try (Fixture f = new Fixture()) {
			PbGame game = startFourPlayerElimination(f);
			var team = game.getTeam(f.id);
			Player teammate = Bukkit.getPlayer(team.getPlayers().stream().filter(id -> !id.equals(f.id)).findFirst().orElseThrow());
			Player enemy = Bukkit.getPlayer(game.playerIds().stream().filter(id -> !team.hasPlayer(id)).findFirst().orElseThrow());
			ArmorStand stand = f.mockReviveStand();
			game.damagePlayer(f.player, enemy, 20);

			f.teleportAllowed.set(false);
			game.revivePlayer(stand, teammate);
			assertFalse(game.isAlive(f.id));
			assertEquals(0, reviveCount(game, teammate));
			assertTrue(team.hasReviveSkelly(stand));
			verify(stand, never()).remove();

			clearInvocations(f.player);
			AtomicBoolean nested = new AtomicBoolean();
			doAnswer(call -> {
				if (nested.compareAndSet(false, true)) game.revivePlayer(stand, teammate);
				f.position.set(call.getArgument(0));
				return true;
			}).when(f.player).teleport(any(Location.class));
			game.revivePlayer(stand, teammate);
			game.revivePlayer(stand, teammate);

			assertTrue(nested.get());
			assertTrue(game.isAlive(f.id));
			assertFalse(team.hasReviveSkelly(stand));
			assertEquals(1, reviveCount(game, teammate));
			verify(f.player, times(1)).teleport(any(Location.class));
			verify(stand, times(1)).remove();
		}
	}

	@Test
	public void pauseDuringRevivePreservesStandAndLetsHealerRetry() throws Exception {
		try (Fixture f = new Fixture()) {
			PbGame game = startFourPlayerElimination(f, true);
			var team = game.getTeam(f.id);
			Player teammate = Bukkit.getPlayer(team.getPlayers().stream().filter(id -> !id.equals(f.id)).findFirst().orElseThrow());
			Player enemy = Bukkit.getPlayer(game.playerIds().stream().filter(id -> !team.hasPlayer(id)).findFirst().orElseThrow());
			ArmorStand stand = f.mockReviveStand();
			game.damagePlayer(f.player, enemy, 20);
			AtomicBoolean pause = new AtomicBoolean(true);
			doAnswer(call -> {
				if (pause.getAndSet(false)) f.lobby.pauseSession();
				return null;
			}).when(f.player).setCollidable(true);

			game.revivePlayer(stand, teammate);

			assertTrue(game.isPaused());
			assertFalse(game.isAlive(f.id));
			assertTrue(team.hasReviveSkelly(stand));
			assertEquals(0, reviveCount(game, teammate));
			verify(stand, never()).remove();

			f.lobby.resumeSession();
			game.revivePlayer(stand, teammate);

			assertTrue(game.isAlive(f.id));
			assertFalse(team.hasReviveSkelly(stand));
			assertEquals(1, reviveCount(game, teammate));
			verify(stand).remove();
		}
	}

	private PbGame startFourPlayerElimination(Fixture f) {
		return startFourPlayerElimination(f, false);
	}

	private PbGame startFourPlayerElimination(Fixture f, boolean session) {
		Location spawn = new Location(f.world, 20, 5, 0);
		PbArena arena = f.arena(spawn);
		when(arena.getSpawns(TeamType.EMBER)).thenReturn(List.of(spawn, spawn.clone().add(4, 0, 0)));
		when(arena.getSpawns(TeamType.ICE)).thenReturn(List.of(spawn.clone().add(8, 0, 0), spawn.clone().add(12, 0, 0)));
		f.lobby.linkArena(arena);
		f.lobby.configure(new RoundRules(RoundRules.Mode.ELIMINATION, 2, 4, 5, 1, 1, 0), SessionSettings.DEFAULT);
		f.trackRoundInventory();
		f.lobby.joinPlayer(f.player);
		for (int i = 0; i < 3; i++) f.lobby.joinPlayer(f.opponent());
		if (session) f.lobby.startSession();
		else f.lobby.startGame();
		f.runCountdown();
		return f.lobby.getGame();
	}

	private int reviveCount(PbGame game, Player healer) {
		return game.getRoundStats().persistenceRows(Set.of(healer.getUniqueId()), Map.of(), Set.of(), false, false)
				.get(0).revives;
	}

	@Test
	public void pauseFromRespawnTeleportKeepsPlayerFrozenUntilSuccessfulResume() throws Exception {
		try (Fixture f = new Fixture()) {
			Player killer = f.opponent();
			f.startMatch(RoundRules.Mode.DM, killer, 5);
			PbGame game = f.lobby.getGame();
			game.damagePlayer(f.player, killer, 20);
			AtomicBoolean pause = new AtomicBoolean(true);
			doAnswer(call -> {
				if (pause.getAndSet(false)) f.lobby.pauseSession();
				f.position.set(call.getArgument(0));
				return true;
			}).when(f.player).teleport(any(Location.class));

			f.resultsTask.get().run();

			assertTrue(game.isPaused());
			assertFalse(game.isAlive(f.id));
			assertArrayEquals(new ItemStack[41], f.contents.get());
			MovementListener movement = new MovementListener(f.handler);
			Location from = f.position.get().clone();
			Location destination = from.clone().add(1, 2, 3);
			destination.setYaw(90);
			destination.setPitch(25);
			PlayerMoveEvent frozen = new PlayerMoveEvent(f.player, from, destination.clone());
			movement.onMove(frozen);
			Location looking = from.clone();
			looking.setYaw(90);
			looking.setPitch(25);
			assertEquals(looking, frozen.getTo());
			assertFalse(frozen.isCancelled());

			f.lobby.resumeSession();
			PlayerMoveEvent waiting = new PlayerMoveEvent(f.player, from, destination.clone());
			movement.onMove(waiting);
			assertEquals(looking, waiting.getTo());
			f.resultsTask.get().run();
			assertTrue(game.isAlive(f.id));
			PlayerMoveEvent moving = new PlayerMoveEvent(f.player, from, destination.clone());
			movement.onMove(moving);
			assertEquals(destination, moving.getTo());
			assertFalse(moving.isCancelled());
		}
	}

	@Test
	public void pauseDuringKitOnFinalRespawnAttemptDefersWithoutAborting() throws Exception {
		try (Fixture f = new Fixture()) {
			Player killer = f.opponent();
			f.startMatch(RoundRules.Mode.DM, killer, 5);
			PbGame game = f.lobby.getGame();
			f.trackRoundInventory();
			game.damagePlayer(f.player, killer, 20);
			f.teleportAllowed.set(false);
			f.resultsTask.get().run(); // Consume the genuine failure retry.
			f.teleportAllowed.set(true);
			AtomicBoolean pause = new AtomicBoolean(true);
			doAnswer(call -> {
				ItemStack[] updated = f.contents.get().clone();
				updated[0] = call.getArgument(1);
				f.contents.set(updated);
				if (pause.getAndSet(false)) f.lobby.pauseSession();
				return null;
			}).when(f.inventory).setItem(eq(0), nullable(ItemStack.class));

			f.resultsTask.get().run();

			assertTrue(game.isPaused());
			assertEquals(GameState.RUNNING, game.getState());
			assertFalse(game.isAlive(f.id));
			assertArrayEquals(new ItemStack[41], f.contents.get());
			f.lobby.resumeSession();
			f.resultsTask.get().run();
			assertTrue(game.isAlive(f.id));
			assertEquals(KitType.RIFLE.getGun(), f.contents.get()[0]);
		}
	}

	@Test
	public void roundEndingDuringRespawnKitWriteClearsTemporaryKit() throws Exception {
		try (Fixture f = new Fixture()) {
			Player killer = f.opponent();
			f.startMatch(RoundRules.Mode.DM, killer, 5);
			PbGame game = f.lobby.getGame();
			f.trackRoundInventory();
			game.damagePlayer(f.player, killer, 20);
			doAnswer(call -> {
				f.runClock(20);
				ItemStack[] updated = f.contents.get().clone();
				updated[0] = call.getArgument(1);
				f.contents.set(updated);
				return null;
			}).when(f.inventory).setItem(eq(0), nullable(ItemStack.class));

			f.resultsTask.get().run();

			assertEquals(GameState.OVER, game.getState());
			assertTrue(game.hasPlayer(f.id));
			assertFalse(game.isAlive(f.id));
			assertArrayEquals(new ItemStack[41], f.contents.get());
		}
	}

	@Test
	public void kitWriteExceptionAfterPauseClearsTemporaryKitAndAllowsRespawnRetry() throws Exception {
		try (Fixture f = new Fixture()) {
			Player killer = f.opponent();
			f.startMatch(RoundRules.Mode.DM, killer, 5);
			PbGame game = f.lobby.getGame();
			f.trackRoundInventory();
			game.damagePlayer(f.player, killer, 20);
			AtomicBoolean pause = new AtomicBoolean(true);
			doAnswer(call -> {
				ItemStack[] updated = f.contents.get().clone();
				updated[0] = call.getArgument(1);
				f.contents.set(updated);
				if (pause.getAndSet(false)) {
					f.lobby.pauseSession();
					throw new IllegalStateException("kit write failed");
				}
				return null;
			}).when(f.inventory).setItem(eq(0), nullable(ItemStack.class));

			f.resultsTask.get().run();

			assertTrue(game.isPaused());
			assertFalse(game.isAlive(f.id));
			assertArrayEquals(new ItemStack[41], f.contents.get());
			f.lobby.resumeSession();
			f.resultsTask.get().run();
			assertTrue(game.isAlive(f.id));
			assertEquals(KitType.RIFLE.getGun(), f.contents.get()[0]);
		}
	}

	@Test
	public void leaveFromRespawnKitCallbackKeepsRestoredInventory() throws Exception {
		try (Fixture f = new Fixture()) {
			ItemStack[] original = personalInventory(Material.IRON_HELMET, Material.SHIELD);
			f.contents.set(original);
			Player killer = f.opponent();
			f.startMatch(RoundRules.Mode.DM, killer, 5);
			f.trackRoundInventory();
			PbGame game = f.lobby.getGame();
			game.damagePlayer(f.player, killer, 20);

			AtomicBoolean left = new AtomicBoolean();
			doAnswer(call -> {
				ItemStack[] updated = f.contents.get().clone();
				updated[0] = call.getArgument(1);
				f.contents.set(updated);
				if (left.compareAndSet(false, true)) f.leave();
				return null;
			}).when(f.inventory).setItem(eq(0), nullable(ItemStack.class));

			f.resultsTask.get().run();

			assertTrue(left.get());
			assertFalse(game.hasPlayer(f.id));
			assertFalse(game.isAlive(f.id));
			assertFalse(f.backup.exists());
			assertArrayEquals(original, f.contents.get());
		}
	}

	@Test
	public void respawnProtectsUntilSuccessfulAttackAndDmWinIsIndividual() throws Exception {
		try (Fixture f = new Fixture()) {
			PbArena arena = f.arena(new Location(f.world, 20, 5, 0));
			when(arena.getNeutralSpawns()).thenReturn(List.of(new Location(f.world, 20, 5, 0),
					new Location(f.world, 24, 5, 0)));
			f.lobby.linkArena(arena);
			f.lobby.configure(new RoundRules(RoundRules.Mode.DM, 0, 4, 2, 30, 1, 2),
					SessionSettings.DEFAULT);
			Player opponent = f.opponent();
			f.lobby.joinPlayer(f.player);
			f.lobby.joinPlayer(opponent);
			f.lobby.startGame();
			f.runCountdown();
			PbGame game = f.lobby.getGame();
			clearInvocations(opponent);
			game.damagePlayer(opponent, f.player, 20);
			verify(opponent, never()).teleport(any(Location.class));
			assertFalse(game.isAlive(opponent.getUniqueId()));
			f.resultsTask.get().run();
			assertTrue(game.isAlive(opponent.getUniqueId()));
			game.damagePlayer(opponent, f.player, 20);
			assertEquals(1, game.getRoundStats().getKills(f.id));
			AbstractKit kit = PbKitHandler.getKit(KitType.RIFLE);
			when(kit.launchShot(eq(opponent), any(), anyCollection())).thenReturn(true);
			game.getEquip().onClickSlot(opponent, 0, KitType.RIFLE.getGun());
			game.damagePlayer(opponent, f.player, 20);
			assertEquals(GameState.OVER, game.getState());
			assertEquals("Tur sonucu — " + f.player.getName(), game.roundPresentation().outcome());
			assertEquals("1. " + f.player.getName() + " 2/0", game.roundPresentation().top().get(0));
			f.resultsTask.get().run();
			verify(f.commandTrigger).triggerIndividualWinCommands(f.id);
			verify(f.commandTrigger, never()).triggerPlayerWinCommands(any());
			verify(f.commandTrigger, never()).triggerPlayerLoseCommands(any());
		}
	}

	@Test
	public void ordinaryLateObserverExitsAfterTdmTieWithoutTeamWinTriggers() throws Exception {
		try (Fixture f = new Fixture()) {
			PbArena arena = f.arena(new Location(f.world, 20, 5, 0));
			f.lobby.linkArena(arena);
			f.lobby.configure(new RoundRules(RoundRules.Mode.TDM, 0, 4, 5, 1, 1, 2),
					SessionSettings.DEFAULT);
			Player opponent = f.opponent();
			Player observer = f.opponent();
			f.lobby.joinPlayer(f.player);
			f.lobby.joinPlayer(opponent);
			f.lobby.startGame();
			f.lobby.joinPlayer(observer);
			f.runCountdown();
			f.runClock(20);
			assertEquals(GameState.OVER, f.lobby.getGame().getState());
			String outcome = "Tur sonucu — Berabere";
			verify(observer).sendMessage(ChatColor.GOLD + outcome);
			verify(f.boards.constructed().get(1)).setLine(9, outcome + StringUtil.pad(9));
			PresentationSnapshots snapshots = f.presentation(f.player, opponent, observer);
			snapshots.refresh();
			assertEquals(outcome, snapshots.value(f.id, "round_outcome"));
			assertEquals(outcome, snapshots.value(observer.getUniqueId(), "round_outcome"));
			assertTrue(snapshots.value(observer.getUniqueId(), "round_top_1").startsWith("1. "));
			assertTrue(snapshots.value(observer.getUniqueId(), "round_top_2").startsWith("1. "));
			f.resultsTask.get().run();
			assertNull(f.handler.getLobby(observer.getUniqueId()));
			verify(observer).saveData();
			verify(f.commandTrigger, never()).triggerPlayerWinCommands(any());
			verify(f.commandTrigger, never()).triggerPlayerLoseCommands(any());
		}
	}

	@Test
	public void neutralSpawnCapacityRejectsDuplicateLocationsBeforeReservation() throws Exception {
		try (Fixture f = new Fixture()) {
			Location spawn = new Location(f.world, 20, 5, 0);
			PbArena arena = f.arena(spawn);
			when(arena.getNeutralSpawns()).thenReturn(List.of(spawn, spawn.clone()));
			f.lobby.linkArena(arena);
			f.lobby.configure(new RoundRules(RoundRules.Mode.DM, 0, 4, 5, 10, 1, 0),
					SessionSettings.DEFAULT);
			f.lobby.joinPlayer(f.player);
			f.lobby.joinPlayer(f.opponent());
			assertThrows(IllegalStateException.class, f.lobby::startGame);
			verify(arena, never()).reserve();
			verify(f.boards.constructed().get(0), never()).removePlayer(f.player);
		}
	}

	@Test
	public void roundPresentationUsesModeScoresAndFreezesRankedRows() throws Exception {
		for (RoundRules.Mode mode : RoundRules.Mode.values()) {
			try (Fixture f = new Fixture()) {
				f.mockReviveStand();

				Player opponent = f.opponent();
				f.startMatch(mode, opponent, 5);
				PbGame game = f.lobby.getGame();
				var before = game.roundPresentation();
				f.lobby.getGame().damagePlayer(opponent, f.player, 20);
				var after = game.roundPresentation();

				assertEquals(2, before.top().size());
				assertTrue(before.top().stream().allMatch(row -> row.endsWith("0/0")));
				assertEquals("1. " + f.player.getName() + " 1/0", after.top().get(0));
				assertEquals("2. " + opponent.getName() + " 0/1", after.top().get(1));
				assertThrows(UnsupportedOperationException.class, () -> after.top().add("changed"));
				switch (mode) {
					case ELIMINATION:
						assertTrue(after.score().startsWith("Hayatta Ember "));
						assertTrue(after.score().contains(" 0"));
						break;
					case TDM:
						assertTrue(after.score().startsWith("Skor Ember "));
						assertTrue(after.score().endsWith(" / 5"));
						assertTrue(after.score().contains(" 1"));
						break;
					case DM:
						assertEquals("Eleme sınırı 5", after.score());
						break;
				}
			}
		}
	}

	@Test
	public void chatContextKeepsOnlyColoredRoleAndTeamEvenWithScoredRankings() throws Exception {
		try (Fixture f = new Fixture()) {
			Player opponent = f.opponent();
			Player observer = f.opponent();
			f.startMatch(RoundRules.Mode.TDM, opponent, 5);
			f.lobby.joinPlayer(observer);
			PbGame game = f.lobby.getGame();
			PresentationSnapshots snapshots = f.presentation(f.player, opponent, observer);
			TeamType team = game.getTeam(f.id).getType();
			String playerContext = team.prefixColor + "[Oyuncu · " + team.displayName + team.prefixColor + "]§r ";
			snapshots.refresh();
			assertEquals(playerContext, snapshots.value(f.id, "chat_context"));
			assertEquals("§8[İzleyici]§r ", snapshots.value(observer.getUniqueId(), "chat_context"));

			game.damagePlayer(opponent, f.player, 20);
			snapshots.refresh();
			assertEquals("1. " + f.player.getName() + " 1/0", snapshots.value(f.id, "round_top_1"));
			assertEquals(playerContext, snapshots.value(f.id, "chat_context"));
			assertEquals("§8[İzleyici]§r ", snapshots.value(observer.getUniqueId(), "chat_context"));
		}
	}

	@Test
	public void eliminationResultKeepsFinalScoresOnBothSidebarsAfterWinnerLeaves() throws Exception {
		try (Fixture f = new Fixture()) {
			f.mockReviveStand();
			Player opponent = f.opponent();
			Player observer = f.opponent();
			f.startMatch(RoundRules.Mode.ELIMINATION, opponent, 5);
			f.lobby.joinPlayer(observer);
			PbGame game = f.lobby.getGame();
			Player winner = game.getTeam(f.id).getType() == TeamType.EMBER ? f.player : opponent;
			Player loser = winner == f.player ? opponent : f.player;
			GameBoard board = f.boards.constructed().get(1);
			PresentationSnapshots snapshots = f.presentation(winner, loser, observer);
			snapshots.refresh();

			game.damagePlayer(loser, winner, 20);
			assertEquals(GameState.OVER, game.getState());
			var completed = game.roundPresentation();
			assertEquals("Hayatta Ember 1 · Ice 0", completed.score());
			assertEquals("1. " + winner.getName() + " 1/0", completed.top().get(0));
			clearInvocations(board);
			f.lobby.removePlayer(winner, true);
			assertTrue(f.lobby.isSpectating(observer.getUniqueId()));
			assertEquals(completed.score(), game.roundPresentation().score());
			assertEquals("", snapshots.value(observer.getUniqueId(), "round_outcome"));
			snapshots.refresh();
			assertEquals(completed.score(), snapshots.value(observer.getUniqueId(), "round_score"));
			String outcome = "Tur sonucu — " + TeamType.EMBER.displayName;
			assertEquals(outcome, snapshots.value(observer.getUniqueId(), "round_outcome"));
			verify(board).setLine(9, outcome + StringUtil.pad(9));
			assertEquals(completed.top().get(0), snapshots.value(observer.getUniqueId(), "round_top_1"));
			verify(board).setLine(7, Message.UI_ALIVE_PLAYERS.format(1) + StringUtil.pad(7));
			verify(board, never()).setLine(7, Message.UI_ALIVE_PLAYERS.format(0) + StringUtil.pad(7));
			f.verifyStats(winner, 1, 1, 0);
			f.verifyStats(loser, 0, 0, 1);
			assertEquals(1, f.snapshots.get(0).emberScore);
			assertEquals(0, f.snapshots.get(0).iceScore);
		}
	}

	@Test
	public void completedSessionStopFinalizesFrozenRewardsAndSnapshotsOnce() throws Exception {
		try (Fixture f = new Fixture()) {
			Player loser = f.opponent();
			f.startMatch(RoundRules.Mode.TDM, loser);
			PbGame game = f.lobby.getGame();
			game.damagePlayer(loser, f.player, 20);
			assertEquals(GameState.OVER, game.getState());
			Runnable delayed = f.resultsTask.get();
			f.lobby.removePlayer(f.player, true);
			f.lobby.joinPlayer(f.player);
			assertTrue(f.lobby.isSpectating(f.id));
			f.lobby.stopSession();
			delayed.run();
			verify(f.commandTrigger).triggerGameEndCommands();
			verify(f.commandTrigger).triggerPlayerWinCommands(List.of(f.id));
			verify(f.commandTrigger).triggerPlayerLoseCommands(List.of(loser.getUniqueId()));
			f.verifyStats(f.player, 1, 1, 0);
			f.verifyStats(loser, 0, 0, 1);
			var round = f.snapshots.get(0);
			var session = f.snapshots.get(1);
			assertEquals("SESSION", session.kind);
			assertEquals(session.id, round.session);
			assertEquals("ABORTED", session.status);
			assertEquals(1, session.completedRounds);
			var winner = session.participants.stream().filter(row -> row.id.equals(f.id)).findFirst().orElseThrow();
			assertTrue(winner.departed);
			assertEquals(1, winner.kills);
		}
	}

	@Test
	public void departedWinnerRemainsInNormalCompletionRewards() throws Exception {
		try (Fixture f = new Fixture()) {
			Player loser = f.opponent();
			f.startMatch(RoundRules.Mode.TDM, loser);
			f.lobby.getGame().damagePlayer(loser, f.player, 20);
			f.lobby.removePlayer(f.player, true);
			Runnable delayed = f.resultsTask.get();
			delayed.run();
			delayed.run();
			verify(f.commandTrigger).triggerPlayerWinCommands(List.of(f.id));
			f.verifyStats(f.player, 1, 1, 0);
		}
	}

	@Test
	public void rewardCommandCanStopSessionWithoutSkippingOrRepeatingRemainingRewards() throws Exception {
		try (Fixture f = new Fixture()) {
			Player loser = f.opponent();
			f.startMatch(RoundRules.Mode.TDM, loser);
			doAnswer(call -> {
				f.lobby.stopSession();
				return null;
			}).when(f.commandTrigger).triggerGameEndCommands();
			f.lobby.getGame().damagePlayer(loser, f.player, 20);
			Runnable delayed = f.resultsTask.get();
			delayed.run();
			delayed.run();
			verify(f.commandTrigger).triggerGameEndCommands();
			verify(f.commandTrigger).triggerPlayerWinCommands(List.of(f.id));
			verify(f.commandTrigger).triggerPlayerLoseCommands(List.of(loser.getUniqueId()));
			assertEquals(GameState.LOBBYING, f.lobby.getGame().getState());
			f.verifyStats(f.player, 1, 1, 0);
		}
	}

	@Test
	public void rewardDispatchSkipsOfflineRecipientsWithoutQueuingReplay() throws Exception {
		try (Fixture f = new Fixture()) {
			var console = mock(org.bukkit.command.ConsoleCommandSender.class);
			f.bukkit.when(Bukkit::getConsoleSender).thenReturn(console);
			YamlConfiguration commands = new YamlConfiguration();
			commands.set("command-triggers.player-win-commands", List.of("test-win %player%"));
			commands.set("command-triggers.player-lose-commands", List.of("test-lose %player%"));
			CommandTrigger realTrigger = new CommandTrigger();
			realTrigger.loadCommands(commands);
			doAnswer(call -> {
				realTrigger.triggerPlayerWinCommands(call.getArgument(0));
				return null;
			}).when(f.commandTrigger).triggerPlayerWinCommands(any());
			doAnswer(call -> {
				realTrigger.triggerPlayerLoseCommands(call.getArgument(0));
				return null;
			}).when(f.commandTrigger).triggerPlayerLoseCommands(any());
			Player loser = f.opponent();
			f.startMatch(RoundRules.Mode.TDM, loser);
			f.lobby.getGame().damagePlayer(loser, f.player, 20);
			f.listener.onPlayerQuit(new PlayerQuitEvent(f.player, ""));
			when(f.player.isOnline()).thenReturn(false);
			Runnable delayed = f.resultsTask.get();
			delayed.run();
			when(f.player.isOnline()).thenReturn(true);
			f.lobby.joinPlayer(f.player);
			delayed.run();
			f.bukkit.verify(() -> Bukkit.dispatchCommand(console, "test-win tester"), never());
			String loseCommand = "test-lose " + loser.getName();
			f.bukkit.verify(() -> Bukkit.dispatchCommand(console, loseCommand));
			f.verifyStats(f.player, 1, 1, 0);
		}
	}

	@Test
	public void dmTimeoutExcludesDepartedLeaderEvenAfterSpectatorRejoin() throws Exception {
		try (Fixture f = new Fixture()) {
			Player remaining = f.opponent();
			f.startMatch(RoundRules.Mode.DM, remaining, 5);
			PbGame game = f.lobby.getGame();
			game.damagePlayer(remaining, f.player, 20);
			f.lobby.removePlayer(f.player, true);
			f.lobby.joinPlayer(f.player);
			assertTrue(f.lobby.isSpectating(f.id));
			f.runClock(20);
			String outcome = "Tur sonucu — " + remaining.getName();
			verify(f.player).sendMessage(ChatColor.GOLD + outcome);
			GameBoard board = f.boards.constructed().get(1);
			verify(board).setLine(9, outcome + StringUtil.pad(9));
			verify(board, atLeastOnce()).setLine(5, ChatColor.GOLD + "Tüm katılımcılar · İlk3(K/D)");
			PresentationSnapshots snapshots = f.presentation(f.player, remaining);
			snapshots.refresh();
			assertEquals(outcome, snapshots.value(f.id, "round_outcome"));
			assertEquals(outcome, snapshots.value(remaining.getUniqueId(), "round_outcome"));
			assertEquals("1. " + f.player.getName() + " 1/0", snapshots.value(f.id, "round_top_1"));

			Player lateObserver = f.opponent();
			f.lobby.joinPlayer(lateObserver);
			assertTrue(f.lobby.isSpectating(lateObserver.getUniqueId()));
			verify(lateObserver).sendMessage(outcome);

			f.resultsTask.get().run();
			verify(f.commandTrigger).triggerIndividualWinCommands(remaining.getUniqueId());
			verify(f.commandTrigger, never()).triggerIndividualWinCommands(f.id);
			f.verifyStats(f.player, 0, 1, 0);
			f.verifyStats(remaining, 1, 0, 1);
		}
	}

	@Test
	public void overlappingTeamSpawnsStillAllowExactOneVsOne() throws Exception {
		assertDistinctTeamStarts(1);
	}

	@Test
	public void overlappingTeamSpawnsStillAllowExactTwoVsTwo() throws Exception {
		assertDistinctTeamStarts(2);
	}

	private void assertDistinctTeamStarts(int size) throws Exception {
		try (Fixture f = new Fixture()) {
			Location a = new Location(f.world, 20, 5, 0);
			Location b = a.clone().add(4, 0, 0);
			Location c = b.clone().add(4, 0, 0);
			Location d = c.clone().add(4, 0, 0);
			PbArena arena = f.arena(a);
			when(arena.getSpawns(TeamType.EMBER)).thenReturn(size == 1 ? List.of(a, b) : List.of(a, b, c));
			when(arena.getSpawns(TeamType.ICE)).thenReturn(size == 1 ? List.of(a) : List.of(a, d));
			f.lobby.linkArena(arena);
			f.lobby.configure(new RoundRules(RoundRules.Mode.TDM, size, 8, 5, 1, 1, 0), SessionSettings.DEFAULT);
			for (int i = 0; i < 2 * size; i++) f.lobby.joinPlayer(i == 0 ? f.player : f.opponent());
			f.lobby.startGame();
			PbGame game = f.lobby.getGame();
			assertEquals(GameState.COUNTING_DOWN, game.getState());
			java.util.Set<Integer> blocks = new java.util.HashSet<>();
			for (TeamType team : TeamType.values()) {
				List<UUID> ids = game.playerIds().stream().filter(id -> game.getTeam(id).getType() == team)
						.collect(java.util.stream.Collectors.toList());
				assertEquals(size, ids.size());
				for (UUID id : ids) assertTrue(blocks.add(Bukkit.getPlayer(id).getLocation().getBlockX()));
			}
		}
	}

	@Test
	public void stopInsideStartingTeleportReturnsToLobbyAfterOuterTeleport() throws Exception {
		assertStopInsideStartingTeleport(false);
	}

	@Test
	public void stopInsideStartingTeleportPreservesFastRejoin() throws Exception {
		assertStopInsideStartingTeleport(true);
	}

	private void assertStopInsideStartingTeleport(boolean rejoin) throws Exception {
		try (Fixture f = new Fixture()) {
			Player opponent = f.opponent();
			f.configureMatch(RoundRules.Mode.TDM, opponent, 5);
			Object original = f.lobby.getMembership(f.id);
			AtomicReference<Object> replacement = new AtomicReference<>();
			when(f.player.teleport(argThat((Location location) -> location != null && location.getBlockX() >= 20)))
					.thenAnswer(call -> {
						f.lobby.stopSession();
						if (rejoin) {
							f.lobby.removePlayer(f.player, true);
							f.lobby.joinPlayer(f.player);
							replacement.set(f.lobby.getMembership(f.id));
						}
						clearInvocations(f.inventory);
						f.position.set(call.getArgument(0));
						return true;
					});
			f.lobby.startSession();
			assertEquals(f.lobby.getJoinSpawn(), f.position.get());
			assertSame(rejoin ? replacement.get() : original, f.lobby.getMembership(f.id));
			verifyNoInteractions(f.inventory);
			verifyNoInteractions(f.commandTrigger);
			assertTrue(f.snapshots.stream().noneMatch(snapshot -> snapshot.status.equals("COMPLETED")));
			assertTrue(f.snapshots.stream().anyMatch(snapshot -> snapshot.kind.equals("ROUND")
					&& snapshot.status.equals("ABORTED")));
		}
	}

	@Test
	public void stopInsideRespawnTeleportReturnsToLobbyWithoutStaleEquipment() throws Exception {
		try (Fixture f = new Fixture()) {
			Player opponent = f.opponent();
			f.startMatch(RoundRules.Mode.TDM, opponent, 5);
			f.lobby.getGame().damagePlayer(f.player, opponent, 20);
			clearInvocations(f.inventory);
			when(f.player.teleport(argThat((Location location) -> location != null && location.getBlockX() >= 20)))
					.thenAnswer(call -> {
						f.lobby.stopSession();
						clearInvocations(f.inventory);
						f.position.set(call.getArgument(0));
						return true;
					});
			f.resultsTask.get().run();
			assertEquals(f.lobby.getJoinSpawn(), f.position.get());
			verifyNoInteractions(f.inventory);
			verifyNoInteractions(f.commandTrigger);
		}
	}

	@Test
	public void failedLobbyWritesPreserveDiskAndMemoryAndCanBeRetried() throws Exception {
		try (Fixture f = new Fixture()) {
			f.config.when(() -> ConfigUtil.saveAtomically(anyString(), eq("lobbies"), eq(f.plugin))).thenCallRealMethod();
			f.config.when(() -> ConfigUtil.spawnToYmlString(any(), anyBoolean())).thenCallRealMethod();
			f.handler.saveLobby(f.lobby);
			var disk = new File(directory.getRoot(), "lobbies.yml").toPath();
			String previous = java.nio.file.Files.readString(disk);
			File blocked = directory.newFile("blocked");
			when(f.plugin.getDataFolder()).thenReturn(blocked);
			Location spawn = new Location(f.world, 20, 5, 0);
			Location oldJoin = f.lobby.getJoinSpawn();
			Location oldExit = f.lobby.getExitSpawn();
			assertThrows(IllegalStateException.class, () -> f.handler.createLobby("retry", spawn));
			assertThrows(IllegalStateException.class, () -> f.lobby.setJoinSpawn(spawn));
			assertThrows(IllegalStateException.class, () -> f.lobby.setExitSpawn(spawn));
			new LobbySetSpawnCommand(f.handler).execute(f.player, new String[]{"test"});
			new LobbySetExitCommand(f.handler).execute(f.player, new String[]{"test"});
			verify(f.player, times(2)).sendMessage("Ayarlar diske kaydedilemedi.");
			assertNull(f.handler.getLobby("retry"));
			assertEquals(oldJoin, f.lobby.getJoinSpawn());
			assertEquals(oldExit, f.lobby.getExitSpawn());
			assertEquals(previous, java.nio.file.Files.readString(disk));

			when(f.plugin.getDataFolder()).thenReturn(directory.getRoot());
			assertSame(f.handler.createLobby("retry", spawn), f.handler.getLobby("retry"));
			f.lobby.setJoinSpawn(spawn);
			f.lobby.setExitSpawn(spawn);
			YamlConfiguration saved = YamlConfiguration.loadConfiguration(disk.toFile());
			String expected = ConfigUtil.spawnToYmlString(LocationUtil.cleanSpawn(spawn), true);
			assertEquals(expected, saved.getString("lobbies.retry.spawn"));
			assertEquals(expected, saved.getString("lobbies.test.spawn"));
			assertEquals(expected, saved.getString("lobbies.test.exit"));
		}
	}

	@Test
	public void corruptProfileKeepsLobbyAndOtherSlots() throws Exception {
		try (Fixture f = new Fixture()) {
			YamlConfiguration yaml = new YamlConfiguration();
			yaml.set("lobbies.saved.spawn", "spawn");
			yaml.set("lobbies.saved.arenas", List.of());
			yaml.set("lobbies.saved.profiles.1.mode", "INVALID");
			yaml.set("lobbies.saved.profiles.2.mode", "TDM");
			yaml.set("lobbies.saved.profiles.3", "invalid slot");
			f.config.when(() -> ConfigUtil.loadConfig("lobbies", f.plugin)).thenReturn(yaml);
			f.config.when(() -> ConfigUtil.spawnFromYmlString("spawn")).thenReturn(f.origin);
			f.config.when(() -> ConfigUtil.assertKeyExists(any(), anyString())).thenCallRealMethod();
			PbLobbyHandler loaded = new PbLobbyHandler(f.plugin, f.kitHandler, f.commandTrigger);
			loaded.loadLobbies(mock(me.gorgeousone.paintball.arena.PbArenaHandler.class));
			PbLobby lobby = loaded.getLobby("saved");
			assertNotNull(lobby);
			assertNull(lobby.savedProfile(1));
			assertEquals(RoundRules.Mode.TDM, lobby.savedProfile(2).round.mode());
			assertNull(lobby.savedProfile(3));
		}
	}

	@Test
	public void globalSaveReconcilesWaitingLobbyOnce() throws Exception {
		assertMinimumChangeStartsOnce(false);
	}

	@Test
	public void supportedReloadReconcilesWaitingLobbyOnce() throws Exception {
		assertMinimumChangeStartsOnce(true);
	}

	private void assertMinimumChangeStartsOnce(boolean reload) throws Exception {
		try (Fixture f = new Fixture()) {
			ConfigSettings.MIN_PLAYERS = 3;
			f.lobby.linkArena(f.arena(new Location(f.world, 20, 5, 0)));
			f.lobby.joinPlayer(f.player);
			f.lobby.joinPlayer(f.opponent());
			assertNull(f.lobbyTask.get());

			var plugin = mock(me.gorgeousone.paintball.PaintballPlugin.class, CALLS_REAL_METHODS);
			Map<String, Object> fields = Map.of("lobbyHandler", f.handler, "kitHandler", f.kitHandler,
					"commandTrigger", f.commandTrigger);
			for (var entry : fields.entrySet()) {
				Field field = plugin.getClass().getDeclaredField(entry.getKey());
				field.setAccessible(true);
				field.set(plugin, entry.getValue());
			}
			YamlConfiguration old = new YamlConfiguration();
			old.set("game.min-players", 3);
			old.set("game.max-players", 8);
			YamlConfiguration updated = new YamlConfiguration();
			updated.set("game.min-players", 2);
			var loaded = new AtomicReference<YamlConfiguration>(old);
			doAnswer(call -> loaded.get()).when(plugin).getConfig();
			doAnswer(call -> { loaded.set(updated); return null; }).when(plugin).reloadConfig();
			doNothing().when(plugin).saveConfig();
			try (MockedStatic<ConfigSettings> settings = mockStatic(ConfigSettings.class)) {
				settings.when(() -> ConfigSettings.clamp(anyInt(), anyInt(), anyInt())).thenCallRealMethod();
				settings.when(() -> ConfigSettings.loadSettings(updated)).thenAnswer(call -> {
					ConfigSettings.MIN_PLAYERS = updated.getInt("game.min-players");
					return null;
				});
				if (reload) {
					try (MockedStatic<KitType> kitTypes = mockStatic(KitType.class);
						 MockedStatic<TeamType> teamTypes = mockStatic(TeamType.class);
						 MockedStatic<Message> messages = mockStatic(Message.class)) {
						kitTypes.when(KitType::updateLanguage).thenAnswer(call -> null);
						kitTypes.when(KitType::updateItems).thenAnswer(call -> null);
						teamTypes.when(TeamType::values).thenReturn(new TeamType[]{TeamType.EMBER, TeamType.ICE});
						plugin.reload();
					}
				} else plugin.saveTuning(Map.of("game.min-players", 2));
			}
			assertNotNull(f.lobbyTask.get());
			verify(Bukkit.getScheduler(), times(1)).runTaskTimer(eq(f.plugin), any(Runnable.class), eq(0L), eq(20L));
		}
	}


	@Test
	public void timerBarFollowsLobbyPreparationAndMatchUsingOneBar() throws Exception {
		try (Fixture f = new Fixture()) {
			ConfigSettings.COUNTDOWN_SECS = 2;
			Player opponent = f.opponent();
			f.configureMatch(RoundRules.Mode.TDM, opponent, 5, 3);
			BossBar bar = f.onlyTimerBar();
			assertEquals(Set.of(f.player, opponent), Set.copyOf(bar.getPlayers()));
			f.assertTimer("Lobi geri sayımı · 00:02", 1.0);

			Runnable countdown = f.lobbyTask.get();
			countdown.run();
			countdown.run();
			f.assertTimer("Lobi geri sayımı · 00:01", 0.5);
			countdown.run();
			f.assertTimer("Hazırlık · 00:08", 1.0);
			for (int step = 0; step < 10; step++) f.roundTask.get().run();
			f.assertTimer("Hazırlık · 00:07", 7.0 / 8);
			f.runCountdown();
			f.assertTimer("Oynanıyor · 00:03", 1.0);
			f.runClock(20);
			f.assertTimer("Oynanıyor · 00:02", 2.0 / 3);
			assertSame(bar, f.onlyTimerBar());
			assertEquals(Set.of(f.player, opponent), Set.copyOf(bar.getPlayers()));

			f.runClock(40);
			assertEquals(GameState.OVER, f.lobby.getGame().getState());
			assertTrue(bar.getPlayers().isEmpty());
			countdown.run();
			f.roundTask.get().run();
			assertTrue(bar.getPlayers().isEmpty());
		}
	}

	@Test
	public void timerBarFreezesWithSessionAndAttachesLateSpectators() throws Exception {
		try (Fixture f = new Fixture()) {
			f.configureMatch(RoundRules.Mode.TDM, f.opponent(), 5, 3);
			f.lobby.startSession();
			for (int step = 0; step < 10; step++) f.roundTask.get().run();
			f.lobby.pauseSession();
			f.runCountdown();
			f.assertTimer("Hazırlık duraklatıldı · 00:07", 7.0 / 8);
			Player observer = f.opponent();
			f.lobby.joinPlayer(observer);
			BossBar bar = f.onlyTimerBar();
			assertTrue(bar.getPlayers().contains(observer));

			f.lobby.resumeSession();
			f.runCountdown();
			f.runClock(20);
			f.lobby.pauseSession();
			f.runClock(80);
			assertEquals(2, f.lobby.getGame().remainingSeconds());
			f.assertTimer("Duraklatıldı · 00:02", 2.0 / 3);
			f.listener.onPlayerQuit(new PlayerQuitEvent(observer, ""));
			assertFalse(bar.getPlayers().contains(observer));
			assertTrue(bar.getPlayers().contains(f.player));
			f.lobby.resumeSession();
			f.runClock(20);
			f.assertTimer("Oynanıyor · 00:01", 1.0 / 3);

			f.handler.closeLobbies();
			f.runClock(20);
			assertTrue(bar.getPlayers().isEmpty());
		}
	}

	@Test
	public void timerBarClearsWhenPlayerReturnsToSpawnAndLobbyIsDeleted() throws Exception {
		try (Fixture f = new Fixture()) {
			ConfigSettings.COUNTDOWN_SECS = 2;
			Location spawn = f.beginInSpawn();
			Player opponent = f.opponent();
			f.lobby.linkArena(f.arena(new Location(f.world, 20, 5, 0)));
			f.join();
			f.nextTick.get(0).run();
			f.lobby.joinPlayer(opponent);
			BossBar bar = f.onlyTimerBar();
			Runnable cancelled = f.lobbyTask.get();
			f.leave();
			assertFalse(f.lobby.hasPlayer(f.id));
			assertTrue(bar.getPlayers().isEmpty());
			// Model the network sending the player back to Spawn after inventory restoration.
			f.position.set(spawn);
			cancelled.run();
			assertTrue(bar.getPlayers().isEmpty());

			f.join();
			f.nextTick.get(1).run();
			assertEquals(Set.of(f.player, opponent), Set.copyOf(bar.getPlayers()));
			Runnable deleted = f.lobbyTask.get();
			f.handler.deleteLobby(f.lobby);
			deleted.run();
			assertSame(bar, f.onlyTimerBar());
			assertTrue(bar.getPlayers().isEmpty());
		}
	}

	@Test
	public void timerBarClampsProgressAndFormatsMinutes() throws Exception {
		try (Fixture f = new Fixture()) {
			TimerBossBar bar = new TimerBossBar();
			bar.show("Oynanıyor", 65, 60);
			f.assertTimer("Oynanıyor · 01:05", 1.0);
			bar.show("Hazırlık", -1, 8);
			f.assertTimer("Hazırlık · 00:00", 0.0);
			bar.show("Tur arası", 0, 0);
			f.assertTimer("Tur arası · 00:00", 0.0);
		}
	}

	@Test
	public void timerBarKeepsIntermissionProgressAcrossPauseAndResume() throws Exception {
		try (Fixture f = new Fixture()) {
			f.lobby.linkArena(f.arena(new Location(f.world, 20, 5, 0)));
			f.lobby.configure(new RoundRules(RoundRules.Mode.TDM, 0, 4, 5, 1, 1, 0),
					new SessionSettings(2, 4, TeamQueue.Policy.PRESERVE));
			f.lobby.joinPlayer(f.player);
			f.lobby.joinPlayer(f.opponent());
			f.lobby.startSession();
			f.runCountdown();
			f.runClock(20);
			f.resultsTask.get().run();
			f.assertTimer("Tur arası · 00:04", 1.0);
			Runnable intermission = f.lobbyTask.get();
			intermission.run();
			intermission.run();
			f.lobby.pauseSession();
			intermission.run();
			f.assertTimer("Ara duraklatıldı · 00:03", 0.75);
			f.lobby.resumeSession();
			f.assertTimer("Tur arası · 00:03", 0.75);
			f.lobby.stopSession();
			assertTrue(f.onlyTimerBar().getPlayers().isEmpty());
		}
	}

	@Test
	public void resumeFromReturnTeleportKeepsFullConfiguredIntermission() throws Exception {
		try (Fixture f = new Fixture()) {
			f.lobby.linkArena(f.arena(new Location(f.world, 20, 5, 0)));
			f.lobby.configure(new RoundRules(RoundRules.Mode.TDM, 0, 4, 5, 1, 1, 0),
					new SessionSettings(2, 4, TeamQueue.Policy.PRESERVE));
			f.lobby.joinPlayer(f.player);
			Location returnSpawn = f.player.getLocation().clone();
			f.lobby.joinPlayer(f.opponent());
			f.lobby.startSession();
			f.runCountdown();
			f.runClock(20);
			assertEquals(GameState.OVER, f.lobby.getGame().getState());
			f.lobby.pauseSession();

			AtomicBoolean resumedDuringReturn = new AtomicBoolean();
			when(f.player.teleport(eq(returnSpawn))).thenAnswer(call -> {
				assertEquals(GameState.LOBBYING, f.lobby.getGame().getState());
				f.lobby.resumeSession();
				resumedDuringReturn.set(true);
				f.position.set(call.getArgument(0));
				return true;
			});
			f.resultsTask.get().run();
			assertTrue(resumedDuringReturn.get());
			f.assertTimer("Tur arası · 00:04", 1.0);

			Runnable intermission = f.lobbyTask.get();
			for (int remaining = 4; remaining > 0; remaining--) {
				intermission.run();
				assertEquals(GameState.LOBBYING, f.lobby.getGame().getState());
				f.assertTimer("Tur arası · 00:0" + remaining, remaining / 4.0);
			}
			intermission.run();
			assertEquals(GameState.COUNTING_DOWN, f.lobby.getGame().getState());
		}
	}

	@Test
	public void spectatorLeavingFromVisibilityCallbackStaysRemovedAndRestored() throws Exception {
		try (Fixture f = new Fixture()) {
			ItemStack[] original = personalInventory(Material.IRON_HELMET, Material.SHIELD);
			f.contents.set(original);
			Player participant = f.opponent();
			Player opponent = f.opponent();
			f.lobby.linkArena(f.arena(new Location(f.world, 20, 5, 0)));
			f.lobby.configure(new RoundRules(RoundRules.Mode.TDM, 0, 4, 5, 1, 1, 0),
					new SessionSettings(2, 4, TeamQueue.Policy.PRESERVE));
			f.lobby.joinPlayer(participant);
			f.lobby.joinPlayer(opponent);
			f.lobby.startSession();
			f.runCountdown();
			f.lobby.joinPlayer(f.player);
			assertTrue(f.lobby.isSpectating(f.id));
			assertTrue(f.onlyTimerBar().getPlayers().contains(f.player));
			f.runClock(20);
			assertEquals(GameState.OVER, f.lobby.getGame().getState());

			f.bukkit.when(Bukkit::getOnlinePlayers).thenReturn(List.of(participant));
			AtomicBoolean leftDuringPromotion = new AtomicBoolean();
			doAnswer(call -> {
				// Leaving also shows the spectator, so only the first callback removes them.
				if (leftDuringPromotion.compareAndSet(false, true)) f.lobby.removePlayer(f.player, true);
				return null;
			}).when(participant).showPlayer(f.plugin, f.player);

			f.resultsTask.get().run();
			assertTrue(leftDuringPromotion.get());
			assertNull(f.lobby.getMembership(f.id));
			assertFalse(f.lobby.hasPlayer(f.id));
			assertEquals(Set.of(participant.getUniqueId(), opponent.getUniqueId()), f.lobby.getGame().playerIds());
			assertEquals(Set.of(participant, opponent), Set.copyOf(f.onlyTimerBar().getPlayers()));
			assertArrayEquals(original, f.contents.get());
			assertEquals(GameMode.SURVIVAL, f.player.getGameMode());
			assertEquals(f.origin, f.position.get());
			assertFalse(f.backup.exists());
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
		final AtomicReference<Runnable> clockTask = new AtomicReference<>();
		final AtomicReference<Runnable> lobbyTask = new AtomicReference<>();
		final AtomicReference<Runnable> resultsTask = new AtomicReference<>();
		final BukkitScheduler scheduler = mock(BukkitScheduler.class);
		final PluginManager damageEvents = mock(PluginManager.class);
		final List<Runnable> nextTick = new ArrayList<>();
		final List<BukkitTask> nextTickHandles = new ArrayList<>();
		final CommandTrigger commandTrigger = mock(CommandTrigger.class);
		final me.gorgeousone.paintball.PaintballPlugin plugin = mock(me.gorgeousone.paintball.PaintballPlugin.class);
		final me.gorgeousone.paintball.stats.StatsService stats = mock(me.gorgeousone.paintball.stats.StatsService.class);
		final List<me.gorgeousone.paintball.stats.EventSnapshot> snapshots = new java.util.ArrayList<>();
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
		PbLobby lobby;
		final PlayerListener listener;
		final int originalMax = ConfigSettings.MAX_PLAYERS;
		final int originalMin = ConfigSettings.MIN_PLAYERS;
		final int originalCountdown = ConfigSettings.COUNTDOWN_SECS;
		final int originalHealth = ConfigSettings.PLAYER_HEALTH_POINTS;
		final List<BossBar> timerBars = new ArrayList<>();
		final String originalChatAlive = ConfigSettings.CHAT_PREFIX_ALIVE;
		final String originalChatDead = ConfigSettings.CHAT_PREFIX_DEAD;
		final HashMap<Enum<?>, Object> originals = new HashMap<>();

		private me.gorgeousone.paintball.stats.StatsService.Ticket statsTicket() {
			var ticket = mock(me.gorgeousone.paintball.stats.StatsService.Ticket.class);
			doAnswer(submit -> { snapshots.add(submit.getArgument(0)); return null; }).when(ticket).submit(any());
			return ticket;
		}

		Fixture() throws Exception {
			bukkit.when(Bukkit::getPluginManager).thenReturn(damageEvents);
			when(plugin.stats()).thenReturn(stats);
			when(stats.canStart()).thenReturn(true);
			when(stats.reserve()).thenAnswer(call -> statsTicket());
			when(stats.reserveSession()).thenAnswer(call ->
					new me.gorgeousone.paintball.stats.StatsService.SessionTickets(statsTicket(), statsTicket()));
			ConfigSettings.MAX_PLAYERS = 8;
			ConfigSettings.MIN_PLAYERS = 2;
			when(plugin.getDataFolder()).thenReturn(directory.getRoot());
			when(plugin.getLogger()).thenReturn(Logger.getLogger("paintball-test"));
			WorldBorder border = mock(WorldBorder.class);
			when(world.getWorldBorder()).thenReturn(border);
			when(border.isInside(any(Location.class))).thenReturn(true);
			when(world.getBlockAt(any(Location.class))).thenAnswer(call -> {
				Location location = call.getArgument(0);
				Block block = mock(Block.class);
				boolean floor = location.getBlockY() == 4;
				when(block.isPassable()).thenReturn(!floor);
				when(block.getType()).thenReturn(floor ? Material.STONE : Material.AIR);
				return block;
			});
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
			config.when(() -> ConfigUtil.spawnToYmlString(any(), anyBoolean())).thenReturn("spawn");
			bukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
			bukkit.when(() -> Bukkit.createBossBar(anyString(), eq(BarColor.BLUE), eq(BarStyle.SOLID)))
					.thenAnswer(call -> {
						BossBar bar = mock(BossBar.class);
						Set<Player> viewers = new LinkedHashSet<>();
						when(bar.getPlayers()).thenAnswer(view -> List.copyOf(viewers));
						doAnswer(add -> { viewers.add(add.getArgument(0)); return null; }).when(bar).addPlayer(any());
						doAnswer(remove -> { viewers.remove(remove.getArgument(0)); return null; }).when(bar).removePlayer(any());
						doAnswer(clear -> { viewers.clear(); return null; }).when(bar).removeAll();
						timerBars.add(bar);
						return bar;
					});
			when(scheduler.runTask(eq(plugin), any(Runnable.class))).thenAnswer(call -> {
				BukkitTask task = mock(BukkitTask.class);
				nextTick.add(call.getArgument(1));
				nextTickHandles.add(task);
				return task;
			});
			when(scheduler.runTaskTimer(eq(plugin), any(Runnable.class), anyLong(), anyLong())).thenAnswer(call -> {
				long period = call.getArgument(3);
				if (period == 1) clockTask.set(call.getArgument(1));
				else if (period == 2) roundTask.set(call.getArgument(1));
				else lobbyTask.set(call.getArgument(1));
				return mock(BukkitTask.class);
			});
			when(scheduler.runTaskLater(eq(plugin), any(Runnable.class), anyLong())).thenAnswer(call -> {
				resultsTask.set(call.getArgument(1));
				return mock(BukkitTask.class);
			});
			when(player.getUniqueId()).thenReturn(id);
			when(player.hasPermission("paintball.play")).thenReturn(true);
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

		void trackRoundInventory() {
			doAnswer(call -> {
				ItemStack[] updated = contents.get().clone();
				java.util.Arrays.fill(updated, 0, 36, null);
				contents.set(updated);
				return null;
			}).when(inventory).clear();
			doAnswer(call -> {
				ItemStack[] updated = contents.get().clone();
				updated[call.getArgument(0, Integer.class)] = call.getArgument(1);
				contents.set(updated);
				return null;
			}).when(inventory).setItem(anyInt(), nullable(ItemStack.class));
			doAnswer(call -> {
				ItemStack[] updated = contents.get().clone();
				ItemStack[] armor = call.getArgument(0);
				for (int i = 0; i < 4; i++) updated[36 + i] = armor == null ? null : armor[i];
				contents.set(updated);
				return null;
			}).when(inventory).setArmorContents(nullable(ItemStack[].class));
			doAnswer(call -> {
				ItemStack[] updated = contents.get().clone();
				updated[40] = call.getArgument(0);
				contents.set(updated);
				return null;
			}).when(inventory).setItemInOffHand(nullable(ItemStack.class));
		}

		Location beginInSpawn() {
			World spawnWorld = mock(World.class);
			when(spawnWorld.getName()).thenReturn("Spawn");
			when(world.getName()).thenReturn("paintball");
			bukkit.when(() -> Bukkit.getWorld("Spawn")).thenReturn(spawnWorld);
			bukkit.when(() -> Bukkit.getWorld("paintball")).thenReturn(world);
			Location spawn = new Location(spawnWorld, 0, 65, 0);
			position.set(spawn);
			contents.set(personalInventory(Material.IRON_HELMET, Material.SHIELD));
			handler.deleteLobby(lobby);
			lobby = handler.createLobby("Paintball", new Location(world, 0, 65, 0));
			lobby.setExitSpawn(spawn);
			return spawn;
		}

		Runnable openLobbyList() throws Exception {
			Server server = mock(Server.class);
			PluginManager manager = mock(PluginManager.class);
			when(plugin.getServer()).thenReturn(server);
			when(server.getPluginManager()).thenReturn(manager);
			when(server.getScheduler()).thenReturn(scheduler);
			when(plugin.stats()).thenReturn(null);

			Inventory crafting = mock(Inventory.class);
			AtomicReference<Inventory> top = new AtomicReference<>(crafting);
			InventoryView view = mock(InventoryView.class);
			when(view.getTopInventory()).thenAnswer(call -> top.get());
			when(player.getOpenInventory()).thenReturn(view);
			when(player.openInventory(any(Inventory.class))).thenAnswer(call -> {
				top.set(call.getArgument(0));
				return view;
			});
			doAnswer(call -> {
				top.set(crafting);
				return null;
			}).when(player).closeInventory();
			bukkit.when(() -> Bukkit.createInventory(any(InventoryHolder.class), eq(54), anyString()))
					.thenAnswer(call -> {
						Inventory menuInventory = mock(Inventory.class);
						when(menuInventory.getHolder()).thenReturn(call.getArgument(0));
						when(menuInventory.getSize()).thenReturn(54);
						return menuInventory;
					});

			PaintballMenus menus = new PaintballMenus(plugin, handler, mock(PbArenaHandler.class), kitHandler);
			handler.setMenus(menus);
			menus.openPlayer(player);
			ArgumentCaptor<Listener> listener = ArgumentCaptor.forClass(Listener.class);
			verify(manager).registerEvents(listener.capture(), eq(plugin));
			var dispatch = listener.getValue().getClass().getMethod("click", InventoryClickEvent.class);
			dispatch.setAccessible(true);
			InventoryClickEvent click = mock(InventoryClickEvent.class);
			when(click.getView()).thenReturn(view);
			when(click.getClick()).thenReturn(ClickType.LEFT);
			when(click.getWhoClicked()).thenReturn(player);
			when(click.getRawSlot()).thenReturn(10);
			dispatch.invoke(listener.getValue(), click);
			nextTick.get(0).run();
			when(click.getRawSlot()).thenReturn(0);
			return () -> {
				try {
					dispatch.invoke(listener.getValue(), click);
				} catch (ReflectiveOperationException e) {
					throw new AssertionError(e);
				}
			};
		}

		void join() {
			new GameJoinCommand(handler).execute(player, new String[] {"Paintball"});
		}

		void assertWaitingForEntry() {
			assertEquals(lobby.getJoinSpawn(), position.get());
			assertNoEntry();
		}

		void assertNoEntry() {
			assertNull(handler.getLobby(id));
			assertFalse(lobby.hasPlayer(id));
			assertFalse(backup.exists());
			verify(inventory, never()).setContents(any(ItemStack[].class));
		}

		void initializeItem(Enum<?> owner, String name) throws Exception {
			Field field = owner.getClass().getDeclaredField(name);
			field.setAccessible(true);
			// The enum is server-initialized in production.
			originals.put(owner, field.get(owner));
			field.set(owner, new ItemStack(Material.STONE));
		}

		PresentationSnapshots presentation(Player... online) {
			ConfigSettings.CHAT_PREFIX_ALIVE = "%team-color%<%player%>§r";
			ConfigSettings.CHAT_PREFIX_DEAD = "§7Elendi %team-color%<%player%>§r";
			Server server = mock(Server.class);
			when(plugin.getServer()).thenReturn(server);
			when(server.getOnlinePlayers()).thenAnswer(call -> List.of(online));
			return new PresentationSnapshots(plugin, handler, stats);
		}

		ArmorStand mockReviveStand() {
			ArmorStand stand = mock(ArmorStand.class);
			EntityEquipment equipment = mock(EntityEquipment.class);
			UUID standId = UUID.randomUUID();
			when(stand.getEquipment()).thenReturn(equipment);
			when(stand.getLocation()).thenReturn(origin.clone());
			when(stand.getUniqueId()).thenReturn(standId);
			when(world.spawnEntity(any(Location.class), eq(EntityType.ARMOR_STAND))).thenReturn(stand);
			bukkit.when(() -> Bukkit.getEntity(standId)).thenReturn(stand);
			return stand;
		}

		BossBar onlyTimerBar() {
			assertEquals(1, timerBars.size());
			return timerBars.get(0);
		}

		void assertTimer(String title, double progress) {
			BossBar bar = onlyTimerBar();
			ArgumentCaptor<String> titles = ArgumentCaptor.forClass(String.class);
			verify(bar, atLeastOnce()).setTitle(titles.capture());
			assertEquals(title, titles.getValue());
			ArgumentCaptor<Double> amounts = ArgumentCaptor.forClass(Double.class);
			verify(bar, atLeastOnce()).setProgress(amounts.capture());
			assertEquals(progress, amounts.getValue(), 0.000001);
		}

		void configureMatch(RoundRules.Mode mode, Player opponent, int scoreLimit) {
			configureMatch(mode, opponent, scoreLimit, 1);
		}

		void configureMatch(RoundRules.Mode mode, Player opponent, int scoreLimit, int seconds) {
			Location spawn = new Location(world, 20, 5, 0);
			PbArena arena = arena(spawn);
			when(arena.getNeutralSpawns()).thenReturn(List.of(spawn, spawn.clone().add(8, 0, 0)));
			lobby.linkArena(arena);
			lobby.configure(new RoundRules(mode, 0, 4, scoreLimit, seconds, 1, 0),
					new SessionSettings(2, 0, TeamQueue.Policy.PRESERVE));
			lobby.joinPlayer(player);
			lobby.joinPlayer(opponent);
		}

		void addThirdDeathmatchSpawn() {
			PbArena arena = lobby.getArenas().get(0);
			List<Location> spawns = new ArrayList<>(arena.getNeutralSpawns());
			spawns.add(spawns.get(0).clone().add(16, 0, 0));
			when(arena.getNeutralSpawns()).thenReturn(spawns);
		}

		void startMatch(RoundRules.Mode mode, Player opponent) {
			startMatch(mode, opponent, 1);
		}

		void startMatch(RoundRules.Mode mode, Player opponent, int scoreLimit) {
			configureMatch(mode, opponent, scoreLimit);
			lobby.startSession();
			runCountdown();
		}

		void verifyStats(Player recipient, int wins, int kills, int deaths) {
			var rounds = snapshots.stream().filter(e -> e.kind.equals("ROUND") && e.status.equals("COMPLETED"))
					.collect(java.util.stream.Collectors.toList());
			assertEquals(1, rounds.size());
			var row = rounds.get(0).participants.stream().filter(p -> p.id.equals(recipient.getUniqueId()))
					.findFirst().orElseThrow();
			assertEquals(1, row.games);
			assertEquals(wins, row.wins);
			assertEquals(kills, row.kills);
			assertEquals(deaths, row.deaths);
		}

		void runCountdown() {
			for (int tick = 0; tick < 80; tick++) roundTask.get().run();
		}

		void runClock(int ticks) {
			for (int tick = 0; tick < ticks; tick++) clockTask.get().run();
		}

		Player opponent() {
			Player other = mock(Player.class);
			UUID otherId = UUID.randomUUID();
			AtomicReference<Location> location = new AtomicReference<>(new Location(world, 24, 5, 0));
			AtomicReference<GameMode> otherMode = new AtomicReference<>(GameMode.SURVIVAL);
			PlayerInventory otherInventory = mock(PlayerInventory.class);
			when(other.getUniqueId()).thenReturn(otherId);
			when(other.getName()).thenReturn("p-" + otherId.toString().substring(0, 8));
			when(other.getWorld()).thenReturn(world);
			when(other.getLocation()).thenAnswer(call -> location.get());
			when(other.getInventory()).thenReturn(otherInventory);
			when(other.getGameMode()).thenAnswer(call -> otherMode.get());
			doAnswer(call -> { otherMode.set(call.getArgument(0)); return null; }).when(other).setGameMode(any());
			when(other.getAttribute(Attribute.GENERIC_MAX_HEALTH)).thenReturn(mock(AttributeInstance.class));
			when(otherInventory.getSize()).thenReturn(41);
			when(otherInventory.getContents()).thenReturn(new ItemStack[41]);
			when(other.isOnline()).thenReturn(true);
			when(other.teleport(any(Location.class))).thenAnswer(call -> {
				location.set(call.getArgument(0));
				return true;
			});
			bukkit.when(() -> Bukkit.getPlayer(otherId)).thenReturn(other);
			bukkit.when(() -> Bukkit.getOfflinePlayer(otherId)).thenReturn(other);
			when(kitHandler.getKitType(otherId)).thenReturn(KitType.RIFLE);
			return other;
		}

		PbArena arena(Location spawn) {
			PbArena arena = mock(PbArena.class);
			for (TeamType team : TeamType.values()) when(arena.getSpawns(team)).thenReturn(List.of(spawn));
			when(arena.getSpacedName()).thenReturn("test");
			when(arena.isIdle()).thenReturn(true);
			when(arena.getSpawns(TeamType.ICE)).thenReturn(List.of(spawn.clone().add(8, 0, 0)));
			return arena;
		}

		void leave(String... args) {
			new GameLeaveCommand(handler).onCommand(player, args);
		}

		@Override public void close() throws Exception {
			ConfigSettings.MAX_PLAYERS = originalMax;
			ConfigSettings.MIN_PLAYERS = originalMin;
			ConfigSettings.COUNTDOWN_SECS = originalCountdown;
			ConfigSettings.PLAYER_HEALTH_POINTS = originalHealth;
			ConfigSettings.CHAT_PREFIX_ALIVE = originalChatAlive;
			ConfigSettings.CHAT_PREFIX_DEAD = originalChatDead;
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
