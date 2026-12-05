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
import org.bukkit.EntityEffect;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffectType;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/**
 * Holds player health, loadouts and visibility for a round's combat group.
 * DM uses a neutral group. The round policy governs team scoring, revives and respawns.
 */
public class PbTeam {

	private static final Method HURT_ANIMATION = findHurtAnimation();

	private static final class CombatHealth {
		final int points;

		CombatHealth(int points) {
			this.points = points;
		}
	}
	
	private final TeamType teamType;
	private final JavaPlugin plugin;
	private final PbKitHandler kitHandler;
	private final PbGame game;
	private final ItemStack[] teamArmorSet;
	private final Set<UUID> players;
	private final Set<UUID> alivePlayers;
	private final Map<UUID, CombatHealth> playerHealth;
	private int maxHealthPoints;
	private UUID finalKnockout;
	
	private final Map<UUID, List<Integer>> uncoloredArmorSlots;
	//key: armorstand, value: player
	private final Map<UUID, UUID> reviveSkellies;
	private final Set<UUID> claimedReviveSkellies = new HashSet<>();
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
			BooleanSupplier stillOwned = () -> player.isOnline() && ownsRoundPlayer(playerId, round);
			healPlayer(player, stillOwned);
			equipPlayer(player, stillOwned);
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
			game.onTeamKill(this, finalKnockout);
		}
	}
	
	public void reset() {
		Set<UUID> formerPlayers = getPlayers();
		Set<UUID> stands = new HashSet<>(reviveSkellies.keySet());
		players.clear();
		playerHealth.clear();
		alivePlayers.clear();
		finalKnockout = null;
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
	
	public void damagePlayer(Player target, Player shooter, PbTeam scoringTeam, int bulletDmg) {
		UUID targetId = target.getUniqueId();
		UUID shooterId = shooter.getUniqueId();
		long round = game.getRoundId();
		BooleanSupplier stillOwned = () -> ownsRunningPlayer(target, targetId, round);
		if (!stillOwned.getAsBoolean() || !isAlive(targetId)) return;

		int newHealth = playerHealth.get(targetId).points - bulletDmg;
		if (newHealth > 0) {
			CombatHealth hitHealth = new CombatHealth(newHealth);
			playerHealth.put(targetId, hitHealth);
			BooleanSupplier currentHit = () -> stillOwned.getAsBoolean() && isAlive(targetId)
					&& playerHealth.get(targetId) == hitHealth;
			double previousHealth = target.getHealth();
			if (!currentHit.getAsBoolean()) return;
			paintArmor(target, targetId, currentHit);
			if (!currentHit.getAsBoolean()) return;
			applyNonlethalHit(target, previousHealth, newHealth, currentHit);
			if (stillOwned.getAsBoolean() && game.hasPlayer(shooterId)) playHitSound(shooter, targetId, shooterId);
			return;
		}

		if (game.getRules().respawns()) {
			resolveLethalHit(target, shooter, scoringTeam, targetId, shooterId, round, true);
		} else {
			game.duringKnockout(() ->
					resolveLethalHit(target, shooter, scoringTeam, targetId, shooterId, round, false));
		}
	}

	private void resolveLethalHit(Player target, Player shooter, PbTeam scoringTeam,
	                              UUID targetId, UUID shooterId, long round, boolean respawns) {
		alivePlayers.remove(targetId);
		if (!respawns && alivePlayers.isEmpty()) finalKnockout = targetId;
		int score = game.recordKill(targetId, shooterId, scoringTeam);
		BooleanSupplier ownsDeadPlayer = () -> ownsDeadPlayer(target, targetId, round);
		// A respawn-mode death can finish hiding its victim during results.
		BooleanSupplier canGiveFeedback = respawns ? ownsDeadPlayer
				: () -> ownsDeadPlayer.getAsBoolean() && game.getState() == GameState.RUNNING;
		Runnable feedback = () -> giveKillFeedback(target, shooter, targetId, shooterId, respawns, canGiveFeedback);
		if (game.finishAtScoreLimit(shooterId, scoringTeam, score, feedback)) return;

		feedback.run();
		if (!ownsDeadPlayer.getAsBoolean() || game.getState() != GameState.RUNNING) return;
		if (respawns) game.scheduleRespawn(this, targetId, round);
		else knockoutPlayer(target);
	}

	private void applyNonlethalHit(Player target, double previousHealth, int newHealth, BooleanSupplier currentHit) {
		double nativeHealth = target.getHealth();
		if (!currentHit.getAsBoolean()) return;
		// Armor updates can reenter other plugins and change native health independently.
		if (Double.compare(nativeHealth, previousHealth) == 0) target.setHealth(2 * newHealth);
		if (!currentHit.getAsBoolean()) return;
		if (HURT_ANIMATION != null) {
			try {
				HURT_ANIMATION.invoke(target, 0f);
			} catch (ReflectiveOperationException e) {
				if (currentHit.getAsBoolean()) target.playEffect(EntityEffect.HURT);
			}
		} else {
			target.playEffect(EntityEffect.HURT);
		}
		if (currentHit.getAsBoolean()) {
			target.getWorld().playSound(target.getLocation(), Sound.ENTITY_PLAYER_HURT, 1, 1);
		}
	}

	private static Method findHurtAnimation() {
		try {
			// Keep compatibility with the older Spigot API used to build the plugin.
			return LivingEntity.class.getMethod("playHurtAnimation", float.class);
		} catch (NoSuchMethodException e) {
			return null;
		}
	}

	private void giveKillFeedback(Player target, Player shooter, UUID targetId, UUID shooterId,
	                              boolean respawns, BooleanSupplier stillOwned) {
		if (!stillOwned.getAsBoolean()) return;
		if (respawns) clearInventory(target, stillOwned);
		if (!stillOwned.getAsBoolean()) return;
		playHitSound(shooter, targetId, shooterId);
		if (respawns) setSpectator(target, true, stillOwned);
		if (stillOwned.getAsBoolean()) game.broadcastKill(target, shooter);
	}

	private void playHitSound(Player shooter, UUID targetId, UUID shooterId) {
		if (!targetId.equals(shooterId)) {
			shooter.playSound(shooter.getEyeLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 2f);
		}
	}

	private void clearInventory(Player player, BooleanSupplier stillOwned) {
		if (!stillOwned.getAsBoolean()) return;
		PlayerInventory inventory = player.getInventory();
		ItemStack[] empty = new ItemStack[inventory.getSize()];
		if (stillOwned.getAsBoolean()) inventory.setContents(empty);
	}

	public void clearEliminatedKit(UUID id, long round) {
		Player player = Bukkit.getPlayer(id);
		if (player != null) clean("eliminated kit", () -> clearInventory(player,
				() -> ownsRoundPlayer(id, round) && !isAlive(id) && game.getState() == GameState.OVER));
	}

	public void knockoutPlayer(Player player) {
		UUID playerId = player.getUniqueId();
		long round = game.getRoundId();
		alivePlayers.remove(playerId);

		BooleanSupplier stillOwned = () -> ownsRunningPlayer(player, playerId, round);
		LocationUtil.tpWithinWorld(player, player.getLocation().clone().add(0, 1, 0), stillOwned);
		if (!stillOwned.getAsBoolean()) return;
		setSpectator(player, true, stillOwned);
		healPlayer(player, stillOwned);
		if (!stillOwned.getAsBoolean()) return;
		player.addPotionEffect(TeamUtil.KNOCKOUT_BLINDNESS);
		if (!stillOwned.getAsBoolean()) return;
		
		ArmorStand skelly = TeamUtil.createSkelly(TeamUtil.DEATH_ARMOR_SET, player, teamType, kitHandler.getKitType(playerId));
		if (!stillOwned.getAsBoolean()) {
			skelly.remove();
			return;
		}
		reviveSkellies.put(skelly.getUniqueId(), playerId);
		game.updateAliveScores();
		
		if (stillOwned.getAsBoolean() && alivePlayers.isEmpty()) {
			game.onTeamKill(this, playerId);
		}
	}
	
	private boolean ownsRunningPlayer(Player player, UUID id, long round) {
		return player.isOnline() && ownsRoundPlayer(id, round) && game.getState() == GameState.RUNNING;
	}

	public boolean respawn(Player player, Location spawn, BooleanSupplier ownsRespawn) {
		UUID id = player.getUniqueId();
		BooleanSupplier stillOwned = () -> player.isOnline() && players.contains(id) && ownsRespawn.getAsBoolean();
		BooleanSupplier canRespawn = () -> stillOwned.getAsBoolean() && !game.isPaused();
		if (!canRespawn.getAsBoolean() || !LocationUtil.tpWithinWorld(player, spawn, stillOwned)) return false;
		restoreVitals(player, canRespawn);
		if (!canRespawn.getAsBoolean()) return false;
		long round = game.getRoundId();
		try {
			equipPlayer(player, canRespawn);
			setSpectator(player, false, canRespawn);
			if (!canRespawn.getAsBoolean()) return false;
			resetCombatHealth(id);
			alivePlayers.add(id);
			return true;
		} finally {
			BooleanSupplier ownsDeadPlayer = () -> ownsDeadPlayer(player, id, round);
			if (ownsDeadPlayer.getAsBoolean()) {
				clean("interrupted respawn kit", () -> clearInventory(player, ownsDeadPlayer));
				clean("interrupted respawn spectator", () -> setSpectator(player, true, ownsDeadPlayer));
			}
		}
	}

	private boolean ownsDeadPlayer(Player player, UUID id, long round) {
		return player.isOnline() && ownsRoundPlayer(id, round) && !isAlive(id);
	}

	private void paintArmor(Player player, UUID playerId, BooleanSupplier currentHit) {
		PlayerInventory inv = player.getInventory();
		ItemStack[] playerArmor = inv.getArmorContents();
		if (!currentHit.getAsBoolean()) return;
		List<Integer> uncoloredSlots = uncoloredArmorSlots.get(playerId);
		int healthPoints = playerHealth.get(playerId).points;
		int newSlotCount = (int) Math.ceil(4f * healthPoints / maxHealthPoints);
		int oldSlotCount = uncoloredSlots.size();
		
		for (int i = newSlotCount; i < oldSlotCount; ++i) {
			int rndSlot = uncoloredSlots.get(rng.nextInt(uncoloredSlots.size()));
			playerArmor[rndSlot] = TeamUtil.DEATH_ARMOR_SET[rndSlot];
			uncoloredSlots.remove(Integer.valueOf(rndSlot));
		}
		inv.setArmorContents(playerArmor);
	}
	
	private void setSpectator(Player player, boolean isSpectator) {
		setSpectator(player, isSpectator, () -> true);
	}

	private void setSpectator(Player player, boolean isSpectator, BooleanSupplier stillOwned) {
		if (!stillOwned.getAsBoolean()) return;
		player.setCollidable(!isSpectator);
		if (!stillOwned.getAsBoolean()) return;
		player.setAllowFlight(isSpectator);
		if (!stillOwned.getAsBoolean()) return;
		player.setFlying(isSpectator);
		game.setRoundPlayerHidden(player, isSpectator, stillOwned);
	}

	public boolean hasReviveSkelly(ArmorStand reviveSkelly) {
		UUID id = reviveSkelly.getUniqueId();
		return reviveSkellies.containsKey(id) && !claimedReviveSkellies.contains(id);
	}
	
	public UUID getReviveSkellyId(UUID playerId) {
		for (UUID skellyId : reviveSkellies.keySet()) {
			if (playerId.equals(reviveSkellies.get(skellyId))) {
				return skellyId;
			}
		}
		return null;
	}
	
	public boolean revivePlayer(ArmorStand skelly) {
		UUID skellyId = skelly.getUniqueId();
		UUID playerId = reviveSkellies.get(skellyId);
		if (playerId == null || !claimedReviveSkellies.add(skellyId)) return false;

		try {
			Player player = Bukkit.getPlayer(playerId);
			if (player == null) return false;
			long round = game.getRoundId();
			BooleanSupplier stillOwned = () -> ownsRunningPlayer(player, playerId, round)
					&& playerId.equals(reviveSkellies.get(skellyId));
			BooleanSupplier canRevive = () -> stillOwned.getAsBoolean() && !game.isPaused();
			if (!LocationUtil.tpWithinWorld(player, skelly.getLocation(), stillOwned) || !canRevive.getAsBoolean()) return false;
			setSpectator(player, false, canRevive);
			if (!canRevive.getAsBoolean()) {
				setSpectator(player, true, stillOwned);
				return false;
			}
			reviveSkellies.remove(skellyId);
			resetCombatHealth(playerId);
			alivePlayers.add(playerId);
			finalKnockout = null;
			return true;
		} finally {
			claimedReviveSkellies.remove(skellyId);
		}
	}

	public void healPlayer(Player player) {
		UUID id = player.getUniqueId();
		long round = game.getRoundId();
		healPlayer(player, () -> ownsRunningPlayer(player, id, round) && isAlive(id));
	}

	private void healPlayer(Player player, BooleanSupplier stillOwned) {
		restoreVitals(player, stillOwned);
		if (!stillOwned.getAsBoolean()) return;
		player.getInventory().setArmorContents(teamArmorSet);
		if (stillOwned.getAsBoolean()) resetCombatHealth(player.getUniqueId());
	}

	private void restoreVitals(Player player, BooleanSupplier stillOwned) {
		if (!stillOwned.getAsBoolean()) return;
		player.setFoodLevel(20);
		if (!stillOwned.getAsBoolean()) return;
		player.setMaxHealth(2 * maxHealthPoints);
		double health = Math.min(2 * maxHealthPoints, player.getMaxHealth());
		if (stillOwned.getAsBoolean()) player.setHealth(health);
	}

	private void resetCombatHealth(UUID id) {
		playerHealth.put(id, new CombatHealth(maxHealthPoints));
		uncoloredArmorSlots.put(id, new ArrayList<>(Arrays.asList(0, 1, 2, 3)));
	}

	private void equipPlayer(Player player, BooleanSupplier stillOwned) {
		if (!stillOwned.getAsBoolean()) return;
		PlayerInventory inv = player.getInventory();
		KitType kitType = kitHandler.getKitType(player.getUniqueId());
		PbKitHandler.getKit(kitType).prepPlayer(player);
		if (!stillOwned.getAsBoolean()) return;

		inv.clear();
		if (!stillOwned.getAsBoolean()) return;
		inv.setItem(0, kitType.getGun());
		if (!stillOwned.getAsBoolean()) return;
		if (!game.getRules().respawns()) inv.setItem(1, PbKitHandler.getWaterBombs());
		if (!stillOwned.getAsBoolean()) return;
		inv.setItem(8, teamArmorSet[2]);
		if (stillOwned.getAsBoolean()) inv.setArmorContents(teamArmorSet);
	}
}
