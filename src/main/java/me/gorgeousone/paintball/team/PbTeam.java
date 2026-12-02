package me.gorgeousone.paintball.team;

import me.gorgeousone.paintball.Message;
import me.gorgeousone.paintball.game.PbGame;
import me.gorgeousone.paintball.game.GameState;
import me.gorgeousone.paintball.kit.KitType;
import me.gorgeousone.paintball.kit.PbKitHandler;
import me.gorgeousone.paintball.util.LocationUtil;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffectType;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * Holds player health, loadouts and visibility for a round's combat group.
 * DM uses a neutral group. The round policy governs team scoring, revives and respawns.
 */
public class PbTeam {
	
	private final TeamType teamType;
	private final JavaPlugin plugin;
	private final PbKitHandler kitHandler;
	private final PbGame game;
	private final ItemStack[] teamArmorSet;
	private final Set<UUID> players;
	private final Set<UUID> alivePlayers;
	private final Map<UUID, Integer> playerHealth;
	private int maxHealthPoints;
	
	private final Map<UUID, List<Integer>> uncoloredArmorSlots;
	//key: armorstand, value: player
	private final Map<UUID, UUID> reviveSkellies;
	private final Random rng = new Random();
	
	public PbTeam(TeamType teamType, PbGame game, JavaPlugin plugin, PbKitHandler kitHandler) {
		this.teamType = teamType;
		this.game = game;
		this.plugin = plugin;
		this.kitHandler = kitHandler;
		this.players = new HashSet<>();
		this.alivePlayers = new HashSet<>();
		this.playerHealth = new HashMap<>();
		this.uncoloredArmorSlots = new HashMap<>();
		this.reviveSkellies = new HashMap<>();
		this.teamArmorSet = teamType == null ? TeamUtil.createColoredArmoSet(Color.GRAY, "Deathmatch")
				: TeamUtil.createColoredArmoSet(teamType.armorColor, ChatColor.WHITE + Message.UI_TEAM + " " + teamType.displayName);
	}
	
	public void startGame(List<Location> spawns, int maxHealthPoints) {
		this.maxHealthPoints = maxHealthPoints;
		long round = game.getRoundId();
		int i = 0;
		for (UUID playerId : getPlayers()) {
			if (!ownsRoundPlayer(playerId, round)) continue;
			Player player = Bukkit.getPlayer(playerId);
			if (player == null) throw new IllegalStateException("Paintball player went offline.");
			boolean teleported = LocationUtil.tpWithinWorld(player, spawns.get(i++ % spawns.size()),
					() -> ownsRoundPlayer(playerId, round));
			if (!ownsRoundPlayer(playerId, round) || !player.isOnline()) continue;
			if (!teleported) throw new IllegalStateException("Could not teleport a player to the Paintball arena.");
			alivePlayers.add(playerId);
			healPlayer(player);
			equipPlayer(player, round);
		}
	}

	public boolean ownsRoundPlayer(UUID id, long round) {
		return game.getRoundId() == round && game.hasPlayer(id) && players.contains(id);
	}

	public long getRoundId() {
		return game.getRoundId();
	}

	public void trackProjectile(Projectile projectile) {
		game.trackProjectile(projectile);
	}

	public TeamType getType() {
		return teamType;
	}
	
	public Set<UUID> getPlayers() {
		return new HashSet<>(players);
	}
	
	public int size() {
		return players.size();
	}
	
	public boolean hasPlayer(UUID playerId) {
		return players.contains(playerId);
	}
	
	public Set<UUID> getAlivePlayers() {
		return new HashSet<>(alivePlayers);
	}
	
	public boolean isAlive(UUID playerId) {
		return alivePlayers.contains(playerId);
	}
	
	public void addPlayer(Player player) {
		UUID playerId = player.getUniqueId();
		players.add(playerId);
		if (teamType != null) Message.TEAM_JOIN.send(player, teamType.displayName);
	}
	
	public void removePlayer(UUID playerId) {
		if (!players.contains(playerId)) {
			throw new IllegalArgumentException("Can't remove player with id: " + playerId + ". They are not in this team.");
		}
		Player player = Bukkit.getPlayer(playerId);
		if (player != null) clean("departing player " + playerId, () -> clearRoundState(player));
		
		players.remove(playerId);
		alivePlayers.remove(playerId);
		playerHealth.remove(playerId);
		uncoloredArmorSlots.remove(playerId);
		UUID skellyId = getReviveSkellyId(playerId);
		
		if (skellyId != null) {
			reviveSkellies.remove(skellyId);
			clean("revive stand", () -> removeEntity(skellyId));
		}
		if (alivePlayers.isEmpty()) {
			game.onTeamKill(this);
		}
	}
	
