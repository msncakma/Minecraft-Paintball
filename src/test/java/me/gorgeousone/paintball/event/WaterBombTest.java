package me.gorgeousone.paintball.event;

import me.gorgeousone.paintball.equipment.Equipment;
import me.gorgeousone.paintball.equipment.SlotClickEvent;
import me.gorgeousone.paintball.game.GameState;
import me.gorgeousone.paintball.game.PbGame;
import me.gorgeousone.paintball.game.PbLobby;
import me.gorgeousone.paintball.game.PbLobbyHandler;
import me.gorgeousone.paintball.kit.PbKitHandler;
import me.gorgeousone.paintball.team.PbTeam;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Player;
import org.bukkit.entity.ThrownPotion;
import org.bukkit.event.entity.PotionSplashEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.util.Vector;
import org.junit.Test;
import org.mockito.MockedStatic;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.*;

public class WaterBombTest {

	@Test
	public void naturalHitLeavesBombForExactlyOneSplash() {
		try (Fixture f = new Fixture()) {
			f.listener.onPotionLaunch(new ProjectileLaunchEvent(f.potion));
			f.listener.onProjectileHit(new ProjectileHitEvent(f.potion));
			f.splash();
			f.splash();
			verify(f.game).revivePlayer(f.stand, f.player);
			verify(f.potion, never()).remove();
		}
	}

	@Test
	public void cancelledNaturalLaunchCannotRegisterOrSplash() {
		try (Fixture f = new Fixture()) {
			ProjectileLaunchEvent launch = new ProjectileLaunchEvent(f.potion);
			launch.setCancelled(true);
			f.listener.onPotionLaunch(launch);
			f.splash();
			verify(f.game, never()).trackProjectile(any());
			verify(f.game, never()).revivePlayer(any(), any());
		}
	}

	@Test
	public void standClickRegistersAfterSettingItemAndConsumesOne() {
		try (Fixture f = new Fixture()) {
			f.click(false, false);
			f.splash();
			verify(f.game).revivePlayer(f.stand, f.player);
			verify(f.item).setAmount(2);
		}
	}

	@Test
	public void cancelledStandLaunchDoesNotConsumeOrRegister() {
		try (Fixture f = new Fixture()) {
			f.click(true, false);
			f.splash();
			verify(f.item, never()).setAmount(anyInt());
			verify(f.game, never()).trackProjectile(any());
		}
	}

	@Test
	public void launchReturningFromPreviousRoundCannotRegisterOrConsume() {
		try (Fixture f = new Fixture()) {
			f.click(false, true);
			f.splash();
			verify(f.item, never()).setAmount(anyInt());
			verify(f.game, never()).trackProjectile(any());
		}
	}

	private static class Fixture implements AutoCloseable {
		final PbLobbyHandler handler = mock(PbLobbyHandler.class);
		final PbLobby lobby = mock(PbLobby.class);
		final PbGame game = mock(PbGame.class);
		final Player player = mock(Player.class);
		final ArmorStand stand = mock(ArmorStand.class);
		final ThrownPotion potion = mock(ThrownPotion.class);
		final ItemStack item = mock(ItemStack.class);
		final ProjectileListener listener = new ProjectileListener(null, handler);
		final MockedStatic<PbKitHandler> kits = mockStatic(PbKitHandler.class);
		boolean tracked;

		Fixture() {
			UUID id = UUID.randomUUID();
			when(player.getUniqueId()).thenReturn(id);
			when(handler.getLobby(id)).thenReturn(lobby);
			when(handler.getGame(id)).thenReturn(game);
			when(lobby.getGame()).thenReturn(game);
			when(lobby.getMembership(id)).thenReturn(this);
			when(lobby.hasMembership(id, this)).thenReturn(true);
			when(game.getState()).thenReturn(GameState.RUNNING);
			when(game.getTeam(id)).thenReturn(mock(PbTeam.class));
			when(player.isOnline()).thenReturn(true);
			when(potion.getShooter()).thenReturn(player);
			when(potion.isValid()).thenReturn(true);
			when(potion.getItem()).thenReturn(item);
			when(item.isSimilar(item)).thenReturn(true);
			when(item.getAmount()).thenReturn(3);
			kits.when(PbKitHandler::getWaterBombs).thenReturn(item);
			doAnswer(call -> { tracked = true; return null; }).when(game).trackProjectile(potion);
			when(game.consumeProjectile(potion)).thenAnswer(call -> {
				boolean result = tracked;
				tracked = false;
				return result;
			});
			World world = mock(World.class);
			Location position = new Location(world, 0, 0, 0);
			when(potion.getLocation()).thenReturn(position);
			when(world.getNearbyEntities(position, 4, 2, 4)).thenReturn(new ArrayList<>(List.of(stand)));
		}

		void click(boolean cancelled, boolean stale) {
			PlayerInventory inventory = mock(PlayerInventory.class);
			Equipment equipment = mock(Equipment.class);
			when(lobby.getEquip()).thenReturn(equipment);
			when(player.getInventory()).thenReturn(inventory);
			when(inventory.getHolder()).thenReturn(player);
			when(inventory.getHeldItemSlot()).thenReturn(1);
			when(inventory.getItem(1)).thenReturn(item);
			when(equipment.onClickSlot(eq(player), eq(1), nullable(ItemStack.class))).thenReturn(new SlotClickEvent(player, 1, item));
			when(player.launchProjectile(ThrownPotion.class)).thenAnswer(call -> {
				when(potion.getItem()).thenReturn(null);
				ProjectileLaunchEvent launch = new ProjectileLaunchEvent(potion);
				launch.setCancelled(cancelled);
				if (!cancelled) listener.onPotionLaunch(launch);
				when(potion.isValid()).thenReturn(!cancelled);
				if (stale) when(game.getRoundId()).thenReturn(1L);
				return potion;
			});
			doAnswer(call -> { when(potion.getItem()).thenReturn(item); return null; }).when(potion).setItem(item);
			new SkellyInteractListener(handler).onEntityInteract(
					new PlayerInteractAtEntityEvent(player, stand, new Vector(), EquipmentSlot.HAND));
		}

		void splash() {
			listener.onPotionSplash(new PotionSplashEvent(potion, java.util.Map.of()));
		}

		@Override public void close() { kits.close(); }
	}
}
