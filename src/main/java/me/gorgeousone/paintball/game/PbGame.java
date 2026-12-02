package me.gorgeousone.paintball.game;

import me.gorgeousone.paintball.CommandTrigger;
import me.gorgeousone.paintball.GameBoard;
import me.gorgeousone.paintball.Message;
import me.gorgeousone.paintball.arena.PbArena;
import me.gorgeousone.paintball.equipment.Equipment;
import me.gorgeousone.paintball.equipment.IngameEquipment;
import me.gorgeousone.paintball.equipment.SlotClickEvent;
import me.gorgeousone.paintball.kit.KitType;
import me.gorgeousone.paintball.kit.PbKitHandler;
import me.gorgeousone.paintball.team.PbTeam;
import me.gorgeousone.paintball.team.TeamType;
import me.gorgeousone.paintball.util.SoundUtil;
import me.gorgeousone.paintball.util.StringUtil;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Sound;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scoreboard.Team;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Class to run all logic in a paintball game, like
 * running start/end timers,
 * player joining/leaving,
 * triggering game mechanics and
 * broadcasting game events.
 */
public class PbGame {
	
	private final JavaPlugin plugin;
	private final PbKitHandler kitHandler;
	private final CommandTrigger commandTrigger;
	private GameState state;
	private final Set<UUID> players;
	private final Map<TeamType, PbTeam> teams;
	private GameBoard gameBoard;
	private final Runnable onGameEnd;
	private Equipment equipment;
	private PbArena playedArena;
	private long roundId;
	private boolean cleaningRound;
	private BukkitRunnable roundCountdown;
	private BukkitRunnable restartTimer;
	private final Set<Projectile> projectiles = new HashSet<>();
	
	private GameStats gameStats;
	private PbTeam winnerTeam;
	private PbTeam loserTeam;

	public PbGame(
			JavaPlugin plugin,
			PbKitHandler kitHandler,
			Runnable onGameEnd,
			CommandTrigger commandTrigger) {
		this.plugin = plugin;
		this.kitHandler = kitHandler;
		this.onGameEnd = onGameEnd;
		this.commandTrigger = commandTrigger;

		this.state = GameState.LOBBYING;
		this.players = new HashSet<>();
		this.teams = new HashMap<>();
		
		for (TeamType teamType : TeamType.values()) {
			teams.put(teamType, new PbTeam(teamType, this, plugin, this.kitHandler));
		}
		this.equipment = new IngameEquipment(this::onShoot, this::onThrowWaterBomb, kitHandler);
	}
	
	public void updateUi() {
		this.equipment = new IngameEquipment(this::onShoot, this::onThrowWaterBomb, kitHandler);
		updateAliveScores();
	}
	
	public Equipment getEquip() {
		return equipment;
	}
	
	public int size() {
		return players.size();
	}
	
	public boolean hasPlayer(UUID playerId) {
		return players.contains(playerId);
	}
	
	public void joinPlayer(UUID playerId) {
		players.add(playerId);
		String playerName = Bukkit.getOfflinePlayer(playerId).getName();
		allPlayers(p -> Message.LOBBY_PLAYER_JOIN.send(p, playerName));
	}
	
	public void removePlayer(UUID playerId) {
		if (!players.remove(playerId)) {
			return;
		}
		Player player = Bukkit.getPlayer(playerId);

		PbTeam team = getTeam(playerId);
		try {
			if (team != null) team.removePlayer(playerId);
		} finally {
			if (gameBoard != null && player != null) gameBoard.removePlayer(player);
			updateAliveScores();
		}
	}
	
	public GameState getState() {
		return state;
	}

	/**
	 * Returns true if the players are currently inside the game's arena
	 */
	public boolean isRunning() {
		return state != GameState.LOBBYING;
	}
	
	public PbTeam getTeam(UUID playerId) {
		for (PbTeam team : teams.values()) {
			if (team.hasPlayer(playerId)) {
				return team;
			}
		}
		return null;
	}
	
	public Collection<PbTeam> getTeams() {
		return teams.values();
	}
	
