package me.gorgeousone.paintball.event;

import me.gorgeousone.paintball.game.GameState;
import me.gorgeousone.paintball.game.PbGame;
import me.gorgeousone.paintball.game.PbLobbyHandler;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerTeleportEvent;

/**
 * Limits movement during countdowns, pauses and respawn waits.
 */
public class MovementListener implements Listener {
	
	private final PbLobbyHandler lobbyHandler;
	
	public MovementListener(PbLobbyHandler lobbyHandler) {
		this.lobbyHandler = lobbyHandler;
	}
	
	@EventHandler
	public void onMove(PlayerMoveEvent event) {
		Player player = event.getPlayer();
		PbGame game = lobbyHandler.getGame(player.getUniqueId());
		
		Location to = event.getTo();
		if (game == null || to == null || event instanceof PlayerTeleportEvent) return;
		GameState state = game.getState();
		boolean waitingForRespawn = game.getRules().respawns()
				&& (state == GameState.RUNNING || state == GameState.OVER)
				&& !game.isAlive(player.getUniqueId());
		if (waitingForRespawn || state == GameState.COUNTING_DOWN || game.isPaused()) {
			Location from = event.getFrom();
			to.setX(from.getX());
			if (waitingForRespawn) to.setY(from.getY());
			to.setZ(from.getZ());
			event.setTo(to);
		}
	}
}
