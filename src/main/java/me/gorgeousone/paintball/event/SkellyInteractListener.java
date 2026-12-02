package me.gorgeousone.paintball.event;

import me.gorgeousone.paintball.equipment.Equipment;
import me.gorgeousone.paintball.equipment.IngameEquipment;
import me.gorgeousone.paintball.equipment.SlotClickEvent;
import me.gorgeousone.paintball.game.GameState;
import me.gorgeousone.paintball.game.PbGame;
import me.gorgeousone.paintball.game.PbLobby;
import me.gorgeousone.paintball.kit.PbKitHandler;
import org.bukkit.inventory.EquipmentSlot;
import me.gorgeousone.paintball.game.PbLobbyHandler;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Player;
import org.bukkit.entity.ThrownPotion;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

import java.util.UUID;

/**
 * Listener to manually throw water bombs when right-clicking a skelly.
 * Because splash potions only get thrown when right-clicking the air and that's unintuitive.
 */
public class SkellyInteractListener implements Listener {
	
	private final PbLobbyHandler lobbyHandler;
	
	public SkellyInteractListener(PbLobbyHandler lobbyHandler) {
		this.lobbyHandler = lobbyHandler;
	}
	
	@EventHandler
	public void onSpectatorInteract(PlayerInteractEntityEvent event) {
		UUID id = event.getPlayer().getUniqueId();
		PbLobby lobby = lobbyHandler.getLobby(id);
		if (lobby != null && lobby.isSpectating(id)) event.setCancelled(true);
	}

	@EventHandler(ignoreCancelled = true)
	public void onEntityInteract(PlayerInteractAtEntityEvent event) {
		if (event.isCancelled() || event.getHand() != EquipmentSlot.HAND || !(event.getRightClicked() instanceof ArmorStand)) {
			return;
		}
		Player player = event.getPlayer();
		UUID playerId = player.getUniqueId();
		PbLobby lobby = lobbyHandler.getLobby(playerId);
		
		if (lobby == null) {
			return;
		}
		event.setCancelled(true);
		PbGame game = lobbyHandler.getGame(playerId);
		if (game == null || game.getState() != GameState.RUNNING) return;
		Equipment equip = lobby.getEquip();
		
		if (equip == null) {
			return;
		}
		PlayerInventory inv = player.getInventory();
		int slot = inv.getHeldItemSlot();
		
		//TODO i dont think this is good at all
		if (slot != IngameEquipment.WATER_BOMB_SLOT) {
			return;
		}
		ItemStack heldItem = inv.getItem(slot);
		if (heldItem == null || !PbKitHandler.getWaterBombs().isSimilar(heldItem)) return;
		SlotClickEvent clickEvent = equip.onClickSlot(player, slot, heldItem);
		if (clickEvent == null || clickEvent.isCancelled()) return;

		Object membership = lobby.getMembership(playerId);
		long round = game.getRoundId();
		ThrownPotion waterBomb = player.launchProjectile(ThrownPotion.class);
		// Bukkit fires ProjectileLaunchEvent before returning the newly spawned entity.
		if (!waterBomb.isValid() || waterBomb.isDead()) return;
		if (!player.isOnline() || !lobby.hasMembership(playerId, membership)
				|| game.getRoundId() != round || game.getState() != GameState.RUNNING
				|| !heldItem.equals(inv.getItem(slot))) {
			waterBomb.remove();
			return;
		}
		waterBomb.setItem(heldItem);
		game.trackProjectile(waterBomb);
		int remaining = heldItem.getAmount() - 1;
		if (remaining == 0) {
			inv.setItem(slot, null);
		} else {
			heldItem.setAmount(remaining);
			inv.setItem(slot, heldItem);
		}
	}
}