	public void start(PbArena arenaToPlay, TeamQueue teamQueue, int maxHealthPoints, boolean randomTeams) {
		if (state != GameState.LOBBYING) {
			throw new IllegalStateException(Message.LOBBY_RUNNING.format());
		}
		arenaToPlay.reserve();
		playedArena = arenaToPlay;
		long expectedRound = ++roundId;
		state = GameState.COUNTING_DOWN;
		try {
			teamQueue.assignTeams(players, teams, randomTeams);
			for (PbTeam team : List.copyOf(teams.values())) {
				if (expectedRound != roundId) return;
				team.startGame(arenaToPlay.getSpawns(team.getType()), maxHealthPoints);
			}
			if (expectedRound != roundId) return;
			if (players.isEmpty()) {
				finishRound();
				return;
			}
			createScoreboard();
			gameStats = new GameStats();
			allPlayers(p -> {
				Message.MAP_ANNOUNCE.send(p, ChatColor.WHITE + arenaToPlay.getSpacedName() + StringUtil.MSG_COLOR);
				gameStats.addPlayer(p.getUniqueId(), kitHandler.getKitType(p.getUniqueId()));
			});
			updateRankings();
			startCountdown();
		} catch (RuntimeException e) {
			if (expectedRound == roundId) finishRound();
			throw e;
		}
	}

	public long getRoundId() {
		return roundId;
	}

	public void trackProjectile(Projectile projectile) {
		// Projectiles which despawned without a hit no longer need to be retained.
		projectiles.removeIf(Projectile::isDead);
		projectiles.add(projectile);
	}

	public boolean consumeProjectile(Projectile projectile) {
		return projectiles.remove(projectile);
	}

	private static final int RANKING_LINES = 5;

	boolean canSpectate() {
		return gameBoard != null && !cleaningRound;
	}

	void addSpectatorBoard(Player player) {
		gameBoard.addPlayer(player);
	}

	void removeSpectatorBoard(Player player) {
		if (gameBoard != null) gameBoard.removePlayer(player);
	}

	private void createScoreboard() {
		gameBoard = new GameBoard(3 * teams.size() + 1 + RANKING_LINES);
		gameBoard.setTitle("" + ChatColor.GOLD + ChatColor.BOLD + "SUPER PAINTBALL");
		allPlayers(p -> gameBoard.addPlayer(p));
		int i = RANKING_LINES + 2;
		
		for (TeamType teamType : teams.keySet()) {
			PbTeam team = teams.get(teamType);
			Team boardTeam = gameBoard.createTeam(teamType.name(), team.getType().prefixColor);
			
			boardTeam.setOption(Team.Option.NAME_TAG_VISIBILITY, Team.OptionStatus.FOR_OTHER_TEAMS);
			boardTeam.setOption(Team.Option.COLLISION_RULE, Team.OptionStatus.NEVER);
			
			for (UUID playerId : team.getPlayers()) {
				Player player = Bukkit.getPlayer(playerId);
				boardTeam.addEntry(player.getName());
			}
			gameBoard.setLine(i, Message.UI_ALIVE_PLAYERS.format(team.getAlivePlayers().size()) + StringUtil.pad(i));
			gameBoard.setLine(i + 1, teamType.displayName);
			i += 3;
		}
	}
	
