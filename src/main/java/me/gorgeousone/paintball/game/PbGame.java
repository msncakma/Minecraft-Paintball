package me.gorgeousone.paintball.game;

import me.gorgeousone.paintball.PaintballPlugin;
import me.gorgeousone.paintball.CommandTrigger;
import me.gorgeousone.paintball.GameBoard;
import me.gorgeousone.paintball.Message;
import me.gorgeousone.paintball.arena.PbArena;
import me.gorgeousone.paintball.equipment.Equipment;
import me.gorgeousone.paintball.equipment.IngameEquipment;
import me.gorgeousone.paintball.equipment.SlotClickEvent;
import me.gorgeousone.paintball.kit.KitType;
import me.gorgeousone.paintball.kit.PbKitHandler;
import me.gorgeousone.paintball.menu.Presentation;
import me.gorgeousone.paintball.stats.EventSnapshot;
import me.gorgeousone.paintball.stats.StatsService;
import me.gorgeousone.paintball.team.PbTeam;
import me.gorgeousone.paintball.team.TeamType;
import me.gorgeousone.paintball.util.SoundUtil;
import me.gorgeousone.paintball.util.StringUtil;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Sound;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.scheduler.BukkitTask;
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
import java.util.function.BooleanSupplier;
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
	private final TimerBossBar timerBar;
	private GameState state;
	private final Set<UUID> players;
	private final Map<TeamType, PbTeam> teams;
	private final PbTeam neutral;
	private RoundRules rules = RoundRules.defaults();
	private Map<TeamType, List<Location>> roundSpawns = new HashMap<>();
	private final Map<TeamType, Integer> teamScores = new HashMap<>();
	private final Map<UUID, BukkitTask> pendingRespawns = new HashMap<>();
	private final Map<UUID, Integer> protectedUntil = new HashMap<>();
	private int elapsedTicks;
	private BukkitRunnable clock;
	private boolean paused;
	private final Set<UUID> spectators = new HashSet<>();
	private String sessionLine = "";
	private RoundResult result;
	private StatsService.Ticket persistenceTicket;
	private UUID eventId, eventSession;
	private String eventLobby;
	private long eventStarted;
	private Set<UUID> participants = Set.of();
	private Map<UUID, TeamType> initialTeams = Map.of();
	private final Set<UUID> departed = new HashSet<>();

	static final class RoundResult {
		private final GameStats stats;
		private final TeamType teamWinner;
		private final UUID individualWinner;
		private final List<UUID> winners;
		private final List<UUID> losers;
		private final Map<TeamType, Integer> finalScores;
		private final String outcomeLabel;
		private boolean rewardsDispatched;

		RoundResult(GameStats stats, TeamType teamWinner, UUID individualWinner,
		            List<UUID> winners, List<UUID> losers, Map<TeamType, Integer> finalScores,
		            String outcomeLabel) {
			this.stats = stats.snapshot();
			this.teamWinner = teamWinner;
			this.individualWinner = individualWinner;
			this.winners = List.copyOf(winners);
			this.losers = List.copyOf(losers);
			this.finalScores = Map.copyOf(finalScores);
			this.outcomeLabel = outcomeLabel;
		}

		public GameStats stats() { return stats; }

		public TeamType teamWinner() { return teamWinner; }

		public UUID individualWinner() { return individualWinner; }
	}
	private GameBoard gameBoard;
	private final Runnable onGameEnd;
	private Equipment equipment;
	private PbArena playedArena;
	private long roundId;
	private boolean resolvingKnockout;
	private boolean cleaningRound;
	private boolean rosterInterrupted;
	private static final int PREPARATION_SECONDS = 8;
	private static final int PREPARATION_STEPS_PER_SECOND = 10;
	private BukkitRunnable roundCountdown;
	private int preparationStepsLeft;
	private BukkitRunnable restartTimer;
	private final Set<Projectile> projectiles = new HashSet<>();
	
	private GameStats gameStats;
	private final Map<UUID, String> roundNames = new HashMap<>();

	public PbGame(
			JavaPlugin plugin,
			PbKitHandler kitHandler,
			Runnable onGameEnd,
			CommandTrigger commandTrigger) {
		this(plugin, kitHandler, onGameEnd, commandTrigger, new TimerBossBar());
	}

	PbGame(JavaPlugin plugin, PbKitHandler kitHandler, Runnable onGameEnd, CommandTrigger commandTrigger,
	       TimerBossBar timerBar) {
		this.plugin = plugin;
		this.timerBar = timerBar;
		this.kitHandler = kitHandler;
		this.onGameEnd = onGameEnd;
		this.commandTrigger = commandTrigger;

		this.state = GameState.LOBBYING;
		this.players = new HashSet<>();
		this.teams = new HashMap<>();
		
		for (TeamType teamType : TeamType.values()) {
			teams.put(teamType, new PbTeam(teamType, this, plugin, this.kitHandler));
		}
		this.neutral = new PbTeam(null, this, plugin, kitHandler);
		this.equipment = new IngameEquipment(this::onShoot, this::onThrowWaterBomb, kitHandler);
	}
	
	public void updateUi() {
		this.equipment = new IngameEquipment(this::onShoot, this::onThrowWaterBomb, kitHandler);
		updateAliveScores();
	}
	
	public Equipment getEquip() {
		return equipment;
	}
	
	Set<UUID> playerIds() {
		return Set.copyOf(players);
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
		clean("timer viewer", () -> timerBar.remove(playerId));
		if (persistenceTicket != null && participants.contains(playerId)) departed.add(playerId);
		Player player = Bukkit.getPlayer(playerId);

		PbTeam team = combatGroup(playerId);
		protectedUntil.remove(playerId);
		BukkitTask respawn = pendingRespawns.remove(playerId);
		if (respawn != null) clean("respawn task", respawn::cancel);
		for (Projectile projectile : List.copyOf(projectiles)) {
			clean("departing projectile", () -> {
				Object shooter = projectile.getShooter();
				if (shooter instanceof Player && ((Player) shooter).getUniqueId().equals(playerId)) {
					projectiles.remove(projectile);
					projectile.remove();
				}
			});
		}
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

	boolean isCleaningRound() {
		return cleaningRound;
	}

	boolean wasRosterInterrupted() {
		return rosterInterrupted;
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
	
	public RoundRules getRules() {
		return rules;
	}

	public GameStats getRoundStats() {
		return gameStats;
	}

	RoundResult getResult() {
		return result;
	}

	RoundResult takeResult() {
		RoundResult completed = result;
		result = null;
		return completed;
	}

	private PbTeam combatGroup(UUID id) {
		return rules.freeForAll() ? (neutral.hasPlayer(id) ? neutral : null) : getTeam(id);
	}

	public boolean isAlive(UUID id) {
		PbTeam group = combatGroup(id);
		return group != null && group.isAlive(id);
	}

	public boolean canAttack(UUID id) {
		return state == GameState.RUNNING && !paused && isAlive(id);
	}

	public void paintBlock(UUID id, Block block) {
		PbTeam team = getTeam(id);
		if (state == GameState.RUNNING && !paused && team != null) team.paintBlock(block);
	}

	public Location spawnFor(UUID id) {
		PbTeam group = combatGroup(id);
		return group == null ? null : roundSpawns.get(group.getType()).get(0);
	}

	Location spectatorSpawn() {
		return roundSpawns.values().iterator().next().get(0).clone().add(0, 2, 0);
	}

	void setSessionLine(String line) {
		sessionLine = line;
		if (gameBoard != null) gameBoard.setLine(13, line + StringUtil.pad(13));
	}

	public String roundStateLabel() {
		if (isPaused()) return "Duraklatıldı";
		switch (state) {
			case COUNTING_DOWN: return "Hazırlık";
			case RUNNING: return "Oynanıyor";
			case OVER: return "Sonuç";
			default: return "Lobi";
		}
	}

	public int remainingSeconds() {
		return Math.max(0, rules.seconds() - elapsedTicks / 20);
	}

	public boolean isPaused() {
		return paused && (state == GameState.COUNTING_DOWN || state == GameState.RUNNING);
	}

	void setPaused(boolean paused) {
		this.paused = paused;
		if (state == GameState.COUNTING_DOWN && roundCountdown != null) updatePreparationBar();
		else if (state == GameState.RUNNING) updateMatchBar();
		if (paused) {
			List<Projectile> discarded = List.copyOf(projectiles);
			projectiles.clear();
			for (Projectile projectile : discarded) clean("paused projectile", projectile::remove);
		}
	}

	// Retained entry point for callers using the original flexible elimination profile.
	public void start(PbArena arena, TeamQueue queue, int health, boolean randomTeams) {
		Map<TeamType, List<Location>> spawns = new HashMap<>();
		for (TeamType type : TeamType.values()) spawns.put(type, arena.getSpawns(type));
		start(arena, queue.plan(players, randomTeams ? TeamQueue.Policy.SHUFFLE : TeamQueue.Policy.PRESERVE,
				Map.of(), null), RoundRules.defaults(), health, spawns, player -> {});
		queue.clear();
	}

	void start(PbArena arena, Map<UUID, TeamType> assignment, RoundRules profile, int health) {
		Player first = Bukkit.getPlayer(players.iterator().next());
		start(arena, assignment, profile, health, RoundSpawns.plan(arena, first.getWorld(), profile, assignment, size()),
				player -> {});
	}

	void start(PbArena arenaToPlay, Map<UUID, TeamType> assignment, RoundRules profile, int maxHealthPoints,
	           Map<TeamType, List<Location>> spawns, Consumer<Player> onReserved) {
		start(arenaToPlay, assignment, profile, maxHealthPoints, spawns, onReserved, "", null);
	}

	void start(PbArena arenaToPlay, Map<UUID, TeamType> assignment, RoundRules profile, int maxHealthPoints,
	           Map<TeamType, List<Location>> spawns, Consumer<Player> onReserved, String lobby, UUID session) {
		start(arenaToPlay, assignment, profile, maxHealthPoints, spawns, onReserved, lobby, session, null, () -> {});
	}

	void start(PbArena arenaToPlay, Map<UUID, TeamType> assignment, RoundRules profile, int maxHealthPoints,
	           Map<TeamType, List<Location>> spawns, Consumer<Player> onReserved, String lobby, UUID session,
	           StatsService.Ticket reserved, Runnable onArenaReserved) {
		StatsService.Ticket ticket = reserved;
		try {
			if (state != GameState.LOBBYING) throw new IllegalStateException(Message.LOBBY_RUNNING.format());
			StatsService stats = plugin instanceof PaintballPlugin ? ((PaintballPlugin) plugin).stats() : null;
			if (ticket == null && stats != null) {
				ticket = stats.reserve();
				if (ticket == null) throw new IllegalStateException("İstatistik yazımı bekleniyor. Biraz sonra tekrar deneyin.");
			}
			arenaToPlay.reserve();
		} catch (RuntimeException e) {
			if (ticket != null) ticket.cancel();
			throw e;
		}
		try {
			onArenaReserved.run();
		} catch (RuntimeException e) {
			if (ticket != null) ticket.cancel();
			clean("arena reset", arenaToPlay::resetSchemAfterRound);
			throw e;
		}
		persistenceTicket = ticket;
		eventId = UUID.randomUUID();
		eventStarted = System.currentTimeMillis();
		eventLobby = lobby;
		eventSession = session;
		participants = Set.copyOf(players);
		initialTeams = profile.freeForAll() ? Map.of() : Map.copyOf(assignment);
		departed.clear();
		if (ticket != null) {
			ticket.checkpointStart(new EventSnapshot(eventId, eventSession, "ROUND", eventLobby, profile.mode().name(),
					arenaToPlay.getName(), "ABORTED", null, null, eventStarted, EventSnapshot.UNKNOWN_END,
					0, -1, -1, new GameStats().persistenceRows(participants, initialTeams, departed, false, false)));
		}
		rules = profile;
		roundSpawns = spawns;
		teamScores.clear();
		elapsedTicks = 0;
		spectators.clear();
		rosterInterrupted = false;
		result = null;
		playedArena = arenaToPlay;
		long expectedRound = ++roundId;
		state = GameState.COUNTING_DOWN;
		try {
			allPlayers(onReserved);
			if (expectedRound != roundId) return;
			for (UUID id : List.copyOf(players)) {
				Player player = Bukkit.getPlayer(id);
				if (player == null) throw new IllegalStateException("Paintball player went offline.");
				PbTeam group = rules.freeForAll() ? neutral : teams.get(assignment.get(id));
				group.addPlayer(player);
			}
			Collection<PbTeam> groups = rules.freeForAll() ? List.of(neutral) : teams.values();
			for (PbTeam group : groups) {
				if (expectedRound != roundId) return;
				group.startGame(spawns.get(group.getType()), maxHealthPoints);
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
				roundNames.put(p.getUniqueId(), p.getName());
				gameStats.addPlayer(p.getUniqueId(), kitHandler.getKitType(p.getUniqueId()));
			});
			updateRankings();
			updateAliveScores();
			startCountdown();
		} catch (RuntimeException e) {
			if (expectedRound == roundId) cleanupRound();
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
		return gameBoard != null && !cleaningRound && (roundCountdown != null || state != GameState.COUNTING_DOWN);
	}

	void addSpectatorBoard(Player player) {
		gameBoard.addPlayer(player);
		spectators.add(player.getUniqueId());
		timerBar.add(player);
		updateSpectators();
	}

	void removeSpectatorBoard(Player player) {
		clean("timer viewer", () -> timerBar.remove(player.getUniqueId()));
		if (gameBoard == null) return;
		gameBoard.removePlayer(player);
		spectators.remove(player.getUniqueId());
		updateSpectators();
	}

	private void updateSpectators() {
		gameBoard.setLine(12, "İzleyici " + spectators.size());
		gameBoard.setLine(6, "Katılımcı " + size());
	}

	private void createScoreboard() {
		gameBoard = new GameBoard(15, !rules.freeForAll());
		gameBoard.setTitle(Presentation.BRAND);
		allPlayers(p -> gameBoard.addPlayer(p));
		setSessionLine(sessionLine);
		gameBoard.setLine(14, Presentation.mode(rules.mode()));
		updateSpectators();
		if (rules.freeForAll()) return;
		int i = RANKING_LINES + 2;
		for (TeamType teamType : TeamType.values()) {
			PbTeam team = teams.get(teamType);
			Team boardTeam = gameBoard.createTeam(teamType.name(), team.getType().prefixColor);
			
			boardTeam.setOption(Team.Option.NAME_TAG_VISIBILITY, Team.OptionStatus.FOR_OTHER_TEAMS);
			boardTeam.setOption(Team.Option.COLLISION_RULE, Team.OptionStatus.NEVER);
			
			for (UUID playerId : team.getPlayers()) {
				Player player = Bukkit.getPlayer(playerId);
				if (player != null) boardTeam.addEntry(player.getName());
			}
			gameBoard.setLine(i, Message.UI_ALIVE_PLAYERS.format(team.getAlivePlayers().size()) + StringUtil.pad(i));
			gameBoard.setLine(i + 1, teamType.displayName);
			i += 3;
		}
	}
	
	private void updatePreparationBar() {
		int seconds = (preparationStepsLeft + PREPARATION_STEPS_PER_SECOND - 1) / PREPARATION_STEPS_PER_SECOND;
		timerBar.show(paused ? "Hazırlık duraklatıldı" : "Hazırlık", seconds, PREPARATION_SECONDS);
	}

	private void updateMatchBar() {
		timerBar.show(roundStateLabel(), remainingSeconds(), rules.seconds());
	}

	private void startCountdown() {
		long expectedRound = roundId;
		allPlayers(p -> p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, .5f, 1f));
		if (expectedRound != roundId || state != GameState.COUNTING_DOWN) return;
		preparationStepsLeft = PREPARATION_SECONDS * PREPARATION_STEPS_PER_SECOND;
		updatePreparationBar();
		allPlayers(timerBar::add);
		roundCountdown = new BukkitRunnable() {
			@Override
			public void run() {
				if (expectedRound != roundId || state != GameState.COUNTING_DOWN || paused) return;
				if (preparationStepsLeft == PREPARATION_SECONDS * PREPARATION_STEPS_PER_SECOND) {
					allPlayers(p -> p.sendTitle(Message.UI_TITLE_GUNS[0], Message.UI_TITLE_GUNS[1]));
				} else if (preparationStepsLeft == 4 * PREPARATION_STEPS_PER_SECOND) {
					allPlayers(p -> p.sendTitle(Message.UI_TITLE_WATER_BOMBS[0], Message.UI_TITLE_WATER_BOMBS[1]));
				}
				if (expectedRound != roundId || state != GameState.COUNTING_DOWN || paused) return;
				preparationStepsLeft--;
				
				if (preparationStepsLeft <= 0) {
					this.cancel();
					roundCountdown = null;
					setRunning();
					return;
				}
				if (preparationStepsLeft % PREPARATION_STEPS_PER_SECOND == 0) {
					updatePreparationBar();
					allPlayers(p -> p.playSound(p.getLocation(), SoundUtil.RELOAD_SOUND, .5f, 1f));
				}
			}
		};
		roundCountdown.runTaskTimer(plugin, 0, 2);
	}
	
	private void setRunning() {
		if ((rules.respawns() || rules.teamSize() > 0) && !rules.acceptsRoster(size())) {
			rosterInterrupted = true;
			abortRound("Kadro başlangıç sırasında eksildi. Tur iptal edildi.");
			return;
		}
		state = GameState.RUNNING;
		updateMatchBar();
		allPlayers(p -> p.playSound(p.getLocation(), SoundUtil.GAME_START_SOUND, 1.5f, 2f));
		
		if (!rules.respawns()) {
			for (PbTeam team : teams.values()) {
				if (team.getAlivePlayers().isEmpty()) {
					onTeamKill(team);
					return;
				}
			}
		}
		long round = roundId;
		clock = new BukkitRunnable() {
			@Override public void run() {
				if (round != roundId || state != GameState.RUNNING || paused) return;
				elapsedTicks += 1;
				if (elapsedTicks >= rules.seconds() * 20) finishByScore();
				else if (elapsedTicks % 20 == 0) {
					updateMatchBar();
					updateAliveScores();
				}
			}
		};
		clock.runTaskTimer(plugin, 1, 1);
	}

	private void finishByScore() {
		if (rules.freeForAll()) {
			List<UUID> ranked = players.stream().filter(id -> neutral.hasPlayer(id) && isOnline(id))
					.sorted(gameStats.performanceOrder()).limit(2).collect(Collectors.toList());
			UUID leader = ranked.isEmpty() ? null : ranked.get(0);
			if (ranked.size() > 1 && gameStats.performanceOrder().compare(leader, ranked.get(1)) == 0) leader = null;
			completeRound(null, leader);
		} else {
			PbTeam ember = teams.get(TeamType.EMBER);
			PbTeam ice = teams.get(TeamType.ICE);
			int comparison = Integer.compare(teamScore(ember), teamScore(ice));
			completeRound(comparison == 0 ? null : comparison > 0 ? ember : ice, null);
		}
	}

	/** Immutable sidebar data captured on the main thread. */
	public static final class RoundPresentation {
		private final String score;
		private final String outcome;
		private final List<String> top;

		private RoundPresentation(String score, String outcome, List<String> top) {
			this.score = score;
			this.outcome = outcome;
			this.top = List.copyOf(top);
		}

		public String score() { return score; }
		public String outcome() { return outcome; }
		public List<String> top() { return top; }
	}

	public RoundPresentation roundPresentation() {
		if (gameStats == null) return new RoundPresentation("", "", List.of());
		String score = rules.freeForAll() ? "Eleme sınırı " + rules.scoreLimit()
				: (rules.respawns() ? "Skor " : "Hayatta ") + "Ember " + persistedScore(TeamType.EMBER)
				+ " · Ice " + persistedScore(TeamType.ICE) + (rules.respawns() ? " / " + rules.scoreLimit() : "");
		GameStats stats = result == null ? gameStats : result.stats();
		List<String> top = stats.rankedPlayers(3).stream().map(id ->
				stats.rank(id) + ". " + roundNames.getOrDefault(id, id.toString().substring(0, 8))
						+ " " + stats.getKills(id) + "/" + stats.getDeaths(id)).collect(Collectors.toList());
		return new RoundPresentation(score, outcomeLine(), top);
	}

	private int teamScore(PbTeam team) {
		return rules.respawns() ? teamScores.getOrDefault(team.getType(), 0) : team.getAlivePlayers().size();
	}

	public void scheduleRespawn(PbTeam group, UUID id, long round) {
		if (round == roundId && state == GameState.RUNNING && hasPlayer(id) && !pendingRespawns.containsKey(id)) {
			scheduleRespawn(group, id, round, rules.respawnSeconds() * 20L, 0);
		}
	}

	private void scheduleRespawn(PbTeam group, UUID id, long round, long delay, int failures) {
		// Task identity also guards against a callback surviving a quit/rejoin in the same round.
		BukkitTask[] ticket = new BukkitTask[1];
		ticket[0] = Bukkit.getScheduler().runTaskLater(plugin, (Runnable) () -> {
			BooleanSupplier ownsRespawn = () -> round == roundId && state == GameState.RUNNING
					&& hasPlayer(id) && pendingRespawns.get(id) == ticket[0];
			if (!ownsRespawn.getAsBoolean()) {
				pendingRespawns.remove(id, ticket[0]);
				return;
			}
			if (paused) {
				pendingRespawns.remove(id, ticket[0]);
				scheduleRespawn(group, id, round, 20, failures);
				return;
			}
			Player player = Bukkit.getPlayer(id);
			if (player == null || !player.isOnline()) {
				pendingRespawns.remove(id, ticket[0]);
				return;
			}
			boolean spawned = false;
			try {
				Location spawn = chooseRespawn(group, id);
				spawned = spawn != null && group.respawn(player, spawn, ownsRespawn);
			} catch (RuntimeException e) {
				plugin.getLogger().log(java.util.logging.Level.WARNING, "Paintball respawn failed", e);
			}
			boolean stillOwned = ownsRespawn.getAsBoolean();
			pendingRespawns.remove(id, ticket[0]);
			if (!stillOwned) return;
			if (spawned) {
				protectedUntil.put(id, elapsedTicks + rules.protectionSeconds() * 20);
				updateAliveScores();
			} else if (paused) {
				scheduleRespawn(group, id, round, 20, failures);
			} else if (failures == 0) {
				scheduleRespawn(group, id, round, 20, 1);
			} else {
				abortRound("Güvenli yeniden doğma başarısız oldu. Tur iptal edildi.");
			}
		}, delay);
		pendingRespawns.put(id, ticket[0]);
	}

	private Location chooseRespawn(PbTeam group, UUID id) {
		Location best = null;
		double bestDistance = 0;
		for (Location spawn : roundSpawns.get(group.getType())) {
			if (!RoundSpawns.safe(spawn)) continue;
			double distance = Double.POSITIVE_INFINITY;
			for (UUID other : players) {
				if (other.equals(id) || !isAlive(other)) continue;
				Player player = Bukkit.getPlayer(other);
				if (player != null && player.getWorld().equals(spawn.getWorld())) {
					distance = Math.min(distance, player.getLocation().distanceSquared(spawn));
				}
			}
			if (distance >= 4 && distance > bestDistance) {
				best = spawn;
				bestDistance = distance;
			}
		}
		return best;
	}

	private void abortRound(String reason) {
		try {
			allPlayers(p -> p.sendMessage(reason));
		} finally {
			finishRound();
		}
	}

	private void onShoot(SlotClickEvent event) {
		Player player = event.getPlayer();
		UUID playerId = player.getUniqueId();
		
		if (!canAttack(playerId)) {
			event.setCancelled(true);
			return;
		}
		KitType kitType = kitHandler.getKitType(playerId);
		List<Player> coplayers = players.stream().map(Bukkit::getPlayer).filter(java.util.Objects::nonNull).collect(Collectors.toList());
		long round = roundId;
		boolean didShoot = PbKitHandler.getKit(kitType).launchShot(player, combatGroup(playerId), coplayers);
		
		if (didShoot && round == roundId && state == GameState.RUNNING && hasPlayer(playerId)) {
			protectedUntil.remove(playerId);
			gameStats.addGunShot(playerId);
		}
	}
	
	private void onThrowWaterBomb(SlotClickEvent event) {
		UUID playerId = event.getPlayer().getUniqueId();
		
		if (rules.respawns() || !canAttack(playerId)) {
			event.setCancelled(true);
		}
	}
	
	public void damagePlayer(Player target, Player shooter, int bulletDmg) {
		if (state != GameState.RUNNING || paused || resolvingKnockout || bulletDmg <= 0) return;
		UUID targetId = target.getUniqueId();
		UUID shooterId = shooter.getUniqueId();
		PbTeam team = combatGroup(targetId);
		PbTeam scoringTeam = combatGroup(shooterId);
		if (team == null || !team.isAlive(targetId) || scoringTeam == null) return;
		if (targetId.equals(shooterId)) {
			if (bulletDmg == 9001) team.damagePlayer(target, shooter, scoringTeam, bulletDmg);
			return;
		}
		if (protectedUntil.getOrDefault(targetId, 0) > elapsedTicks) return;
		if (rules.freeForAll() || !team.hasPlayer(shooterId)) {
			gameStats.addBulletHit(shooterId);
			team.damagePlayer(target, shooter, scoringTeam, bulletDmg);
		}
	}

	public void duringKnockout(Runnable transition) {
		// Teleport and visibility callbacks can reenter combat before the winner is settled.
		resolvingKnockout = true;
		try {
			transition.run();
		} finally {
			resolvingKnockout = false;
		}
	}

	public void healPlayer(Player target, Player healer) {
		if (rules.respawns() || paused || state != GameState.RUNNING) return;
		PbTeam team = getTeam(healer.getUniqueId());
		
		if (team != null && team.hasPlayer(target.getUniqueId())) {
			team.healPlayer(target);
		}
	}
	
	public void revivePlayer(ArmorStand skelly, Player healer) {
		if (rules.respawns() || paused || state != GameState.RUNNING) return;
		UUID healerId = healer.getUniqueId();
		PbTeam team = getTeam(healerId);
		if (team != null && team.revivePlayer(skelly)) {
			gameStats.addRevive(healerId);
			long round = roundId;
			clean("revive stand", skelly::remove);
			if (round == roundId && state == GameState.RUNNING) updateAliveScores();
		}
	}

	public int recordKill(UUID targetId, UUID shooterId, PbTeam scoringTeam) {
		if (targetId.equals(shooterId)) {
			gameStats.addDeath(targetId);
			return 0;
		}
		gameStats.addKill(shooterId, targetId);
		if (!rules.respawns()) return 0;
		return rules.freeForAll() ? gameStats.getKills(shooterId)
				: teamScores.merge(scoringTeam.getType(), 1, Integer::sum);
	}

	public boolean finishAtScoreLimit(UUID shooterId, PbTeam scoringTeam, int score, Runnable feedback) {
		if (!rules.respawns() || score < rules.scoreLimit()) return false;
		if (rules.freeForAll()) completeRound(null, shooterId, null, feedback);
		else completeRound(scoringTeam, null, null, feedback);
		return true;
	}

	public void broadcastKill(Player target, Player shooter) {
		UUID shooterId = shooter.getUniqueId();
		UUID targetId = target.getUniqueId();
		boolean hasKiller = !targetId.equals(shooterId);
		long round = roundId;
		GameState expectedState = state;
		if (rules.respawns()) {
			String deathDetail = hasKiller ? "Seni eleyen: " + shooter.getName() : "Yeniden doğuş bekleniyor";
			if (expectedState == GameState.OVER) target.sendMessage(ChatColor.RED + "Elendin. " + deathDetail);
			else target.sendTitle("Elendin", deathDetail);
		}
		if (round != roundId || state != expectedState) return;
		if (hasKiller) {
			TeamType victimTeam = initialTeams.get(targetId);
			TeamType killerTeam = initialTeams.get(shooterId);
			ChatColor targetColor = victimTeam == null ? ChatColor.WHITE : victimTeam.prefixColor;
			ChatColor shooterColor = killerTeam == null ? ChatColor.WHITE : killerTeam.prefixColor;
			allPlayers(p -> {
				if (round == roundId && state == expectedState) {
					Message.PLAYER_PAINT.send(p, targetColor + target.getDisplayName() + ChatColor.WHITE,
							shooterColor + shooter.getDisplayName() + ChatColor.WHITE);
				}
			});
		}
		if (round != roundId || state != GameState.RUNNING) return;
		updateRankings();
		if (!rules.respawns()) return;
		updateAliveScores();
	}

	public void onTeamKill(PbTeam killedTeam) {
		onTeamKill(killedTeam, null);
	}

	public void onTeamKill(PbTeam killedTeam, UUID finalKnockout) {
		if (state != GameState.RUNNING || rules.respawns()) return;
		PbTeam other = teams.values().stream().filter(team -> team != killedTeam).findFirst().orElse(null);
		completeRound(other, null, finalKnockout);
	}

	private void completeRound(PbTeam winner, UUID individualWinner) {
		completeRound(winner, individualWinner, null);
	}

	private void completeRound(PbTeam winner, UUID individualWinner, UUID finalKnockout) {
		completeRound(winner, individualWinner, finalKnockout, null);
	}

	private void completeRound(PbTeam winner, UUID individualWinner, UUID finalKnockout, Runnable feedback) {
		if (state != GameState.RUNNING) return;
		state = GameState.OVER;
		PbTeam loser = winner == null ? null : teams.values().stream()
				.filter(team -> team != winner).findFirst().orElse(null);
		Set<UUID> teamWinners = winner == null ? Set.of() : winner.getPlayers();
		teamWinners.forEach(gameStats::setWin);
		if (individualWinner != null) gameStats.setWin(individualWinner);
		Collection<UUID> winners = individualWinner == null ? teamWinners : List.of(individualWinner);
		String label = individualWinner != null ? playerName(individualWinner)
				: winner != null ? winner.getType().displayName : "Berabere";
		RoundResult completed = new RoundResult(gameStats, winner == null ? null : winner.getType(), individualWinner,
				onlineRecipients(winners), loser == null ? List.of() : onlineRecipients(loser.getPlayers()),
				Map.of(TeamType.EMBER, persistedScore(TeamType.EMBER), TeamType.ICE, persistedScore(TeamType.ICE)), label);
		result = completed;
		long round = roundId;
		try {
			clean("timer bar", timerBar::clear);
			persistRound(completed);
			if (feedback != null && round == roundId && state == GameState.OVER) clean("kill feedback", feedback);
			if (finalKnockout != null && loser != null) loser.clearEliminatedKit(finalKnockout, round);
			if (round != roundId || state != GameState.OVER) return;
			if (feedback != null) updateRankings();
			updateAliveScores();
			List<String> lines = completed.stats().rankedPlayers(Integer.MAX_VALUE).stream()
					.map(id -> {
						TeamType team = initialTeams.get(id);
						return (team == null ? "" : team.displayName + " ") + formatRank(completed.stats(), id);
					}).collect(Collectors.toList());
			Consumer<Player> announce = p -> {
				p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, .5f, 1f);
				p.sendTitle(Message.UI_TITLE_WINNER.format(completed.outcomeLabel + ChatColor.WHITE), "");
				p.sendMessage(ChatColor.GOLD + "Tur sonucu — " + completed.outcomeLabel);
				p.sendMessage(ChatColor.GOLD + "Tüm katılımcılar (K/D)");
				lines.forEach(p::sendMessage);
			};
			List<UUID> observers = List.copyOf(spectators);
			allPlayers(announce);
			for (UUID id : observers) {
				Player observer = Bukkit.getPlayer(id);
				if (observer != null && spectators.contains(id)) announce.accept(observer);
			}
		} finally {
			if (round == roundId) scheduleRestart();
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
					finalizeRewards(result);
				} finally {
					if (expectedRound == roundId) {
						finishRound();
					}
				}
			}
		};
		restartTimer.runTaskLater(plugin, 8 * 20);
	}

	private static boolean isOnline(UUID id) {
		Player player = Bukkit.getPlayer(id);
		return player != null && player.isOnline();
	}

	private static List<UUID> onlineRecipients(Collection<UUID> ids) {
		return ids.stream().filter(PbGame::isOnline).collect(Collectors.toList());
	}

	private void finalizeRewards(RoundResult completed) {
		if (completed == null || completed.rewardsDispatched) return;
		completed.rewardsDispatched = true;
		clean("game end commands", commandTrigger::triggerGameEndCommands);
		if (completed.individualWinner() != null && !completed.winners.isEmpty()) {
			clean("individual win commands", () -> commandTrigger.triggerIndividualWinCommands(completed.individualWinner()));
		} else if (!completed.winners.isEmpty()) {
			clean("team win commands", () -> commandTrigger.triggerPlayerWinCommands(completed.winners));
		}
		if (!completed.losers.isEmpty()) {
			clean("team lose commands", () -> commandTrigger.triggerPlayerLoseCommands(completed.losers));
		}
	}

	private void persistRound(RoundResult completed) {
		if (persistenceTicket == null) return;
		boolean finished = completed != null;
		GameStats stats = finished ? completed.stats() : gameStats == null ? new GameStats() : gameStats;
		TeamType winningTeam = finished ? completed.teamWinner() : null;
		EventSnapshot snapshot = new EventSnapshot(eventId, eventSession, "ROUND", eventLobby, rules.mode().name(),
				playedArena.getName(), finished ? "COMPLETED" : "ABORTED",
				winningTeam == null || rules.freeForAll() ? null : winningTeam.name(),
				finished ? completed.individualWinner() : null, eventStarted, System.currentTimeMillis(),
				finished ? 1 : 0, persistedScore(TeamType.EMBER), persistedScore(TeamType.ICE),
				stats.persistenceRows(participants, initialTeams, departed, false, finished));
		persistenceTicket.submit(snapshot);
		persistenceTicket = null;
	}

	String outcomeLine() {
		return result == null ? "" : "Tur sonucu — " + result.outcomeLabel;
	}

	private int persistedScore(TeamType team) {
		if (result != null) return result.finalScores.get(team);
		if (rules.freeForAll()) return 0;
		return rules.respawns() ? teamScores.getOrDefault(team, 0) : teams.get(team).getAlivePlayers().size();
	}

	private void finishRound() {
		cleanupRound();
		onGameEnd.run();
	}

	private void cleanupRound() {
		if (playedArena == null || cleaningRound) return;
		clean("timer bar", timerBar::clear);
		PbArena arena = playedArena;
		persistRound(result);
		cleaningRound = true;
		roundId++;
		state = GameState.OVER;
		BukkitRunnable countdown = roundCountdown;
		BukkitRunnable restart = restartTimer;
		BukkitRunnable timer = clock;
		clock = null;
		paused = false;
		List<BukkitTask> respawns = List.copyOf(pendingRespawns.values());
		pendingRespawns.clear();
		protectedUntil.clear();
		roundCountdown = null;
		restartTimer = null;
		GameBoard board = gameBoard;
		gameBoard = null;
		gameStats = null;
		roundNames.clear();
		spectators.clear();
		List<Projectile> remainingProjectiles = List.copyOf(projectiles);
		projectiles.clear();
		try {
			if (countdown != null) clean("round countdown", countdown::cancel);
			if (restart != null) clean("round restart timer", restart::cancel);
			if (timer != null) clean("round clock", timer::cancel);
			for (BukkitTask respawn : respawns) clean("respawn task", respawn::cancel);
			clean("neutral players", neutral::reset);
			for (Projectile projectile : remainingProjectiles) clean("projectile", projectile::remove);
			for (PbTeam team : teams.values()) clean("team " + team.getType(), team::reset);
			if (board != null) clean("scoreboard", board::clearPlayers);
			clean("arena " + arena.getName(), arena::resetSchemAfterRound);
			finalizeRewards(result);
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

	static String playerName(UUID id) {
		String name = Bukkit.getOfflinePlayer(id).getName();
		return name == null ? id.toString().substring(0, 8) : name;
	}

	private String formatRank(GameStats stats, UUID id) {
		return ChatColor.GRAY + "" + stats.rank(id) + ". " + ChatColor.WHITE + playerName(id)
				+ ChatColor.YELLOW + " " + stats.getKills(id) + "/" + stats.getDeaths(id);
	}

	private void updateRankings() {
		gameBoard.setLine(5, ChatColor.GOLD + "Tüm katılımcılar · İlk3(K/D)");
		List<UUID> ranked = gameStats.rankedPlayers(3);
		for (int i = 0; i < ranked.size(); i++) {
			int line = 4 - i;
			gameBoard.setLine(line, formatRank(gameStats, ranked.get(i)) + StringUtil.pad(line));
		}
	}

	public void updateAliveScores() {
		if (gameBoard == null) return;
		updateSpectators();
		gameBoard.setLine(15, roundStateLabel() + " · " + remainingSeconds() + " sn");
		if (result != null) gameBoard.setLine(9, outcomeLine() + StringUtil.pad(9));
		if (rules.freeForAll()) {
			gameBoard.setLine(7, "Skor sınırı " + rules.scoreLimit());
			return;
		}
		int line = RANKING_LINES + 2;
		for (TeamType type : TeamType.values()) {
			int teamScore = persistedScore(type);
			String score = rules.respawns() ? "Skor " + teamScore + "/" + rules.scoreLimit()
					: Message.UI_ALIVE_PLAYERS.format(teamScore);
			gameBoard.setLine(line, score + StringUtil.pad(line));
			line += 3;
		}
	}

	public void setRoundPlayerHidden(Player player, boolean hidden, BooleanSupplier stillOwned) {
		allPlayers(viewer -> {
			if (!stillOwned.getAsBoolean()) return;
			if (hidden) viewer.hidePlayer(plugin, player);
			else viewer.showPlayer(plugin, player);
		});
	}
	
	void stopRound() {
		cleanupRound();
		result = null;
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
