package me.gorgeousone.paintball.event;

import me.gorgeousone.paintball.game.PbGame;
import me.gorgeousone.paintball.game.GameState;
import me.gorgeousone.paintball.game.PbLobby;
import me.gorgeousone.paintball.game.PbLobbyHandler;
import me.gorgeousone.paintball.kit.PbKitHandler;
import me.gorgeousone.paintball.util.LocationUtil;
import org.bukkit.Location;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.ThrownPotion;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PotionSplashEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;

import java.util.Collection;
import java.util.UUID;

/**
 * Listener to handle gun shots and revive potion splashes in games.
 */
public class ProjectileListener implements Listener {
	
	private final JavaPlugin plugin;
	private final PbLobbyHandler lobbyHandler;
	
	public ProjectileListener(JavaPlugin plugin, PbLobbyHandler lobbyHandler) {
		this.plugin = plugin;
		this.lobbyHandler = lobbyHandler;
	}
	
	@EventHandler
	public void onProjectileHit(ProjectileHitEvent event) {
		Projectile projectile = event.getEntity();
		
		if (projectile instanceof ThrownPotion || !(projectile.getShooter() instanceof Player)) {
			return;
		}
		Player shooter = (Player) projectile.getShooter();
		UUID playerId = shooter.getUniqueId();
		PbGame game = lobbyHandler.getGame(playerId);
		if (game == null || !game.consumeProjectile(projectile)) {
			return;
		}
		//remove ender pearls to prevent teleport
		//in 1.21.ish cancelling ender pearl tp still resets movement velocity
		projectile.remove();
		int bulletDmg = getBulletDmg(projectile);
		if (game.getState() != GameState.RUNNING || game.getTeam(playerId) == null) return;
		
		if (event.getHitBlock() != null) {
			game.getTeam(playerId).paintBlock(event.getHitBlock());
			return;
		}
		if (!(event.getHitEntity() instanceof Player)) {
			return;
		}
		Player target = (Player) event.getHitEntity();
		
		if (lobbyHandler.getGame(target.getUniqueId()) == game) {
			game.damagePlayer(target, shooter, bulletDmg);
		}
	}
	
	@EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
	public void onPotionLaunch(ProjectileLaunchEvent event) {
		if (event.isCancelled() || !(event.getEntity() instanceof ThrownPotion)) return;
		ThrownPotion potion = (ThrownPotion) event.getEntity();
		if (!(potion.getShooter() instanceof Player) || !PbKitHandler.getWaterBombs().isSimilar(potion.getItem())) return;
		Player shooter = (Player) potion.getShooter();
		PbGame game = lobbyHandler.getGame(shooter.getUniqueId());
		if (game != null && game.getState() == GameState.RUNNING && game.getTeam(shooter.getUniqueId()) != null) {
			game.trackProjectile(potion);
		}
	}

	@EventHandler(ignoreCancelled = true)
	public void onPotionSplash(PotionSplashEvent event) {
		ThrownPotion potion = event.getPotion();
		
		if (!(potion.getShooter() instanceof Player)) {
			return;
		}
		Player player = (Player) potion.getShooter();
		PbGame game = lobbyHandler.getGame(player.getUniqueId());
		
		if (event.isCancelled() || game == null || !game.consumeProjectile(potion)) return;
		long round = game.getRoundId();
		for (Entity entity : getEffectedEntities(potion)) {
			if (game.getRoundId() != round || game.getState() != GameState.RUNNING
					|| lobbyHandler.getGame(player.getUniqueId()) != game || game.getTeam(player.getUniqueId()) == null) return;
			if (entity instanceof Player) {
				game.healPlayer((Player) entity, player);
			} else if (entity instanceof ArmorStand) {
				game.revivePlayer((ArmorStand) entity, player);
			}
		}
	}
	
	int getBulletDmg(Projectile bullet) {
		String bulletName = bullet.getCustomName();
		
		if (bulletName == null) {
			return 0;
		}
		try {
			return Integer.parseInt(bulletName);
		} catch (NumberFormatException e) {
			return 0;
		}
	}
	
	@EventHandler(ignoreCancelled = true)
	public void onPearlTeleport(PlayerTeleportEvent event) {
		if (event.getCause() == PlayerTeleportEvent.TeleportCause.ENDER_PEARL
				&& lobbyHandler.getLobby(event.getPlayer().getUniqueId()) != null) {
			event.setCancelled(true);
		}
	}

	@EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
	public void onExternalTeleport(PlayerTeleportEvent event) {
		Player player = event.getPlayer();
		if (player.hasMetadata(LocationUtil.TELEPORT_MARKER)) return;
		UUID id = player.getUniqueId();
		PbLobby lobby = lobbyHandler.getLobby(id);
		Location from = event.getFrom();
		Location to = event.getTo();
		if (lobby == null || to == null) return;
		boolean changesWorld = !from.getWorld().equals(to.getWorld());
		if (!changesWorld && (event.getCause() != PlayerTeleportEvent.TeleportCause.PLUGIN
				|| from.distanceSquared(to) <= 100)) return;

		Object membership = lobby.getMembership(id);
		new BukkitRunnable() {
			@Override
			public void run() {
				if (player.isOnline() && !event.isCancelled() && lobby.hasMembership(id, membership)) {
					lobby.removePlayer(player, false);
				}
			}
		}.runTask(plugin);
	}

	/**
	 * Custom method to get all entities effected by a thrown potion.
	 * Because there were some issues with armorstands not being included in the event.getAffectedEntities() method(?)
	 */
	private Collection<Entity> getEffectedEntities(ThrownPotion potion) {
		Location pos = potion.getLocation();
		Collection<Entity> entities = new java.util.ArrayList<>(pos.getWorld().getNearbyEntities(pos, 4, 2, 4));
		entities.remove(potion);
		return entities;
	}
}
