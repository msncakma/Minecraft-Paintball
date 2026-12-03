package me.gorgeousone.paintball.event;

import me.gorgeousone.paintball.game.PbLobbyHandler;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerPickupItemEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;

/**
 * Listener to cancel inventory changes by players in lobbies and game.
 */
public class InventoryListener implements Listener {
	
	private final PbLobbyHandler lobbyHandler;
	
	public InventoryListener(PbLobbyHandler lobbyHandler) {
		this.lobbyHandler = lobbyHandler;
	}
	
	@EventHandler
	public void onPickup(PlayerPickupItemEvent event) {
		Player player = event.getPlayer();
		
		if (lobbyHandler.isPlaying(player.getUniqueId())) {
			event.setCancelled(true);
		}
	}
	
	@EventHandler
	public void onItemDrop(PlayerDropItemEvent event) {
		Player player = event.getPlayer();
		
		if (lobbyHandler.isPlaying(player.getUniqueId())) {
			event.setCancelled(true);
		}
	}
	
	@EventHandler
	public void onHandSwap(PlayerSwapHandItemsEvent event) {
		Player player = event.getPlayer();
		
		if (lobbyHandler.isPlaying(player.getUniqueId())) {
			event.setCancelled(true);
		}
	}
	
	@EventHandler
	public void onInventoryDrag(InventoryDragEvent event) {
		if (lobbyHandler.isPlaying(event.getWhoClicked().getUniqueId())) event.setCancelled(true);
	}

	@EventHandler
	public void onInventoryEdit(InventoryClickEvent event) {
		HumanEntity entity = event.getWhoClicked();
		
		if (!(entity instanceof Player)) {
			return;
		}
		if (lobbyHandler.getLobby(entity.getUniqueId()) != null) event.setCancelled(true);
	}
}