	//TODO find nice wrapper class?
	private void startCountdown() {
		allPlayers(p -> p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, .5f, 1f));
		long expectedRound = roundId;
		roundCountdown = new BukkitRunnable() {
			int time = 8 * 10;
			
			@Override
			public void run() {
				if (expectedRound != roundId || state != GameState.COUNTING_DOWN) return;
				if (time == 80) {
					allPlayers(p -> p.sendTitle(Message.UI_TITLE_GUNS[0], Message.UI_TITLE_GUNS[1]));
				} else if (time == 40) {
					allPlayers(p -> p.sendTitle(Message.UI_TITLE_WATER_BOMBS[0], Message.UI_TITLE_WATER_BOMBS[1]));
				}
				time -= 1;
				
				if (time <= 0) {
					this.cancel();
					roundCountdown = null;
					setRunning();
					return;
				}
				if (time % 10 == 0) {
					allPlayers(p -> p.playSound(p.getLocation(), SoundUtil.RELOAD_SOUND, .5f, 1f));
				}
			}
		};
		roundCountdown.runTaskTimer(plugin, 0, 2);
	}
	
	private void setRunning() {
		allPlayers(p -> p.playSound(p.getLocation(), SoundUtil.GAME_START_SOUND, 1.5f, 2f));
		state = GameState.RUNNING;
		
		for (PbTeam team : teams.values()) {
			if (team.getAlivePlayers().isEmpty()) {
				onTeamKill(team);
				break;
			}
		}
	}
	
	private void onShoot(SlotClickEvent event) {
		Player player = event.getPlayer();
		UUID playerId = player.getUniqueId();
		
		if (state != GameState.RUNNING || getTeam(playerId) == null || !getTeam(playerId).isAlive(playerId)) {
			event.setCancelled(true);
			return;
		}
		KitType kitType = kitHandler.getKitType(playerId);
		List<Player> coplayers = players.stream().map(Bukkit::getPlayer).collect(Collectors.toList());
		boolean didShoot = PbKitHandler.getKit(kitType).launchShot(player, getTeam(playerId), coplayers);
		
		if (didShoot && state == GameState.RUNNING && hasPlayer(playerId)) {
			gameStats.addGunShot(playerId);
		}
	}
	
	private void onThrowWaterBomb(SlotClickEvent event) {
		UUID playerId = event.getPlayer().getUniqueId();
		
		if (state != GameState.RUNNING || getTeam(playerId) == null || !getTeam(playerId).isAlive(playerId)) {
			event.setCancelled(true);
		}
	}
	
	public void damagePlayer(Player target, Player shooter, int bulletDmg) {
		if (state != GameState.RUNNING) return;
		UUID targetId = target.getUniqueId();
		PbTeam team = getTeam(targetId);
		UUID shooterId = shooter.getUniqueId();
		if (team == null || !team.isAlive(targetId) || getTeam(shooterId) == null) return;
		
		if (!team.hasPlayer(shooterId) || bulletDmg == 9001) {
			// A lethal hit can complete and save the round inside damagePlayer.
			gameStats.addBulletHit(shooterId);
			team.damagePlayer(target, shooter, bulletDmg);
		}
	}
	
	public void healPlayer(Player target, Player healer) {
		if (state != GameState.RUNNING) {
			return;
		}
		PbTeam team = getTeam(healer.getUniqueId());
		
		if (team != null && team.hasPlayer(target.getUniqueId())) {
			team.healPlayer(target);
		}
	}
	
	public void revivePlayer(ArmorStand skelly, Player healer) {
		if (state != GameState.RUNNING) {
			return;
		}
		PbTeam team = getTeam(healer.getUniqueId());
		
		if (team != null && team.hasReviveSkelly(skelly)) {
			long expectedRound = roundId;
			team.revivePlayer(skelly);
			if (roundId == expectedRound) gameStats.addRevive(healer.getUniqueId());
		}
	}
	
	public void broadcastKill(Player target, Player shooter) {
		UUID shooterId = shooter.getUniqueId();
		UUID targetId = target.getUniqueId();
		
		TeamType targetTeam = getTeam(targetId).getType();
		TeamType shooterTeam = getTeam(shooterId).getType();
		allPlayers(p -> Message.PLAYER_PAINT.send(p,
				targetTeam.prefixColor + target.getDisplayName() + ChatColor.WHITE,
				shooterTeam.prefixColor + shooter.getDisplayName() + ChatColor.WHITE));
		
		gameStats.addKill(shooterId, targetId);
		updateRankings();
	}
	
	public void onTeamKill(PbTeam killedTeam) {
		if (state != GameState.RUNNING) {
			return;
		}
		loserTeam = killedTeam;

		for (PbTeam team : teams.values()) {
			if (team != killedTeam) {
				winnerTeam = team;
				break;
			}
		}
		allPlayers(p -> p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, .5f, 1f));
		announceWinners(winnerTeam);
		winnerTeam.getPlayers().forEach(id -> gameStats.setWin(id));
		List<UUID> ranked = gameStats.rankedPlayers(Integer.MAX_VALUE);
		allPlayers(p -> {
			p.sendMessage(ChatColor.GOLD + "Maç sonucu — " + winnerTeam.getType().displayName);
			for (int i = 0; i < ranked.size(); i++) {
				p.sendMessage(formatRank(i + 1, ranked.get(i)));
			}
		});
		try {
			gameStats.save(plugin);
		} finally {
			scheduleRestart();
		}
	}
	
	private void announceWinners(PbTeam winningTeam) {
		state = GameState.OVER;
		
		if (winningTeam != null) {
			allPlayers(p -> p.sendTitle(Message.UI_TITLE_WINNER.format(winningTeam.getType().displayName + ChatColor.WHITE), ""));
		} else {
			allPlayers(p -> p.sendTitle("It's a draw?", ""));
		}
	}
	
	private void scheduleRestart() {
		long expectedRound = roundId;
		restartTimer = new BukkitRunnable() {
			@Override
			public void run() {
				if (expectedRound != roundId || state != GameState.OVER) return;
				restartTimer = null;
				try {
					commandTrigger.triggerGameEndCommands();
					if (expectedRound != roundId) return;
					commandTrigger.triggerPlayerWinCommands(winnerTeam);
					if (expectedRound != roundId) return;
					commandTrigger.triggerPlayerLoseCommands(loserTeam);
				} finally {
					if (expectedRound == roundId) {
						finishRound();
					}
				}
			}
		};
		restartTimer.runTaskLater(plugin, 8 * 20);
	}

	private void finishRound() {
		cleanupRound();
		onGameEnd.run();
	}

	private void cleanupRound() {
		if (playedArena == null || cleaningRound) return;
		PbArena arena = playedArena;
		cleaningRound = true;
		roundId++;
		state = GameState.OVER;
		BukkitRunnable countdown = roundCountdown;
		BukkitRunnable restart = restartTimer;
		roundCountdown = null;
		restartTimer = null;
		GameBoard board = gameBoard;
		gameBoard = null;
		gameStats = null;
		winnerTeam = null;
		loserTeam = null;
		List<Projectile> remainingProjectiles = List.copyOf(projectiles);
		projectiles.clear();
		try {
			if (countdown != null) clean("round countdown", countdown::cancel);
			if (restart != null) clean("round restart timer", restart::cancel);
			for (Projectile projectile : remainingProjectiles) clean("projectile", projectile::remove);
			for (PbTeam team : teams.values()) clean("team " + team.getType(), team::reset);
			if (board != null) clean("scoreboard", board::clearPlayers);
			clean("arena " + arena.getName(), arena::resetSchemAfterRound);
		} finally {
			playedArena = null;
			cleaningRound = false;
			state = GameState.LOBBYING;
		}
	}

	private void clean(String component, Runnable cleanup) {
		try {
			cleanup.run();
		} catch (RuntimeException e) {
			plugin.getLogger().log(java.util.logging.Level.SEVERE, "Could not clean Paintball " + component, e);
		}
	}

	private String formatRank(int position, UUID id) {
		String name = Bukkit.getOfflinePlayer(id).getName();
		return ChatColor.GRAY + "" + position + ". " + ChatColor.WHITE +
				(name == null ? id.toString().substring(0, 8) : name) +
				ChatColor.YELLOW + " " + gameStats.getKills(id) + "/" + gameStats.getDeaths(id);
	}

	private void updateRankings() {
		gameBoard.setLine(5, ChatColor.GOLD + "İlk 3 (E/D)");
		List<UUID> ranked = gameStats.rankedPlayers(3);
		for (int i = 0; i < ranked.size(); i++) {
			int line = 4 - i;
			gameBoard.setLine(line, formatRank(i + 1, ranked.get(i)) + StringUtil.pad(line));
		}
	}

	public void updateAliveScores() {
		if (gameBoard == null) return;
		int i = RANKING_LINES + 2;
		
		for (TeamType teamType : teams.keySet()) {
			PbTeam team = teams.get(teamType);
			//padding is for creating unique text :(
			gameBoard.setLine(i, Message.UI_ALIVE_PLAYERS.format(team.getAlivePlayers().size()) + StringUtil.pad(i));
			i += 3;
		}
	}
	
	public void hidePlayer(Player player) {
		allPlayers(p -> p.hidePlayer(plugin, player));
	}
	
	public void showPlayer(Player player) {
		allPlayers(p -> p.showPlayer(plugin, player));
	}
	
	void stopRound() {
		cleanupRound();
	}

	public void reset() {
		try {
			cleanupRound();
		} finally {
			players.clear();
		}
	}

	public void allPlayers(Consumer<Player> consumer) {
		for (UUID playerId : new HashSet<>(players)) {
			Player player = Bukkit.getPlayer(playerId);
			if (player != null && players.contains(playerId)) consumer.accept(player);
		}
	}
	
	public PbArena getPlayedArena() {
		return playedArena;
	}
}