	public void reset() {
		Set<UUID> formerPlayers = getPlayers();
		Set<UUID> stands = new HashSet<>(reviveSkellies.keySet());
		players.clear();
		playerHealth.clear();
		alivePlayers.clear();
		uncoloredArmorSlots.clear();
		reviveSkellies.clear();

		for (UUID id : formerPlayers) {
			clean("kit state", () -> kitHandler.clearKitState(id));
			clean("player round state", () -> {
				Player player = Bukkit.getPlayer(id);
				if (player == null || !game.hasPlayer(id)) return;
				clean("player visibility", () -> setSpectator(player, false));
				clean("player speed", () -> player.removePotionEffect(PotionEffectType.SPEED));
				if (game.hasPlayer(id)) clean("player blindness", () -> player.removePotionEffect(PotionEffectType.BLINDNESS));
				if (game.hasPlayer(id)) clean("player armor", () -> player.getInventory().setArmorContents(null));
				if (game.hasPlayer(id)) clean("player experience", () -> player.setExp(0));
			});
		}
		for (UUID id : stands) clean("revive stand", () -> removeEntity(id));
	}

	private void clean(String component, Runnable cleanup) {
		try {
			cleanup.run();
		} catch (RuntimeException e) {
			plugin.getLogger().log(java.util.logging.Level.SEVERE, "Could not clean Paintball " + component, e);
		}
	}

	private void clearRoundState(Player player) {
		setSpectator(player, false);
		player.removePotionEffect(PotionEffectType.SPEED);
		player.removePotionEffect(PotionEffectType.BLINDNESS);
	}

	private static void removeEntity(UUID id) {
		Entity entity = Bukkit.getEntity(id);
		if (entity != null) entity.remove();
	}

	public void paintBlock(Block shotBlock) {
		TeamUtil.paintBlot(shotBlock, teamType, 5, 1);
	}
	
	public void damagePlayer(Player target, Player shooter, int bulletDmg) {
		UUID targetId = target.getUniqueId();
		
		if (!alivePlayers.contains(targetId)) {
			return;
		}
		shooter.playSound(shooter.getEyeLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 2f);
		int healthPoints = playerHealth.get(targetId);
		
		if (bulletDmg < healthPoints) {
			int newHealth = healthPoints - bulletDmg;
			playerHealth.put(targetId, newHealth);
			paintArmor(targetId);
			
			if (target.getNoDamageTicks() > 0) {
				target.getWorld().playSound(target.getLocation(), Sound.ENTITY_PLAYER_HURT, 1, 1);
				target.setHealth(2 * newHealth);
			} else {
				target.damage(2 * bulletDmg);
			}
		} else {
			// Claim the death before any Bukkit call can re-enter the round.
			if (!alivePlayers.remove(targetId)) return;
			long round = game.getRoundId();
			game.broadcastKill(target, shooter);
			if (!ownsRoundPlayer(targetId, round) || game.getState() != GameState.RUNNING) return;
			if (game.getRules().respawns()) {
				setSpectator(target, true);
				game.scheduleRespawn(this, targetId, round);
			} else {
				knockoutPlayer(target);
			}
		}
	}
	
	public void knockoutPlayer(Player player) {
		UUID playerId = player.getUniqueId();
		long round = game.getRoundId();
		alivePlayers.remove(playerId);

		LocationUtil.tpWithinWorld(player, player.getLocation().add(0, 1, 0));
		if (!player.isOnline() || !ownsRoundPlayer(playerId, round)) return;
		setSpectator(player, true);
		healPlayer(player);
		player.addPotionEffect(TeamUtil.KNOCKOUT_BLINDNESS);
		if (!player.isOnline() || !ownsRoundPlayer(playerId, round)) return;
		
		ArmorStand skelly = TeamUtil.createSkelly(TeamUtil.DEATH_ARMOR_SET, player, teamType, kitHandler.getKitType(playerId));
		if (!ownsRoundPlayer(playerId, round)) {
			skelly.remove();
			return;
		}
		reviveSkellies.put(skelly.getUniqueId(), playerId);
		game.updateAliveScores();
		
		if (alivePlayers.isEmpty()) {
			game.onTeamKill(this);
		}
	}
	
