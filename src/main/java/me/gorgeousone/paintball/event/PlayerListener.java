package me.gorgeousone.paintball.event;

import me.gorgeousone.paintball.game.GameState;
import me.gorgeousone.paintball.game.PbGame;
import me.gorgeousone.paintball.game.PbLobby;
import me.gorgeousone.paintball.game.PbLobbyHandler;
import me.gorgeousone.paintball.kit.PbKitHandler;
import me.gorgeousone.paintball.team.PbTeam;
import me.gorgeousone.paintball.util.ItemUtil;
import me.gorgeousone.paintball.util.LocationUtil;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityRegainHealthEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.player.PlayerExpChangeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.UUID;

/**
 * Listener to cancel survival related events for players in lobbies and games.
 * Also handles players joining and leaving the server regarding inventory saving.
 */
public class PlayerListener implements Listener {
	
	private final JavaPlugin plugin;
	private final PbLobbyHandler lobbyHandler;
	private final PbKitHandler kitHandler;
	
	public PlayerListener(JavaPlugin plugin, PbLobbyHandler lobbyHandler, PbKitHandler kitHandler) {
		this.plugin = plugin;
		this.lobbyHandler = lobbyHandler;
		this.kitHandler = kitHandler;
	}
	
	@EventHandler
	public void onPlayerDamage(EntityDamageEvent event) {
		if (!(event.getEntity() instanceof Player)) {
			return;
		}
		Player player = (Player) event.getEntity();
		EntityDamageEvent.DamageCause dmgCause = event.getCause();
		PbLobby lobby = lobbyHandler.getLobby(player.getUniqueId());
		
		if (lobby == null || !lobby.hasPlayer(player.getUniqueId()) || (dmgCause == EntityDamageEvent.DamageCause.CUSTOM && !lobby.isSpectating(player.getUniqueId()))) {
			return;
		}
		event.setCancelled(true);
		
		if (dmgCause != EntityDamageEvent.DamageCause.VOID) {
			return;
		}
		PbGame game = lobby.getGame();
		
		UUID id = player.getUniqueId();
		Object membership = lobby.getMembership(id);
		long round = game.getRoundId();
		GameState state = game.getState();
		Location destination;
		if (lobby.isSpectating(id)) {
			destination = lobby.getSpectatorSpawn();
		} else if (state == GameState.LOBBYING) {
			destination = lobby.getJoinSpawn();
		} else {
			PbTeam team = game.getTeam(id);
			if (team == null) return;
			destination = game.getPlayedArena().getSpawns(team.getType()).get(0);
		}
		LocationUtil.tpTick(player, destination, plugin,
				() -> lobby.hasMembership(id, membership) && game.getRoundId() == round && game.getState() == state);
	}
	
	@EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
	public void onOwnedWorldChange(PlayerTeleportEvent event) {
		if (event.getTo() == null || event.getFrom().getWorld().equals(event.getTo().getWorld())) return;
		Player player = event.getPlayer();
		PbLobby lobby = lobbyHandler.getLobby(player.getUniqueId());
		if (lobby == null) return;
		boolean marked = player.hasMetadata(LocationUtil.TELEPORT_MARKER);
		if (lobby.getMembership(player.getUniqueId()) == null && marked && ItemUtil.isRestoring(player.getUniqueId())) return;
		event.setCancelled(true);
		if (!marked) {
			player.sendMessage("Use /pb leave before changing worlds.");
		}
	}

	@EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
	public void onOwnedPortal(PlayerPortalEvent event) {
		onOwnedWorldChange(event);
	}

	@EventHandler
	public void onSpectatorTeleport(PlayerTeleportEvent event) {
		if (event.getCause() != PlayerTeleportEvent.TeleportCause.SPECTATE) return;
		UUID id = event.getPlayer().getUniqueId();
		PbLobby lobby = lobbyHandler.getLobby(id);
		if (lobby != null && lobby.isSpectating(id)) event.setCancelled(true);
	}

	@EventHandler
	public void onPlayerHeal(EntityRegainHealthEvent event) {
		if (!(event.getEntity() instanceof Player)) {
			return;
		}
		Player player = (Player) event.getEntity();
		
		if (lobbyHandler.isPlaying(player.getUniqueId())) {
			event.setCancelled(true);
		}
	}
	
	@EventHandler
	public void onPlayerHunger(FoodLevelChangeEvent event) {
		if (!(event.getEntity() instanceof Player)) {
			return;
		}
		Player player = (Player) event.getEntity();
		
		if (lobbyHandler.isPlaying(player.getUniqueId())) {
			event.setCancelled(true);
		}
	}
	
	@EventHandler
	public void onPlayerExpGain(PlayerExpChangeEvent event) {
		Player player = event.getPlayer();
		
		if (lobbyHandler.isPlaying(player.getUniqueId())) {
			event.setAmount(0);
		}
	}
	
	@EventHandler(priority = EventPriority.MONITOR)
	public void onPlayerJoin(PlayerJoinEvent event) {
		ItemUtil.loadPlayerBackup(event.getPlayer(), plugin, true);
		for (PbLobby lobby : lobbyHandler.getLobbies()) lobby.hideSpectatorsFrom(event.getPlayer());
	}
	
	@EventHandler(priority = EventPriority.LOWEST)
	public void onPlayerQuit(PlayerQuitEvent event) {
		Player player = event.getPlayer();
		UUID playerId = player.getUniqueId();
		PbLobby lobby = lobbyHandler.getLobby(playerId);
		if (lobby != null) {
			lobby.removePlayer(player, true);
		} else {
			try {
				kitHandler.removePlayer(playerId);
			} finally {
				ItemUtil.loadPlayerBackup(player, plugin, true);
			}
		}
	}
}