	public boolean respawn(Player player, Location spawn, long round) {
		UUID id = player.getUniqueId();
		if (!LocationUtil.tpWithinWorld(player, spawn, () -> ownsRoundPlayer(id, round))
				|| !ownsRoundPlayer(id, round) || !player.isOnline()
				|| game.getState() != GameState.RUNNING) return false;
		PlayerInventory inventory = player.getInventory();
		inventory.clear();
		healPlayer(player);
		equipPlayer(player, round);
		if (!ownsRoundPlayer(id, round) || game.getState() != GameState.RUNNING) return false;
		setSpectator(player, false);
		alivePlayers.add(id);
		return true;
	}

	private void paintArmor(UUID playerId) {
		Player player = Bukkit.getPlayer(playerId);
		PlayerInventory inv = player.getInventory();
		ItemStack[] playerAmor = inv.getArmorContents();
		List<Integer> uncoloredSlots = uncoloredArmorSlots.get(playerId);
		int healthPoints = playerHealth.get(playerId);
		int newSlotCount = (int) Math.ceil(4f * healthPoints / maxHealthPoints);
		int oldSlotCount = uncoloredSlots.size();
		
		for (int i = newSlotCount; i < oldSlotCount; ++i) {
			int rndSlot = uncoloredSlots.get(rng.nextInt(uncoloredSlots.size()));
			playerAmor[rndSlot] = TeamUtil.DEATH_ARMOR_SET[rndSlot];
			uncoloredSlots.remove(Integer.valueOf(rndSlot));
		}
		inv.setArmorContents(playerAmor);
	}
	
	private void setSpectator(Player player, boolean isSpectator) {
		player.setCollidable(!isSpectator);
		player.setAllowFlight(isSpectator);
		player.setFlying(isSpectator);
		
		if (isSpectator) {
			game.hidePlayer(player);
		} else {
			game.showPlayer(player);
		}
	}
	
	public boolean hasReviveSkelly(ArmorStand reviveSkelly) {
		return reviveSkellies.containsKey(reviveSkelly.getUniqueId());
	}
	
	public UUID getReviveSkellyId(UUID playerId) {
		for (UUID skellyId : reviveSkellies.keySet()) {
			if (playerId.equals(reviveSkellies.get(skellyId))) {
				return skellyId;
			}
		}
		return null;
	}
	
	public void revivePlayer(ArmorStand skelly) {
		UUID skellyId = skelly.getUniqueId();
		
		if (!reviveSkellies.containsKey(skelly.getUniqueId())) {
			return;
		}
		UUID playerId = reviveSkellies.get(skellyId);
		Player player = Bukkit.getPlayer(playerId);
		
		long round = game.getRoundId();
		if (player == null || !LocationUtil.tpWithinWorld(player, skelly.getLocation())
				|| !player.isOnline() || !ownsRoundPlayer(playerId, round) || game.getState() != GameState.RUNNING) return;
		setSpectator(player, false);
		skelly.remove();
		
		reviveSkellies.remove(skellyId);
		playerHealth.put(playerId, maxHealthPoints);
		alivePlayers.add(playerId);
		game.updateAliveScores();
	}
	
	public void healPlayer(Player player) {
		player.setFoodLevel(20);
		player.setMaxHealth(2 * maxHealthPoints);
		player.setHealth(Math.min(2 * maxHealthPoints, player.getMaxHealth()));
		player.getInventory().setArmorContents(teamArmorSet);
		
		UUID playerId = player.getUniqueId();
		playerHealth.put(player.getUniqueId(), maxHealthPoints);
		uncoloredArmorSlots.put(playerId, new ArrayList<>(Arrays.asList(0, 1, 2, 3)));
	}
	
	private void equipPlayer(Player player, long round) {
		PlayerInventory inv = player.getInventory();
		inv.clear();
		KitType kitType = kitHandler.getKitType(player.getUniqueId());
		PbKitHandler.getKit(kitType).prepPlayer(player);
		if (!player.isOnline() || !ownsRoundPlayer(player.getUniqueId(), round)) return;
		
		inv.setItem(0, kitType.getGun());
		if (!game.getRules().respawns()) inv.setItem(1, PbKitHandler.getWaterBombs());
		inv.setItem(8, teamArmorSet[2]);
		inv.setArmorContents(teamArmorSet);
	}
}
