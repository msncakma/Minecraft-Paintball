package me.gorgeousone.paintball.game;

import me.gorgeousone.paintball.CommandTrigger;
import me.gorgeousone.paintball.ConfigSettings;
import me.gorgeousone.paintball.GameBoard;
import me.gorgeousone.paintball.Message;
import me.gorgeousone.paintball.arena.PbArena;
import me.gorgeousone.paintball.arena.PbArenaHandler;
import me.gorgeousone.paintball.equipment.Equipment;
import me.gorgeousone.paintball.equipment.LobbyEquipment;
import me.gorgeousone.paintball.equipment.SlotClickEvent;
import me.gorgeousone.paintball.kit.PbKitHandler;
import me.gorgeousone.paintball.team.TeamType;
import me.gorgeousone.paintball.util.ConfigUtil;
import me.gorgeousone.paintball.util.ItemUtil;
import me.gorgeousone.paintball.util.LocationUtil;
import me.gorgeousone.paintball.util.SoundUtil;
import me.gorgeousone.paintball.util.StringUtil;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.logging.Level;

/**
 * Class to manage players joined in a lobby and to run a game start countdown when enough players are in the lobby.
 */
public class PbLobby {

	private static final Set<Integer> ANNOUNCEMENT_INTERVALS = Set.of(300, 240, 180, 120, 60, 30, 20, 10, 3, 2, 1);

	private final JavaPlugin plugin;
	private final PbLobbyHandler lobbyHandler;
	private final PbKitHandler kitHandler;

	private final String name;
	private Location joinSpawn;
	private Location exitSpawn;
	private final List<PbArena> arenas;
	private final PbGame game;
	private final Map<UUID, Membership> memberships = new HashMap<>();
	private final Set<UUID> departing = new LinkedHashSet<>();
	private final Set<UUID> spectators = new LinkedHashSet<>();
	private final TeamQueue teamQueue;
	private final MapVoting mapVoting;
	private final PbCountdown countdown;
	private final PbCountdown intermission;
	private RoundRules rules;
	private SessionSettings sessionSettings = SessionSettings.DEFAULT;
	private PbSession session;
	private boolean rotating;
	private Equipment equipment;
	private GameBoard board;
	private boolean closed;

	private static final class Membership {
		boolean prepared;
	}

	public PbLobby(
			String name,
			Location joinSpawn,
			JavaPlugin plugin,
			PbLobbyHandler lobbyHandler,
			PbKitHandler kitHandler,
			CommandTrigger commandTrigger) {
		this.lobbyHandler = lobbyHandler;
		this.kitHandler = kitHandler;
		this.plugin = plugin;

		this.name = name;
		this.joinSpawn = LocationUtil.cleanSpawn(joinSpawn);

		this.arenas = new LinkedList<>();
		this.teamQueue = new TeamQueue();
		this.mapVoting = new MapVoting();
		this.game = new PbGame(plugin, kitHandler, this::returnToLobby, commandTrigger);

		this.equipment = new LobbyEquipment(teamQueue::onQueueForTeam, this::onMapVote, this::onSelectKit, this::onQuit, kitHandler);
		this.countdown = new PbCountdown(this::onCountdownTick, this::onCountdownEnd, plugin);
		this.intermission = new PbCountdown(seconds -> {
			if (session != null) session.intermissionLeft = seconds;
			updateLobbyBoard();
		}, this::continueSession, plugin);
		createGameBoard();
	}

	/**
	 * Updates the UI of the lobby board and the equipment of all players in the lobby.
	 * Item names will only update after rejoining the lobby (too complicated to update
	 */
	public void updateUi() {
		this.equipment = new LobbyEquipment(teamQueue::onQueueForTeam, this::onMapVote, this::onSelectKit, this::onQuit, kitHandler);
		board.setLine(6, Message.UI_PLAYERS);
		board.setLine(3, Message.UI_LOBBY);
		updateLobbyBoard();

		if (game.isRunning()) {
			game.updateUi();
		} else {
			game.allPlayers(p -> {
				board.addPlayer(p);
				equipment.updateNames(p);
			});
		}
	}

	public String getName() {
		return name;
	}

	public Location getJoinSpawn() {
		return joinSpawn;
	}

	public void setJoinSpawn(Location pos) {
		this.joinSpawn = LocationUtil.cleanSpawn(pos);
		lobbyHandler.saveLobby(this);
	}

	public Location getExitSpawn() {
		return exitSpawn != null ? exitSpawn : joinSpawn.getWorld().getSpawnLocation();
	}

	public void setExitSpawn(Location pos) {
		this.exitSpawn = LocationUtil.cleanSpawn(pos);
		lobbyHandler.saveLobby(this);
	}

	public Equipment getEquip() {
		return game.isRunning() ? game.getEquip() : equipment;
	}

	public PbGame getGame() {
		return game;
	}

	boolean ownsPlayer(UUID playerId) {
		return memberships.containsKey(playerId) || departing.contains(playerId);
	}

	public boolean hasPlayer(UUID playerId) {
		return game.hasPlayer(playerId) || isSpectating(playerId);
	}

	public boolean isSpectating(UUID playerId) {
		return spectators.contains(playerId);
	}

	enum Admission { PLAYER, SPECTATOR, FULL }

	static Admission admission(GameState state, int players, int spectators, int max) {
		if (players + spectators >= max) return Admission.FULL;
		return state == GameState.LOBBYING ? Admission.PLAYER : Admission.SPECTATOR;
	}

	public void hideSpectatorsFrom(Player viewer) {
		for (UUID id : spectators) {
			Player spectator = Bukkit.getPlayer(id);
			if (spectator != null && !id.equals(viewer.getUniqueId())) {
				viewer.hidePlayer(plugin, spectator);
			}
		}
	}

	public Location getSpectatorSpawn() {
		return game.spectatorSpawn();
	}

	public RoundRules getRules() {
		return rules == null ? RoundRules.defaults() : rules;
	}

	public SessionSettings getSessionSettings() {
		return sessionSettings;
	}

	public void configure(RoundRules profile, SessionSettings settings) {
		if (session != null || game.isRunning() || rotating) throw new IllegalStateException("Önce mevcut turu veya oturumu bitirin.");
		if (memberships.size() > profile.rosterLimit()) throw new IllegalArgumentException("Yeni kapasite mevcut kadrodan küçük.");
		rules = java.util.Objects.requireNonNull(profile);
		sessionSettings = java.util.Objects.requireNonNull(settings);
		countdown.cancel();
		lobbyHandler.saveLobby(this);
		updateLobbyBoard();
	}

	public String sessionStatus() {
		if (session == null) return game.isRunning() ? "Tek tur oynanıyor." : "Etkin oturum yok.";
		String status = session.paused ? "Duraklatıldı" : session.waiting ? "Kadro bekleniyor"
				: game.isRunning() ? "Tur oynanıyor" : "Ara (" + session.intermissionLeft + " sn)";
		return session.progress() + " · " + status + " · " + session.roster.size() + "/" + session.rules.rosterLimit()
				+ (session.rules.freeForAll() ? "" : " · " + teamWins(session));
	}

	public String profileStatus() {
		RoundRules profile = getRules();
		return profile.mode() + " · Kapasite " + profile.rosterLimit() + (profile.freeForAll() ? "" : " · Takım başı " + (profile.teamSize() == 0 ? "esnek" : profile.teamSize()))
				+ " · Süre " + profile.seconds() + " sn"
				+ (profile.respawns() ? " · Skor " + profile.scoreLimit()
				+ " · Respawn " + profile.respawnSeconds() + " sn · Koruma " + profile.protectionSeconds() + " sn" : "")
				+ " · " + sessionSettings.rounds() + " tur · Ara " + sessionSettings.intermissionSeconds()
				+ " sn · " + sessionSettings.teamPolicy();
	}

	private static String teamWins(PbSession current) {
		return "Ember " + current.teamWins.getOrDefault(TeamType.EMBER, 0)
				+ " / Ice " + current.teamWins.getOrDefault(TeamType.ICE, 0);
	}

	/**
	 * Adds a player to the lobby and teleports them to the join spawn, saves and replaces their inventory.
	 */
	public void joinPlayer(Player player) {
		UUID playerId = player.getUniqueId();

		PbLobby currentLobby = lobbyHandler.getLobby(playerId);
		if (currentLobby != null) {
			throw new IllegalArgumentException(Message.LOBBY_ALREADY_JOINED.format(currentLobby.getName()));
		}
		if (closed || lobbyHandler.isClosing()) {
			throw new IllegalStateException("This Paintball lobby is closing.");
		}
		GameState state = game.getState();
		long round = game.getRoundId();
		if (rotating) throw new IllegalStateException("Paintball turu değişiyor. Birazdan tekrar katılabilirsiniz.");
		Admission admission = admission(state, memberships.size(), 0, getRules().rosterLimit());
		if (admission == Admission.FULL) {
			throw new IllegalStateException(Message.LOBBY_FULL.format(name));
		}
		boolean spectating = admission == Admission.SPECTATOR;
		if (spectating && !game.canSpectate()) {
			throw new IllegalStateException("Wait until the Paintball arena is ready.");
		}
		Location spawn = spectating ? getSpectatorSpawn() : joinSpawn;
		World world = spawn.getWorld();
		if (!player.getWorld().equals(world)) {
			throw new IllegalStateException("Enter the Paintball world's lobby before joining.");
		}
		ItemUtil.saveInventory(player, getExitSpawn(), plugin);
		Membership membership = new Membership();
		memberships.put(playerId, membership);
		try {
			if (!LocationUtil.tpWithinWorld(player, spawn)) {
				throw new IllegalStateException("Could not teleport you to Paintball.");
			}
			checkAdmission(player, membership, state, round, world);
			membership.prepared = true;
			ItemUtil.preparePlayer(player, () -> checkAdmission(player, membership, state, round, world));
			GameMode mode = spectating ? GameMode.SPECTATOR : GameMode.ADVENTURE;
			player.setGameMode(mode);
			checkAdmission(player, membership, state, round, world);
			if (player.getGameMode() != mode) throw new IllegalStateException("Paintball game mode change was cancelled.");
			if (spectating) {
				player.setAllowFlight(true);
				player.setFlying(true);
				player.setCollidable(false);
				spectators.add(playerId);
				Bukkit.getOnlinePlayers().forEach(this::hideSpectatorsFrom);
				game.addSpectatorBoard(player);
				player.sendMessage("Maç devam ediyor. İzleyicisin.");
			} else {
				equipment.equip(player);
				board.addPlayer(player);
				game.joinPlayer(playerId);
				updateLobbyBoard();
				maybeCountdown();
				Message.LOBBY_YOU_JOIN.send(player, name);
				if (arenas.isEmpty()) Message.LOBBY_ARENA_MISSING.send(player, name);
			}
			checkAdmission(player, membership, state, round, world);
			if (session != null) {
				session.roster.add(playerId);
				updateLobbyBoard();
				if (session.waiting && !session.paused && session.rules.acceptsRoster(session.roster.size())) {
					startIntermission(session.intermissionLeft);
				}
			}
		} catch (RuntimeException e) {
			if (hasMembership(playerId, membership)) detachPlayer(player, true, true);
			throw e;
		}
	}

	private void checkAdmission(Player player, Membership membership, GameState state, long round, World world) {
		if (!ownsPlayerState(player, membership, state, round) || !world.equals(player.getWorld())) {
			throw new IllegalStateException("Paintball admission was interrupted.");
		}
	}

	private boolean ownsPlayerState(Player player, Membership membership, GameState state, long round) {
		return player.isOnline() && hasMembership(player.getUniqueId(), membership)
				&& game.getRoundId() == round && game.getState() == state;
	}

	private void onQuit(SlotClickEvent slotClickEvent) {
		removePlayer(slotClickEvent.getPlayer(), true);
	}

	public void removePlayer(Player player, boolean doTeleport) {
		detachPlayer(player, doTeleport, false);
	}

	private void detachPlayer(Player player, boolean doTeleport, boolean rollback) {
		UUID id = player.getUniqueId();
		Membership membership = memberships.remove(id);
		if (membership == null) return;
		departing.add(id);
		boolean wasSpectator = spectators.remove(id);
		boolean wasParticipant = game.hasPlayer(id);
		try {
			if (session != null) session.roster.remove(id);
			teamQueue.removePlayer(id);
			mapVoting.removeVote(id);
			if (wasSpectator) {
				cleanMembership(id, () -> game.removeSpectatorBoard(player));
				for (Player viewer : Bukkit.getOnlinePlayers()) {
					cleanMembership(id, () -> viewer.showPlayer(plugin, player));
				}
			} else {
				if (wasParticipant) cleanMembership(id, () -> game.removePlayer(id));
				cleanMembership(id, () -> board.removePlayer(player));
				if (!getRules().acceptsRoster(game.size())) cleanMembership(id, countdown::cancel);
				cleanMembership(id, this::updateLobbyBoard);
			}
			cleanMembership(id, () -> kitHandler.removePlayer(id));
		} finally {
			try {
				boolean restored = rollback || (!wasParticipant && !wasSpectator)
						? ItemUtil.rollbackPlayerBackup(player, plugin, membership.prepared)
						: ItemUtil.loadPlayerBackup(player, plugin, doTeleport, membership.prepared);
				if (restored && !rollback && (wasParticipant || wasSpectator)) Message.PLAYER_LEAVE.send(player, name);
			} finally {
				departing.remove(id);
			}
		}
	}

	private void cleanMembership(UUID id, Runnable cleanup) {
		try {
			cleanup.run();
		} catch (RuntimeException e) {
			plugin.getLogger().log(Level.SEVERE, "Could not clean Paintball membership " + id, e);
		}
	}

	public boolean hasMembership(UUID playerId, Object membership) {
		return membership != null && memberships.get(playerId) == membership;
	}

	public Object getMembership(UUID playerId) {
		return memberships.get(playerId);
	}

	private void onSelectKit(SlotClickEvent event) {
		kitHandler.openKitSelectUI(event.getPlayer());
	}

	private void onMapVote(SlotClickEvent slotClickEvent) {
		Player player = slotClickEvent.getPlayer();
		MapVoting.openMapVoteUI(player, getArenas(), arenas.indexOf(mapVoting.getVote(player.getUniqueId())));
	}

	public void addMapVote(Player player, Inventory mapVoter, int arenaIdx) {
		UUID playerId = player.getUniqueId();

		if (arenaIdx < 0 || arenaIdx >= arenas.size()) {
			return;
		}
		PbArena lastVote = mapVoting.getVote(playerId);
		mapVoting.toggleVote(playerId, arenas.get(arenaIdx));
		MapVoting.toggleMapVote(mapVoter, arenaIdx, arenas.indexOf(lastVote));
		player.playSound(player.getEyeLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 2f);
	}

	public List<PbArena> getArenas() {
		return new LinkedList<>(arenas);
	}

	public void linkArena(PbArena arena) {
		if (arenas.contains(arena)) {
			throw new IllegalArgumentException(Message.ARENA_ALREADY_LINKED.format(arena.getName(), name));
		}
		arenas.add(arena);

		maybeCountdown();
	}

	public void unlinkArena(PbArena arena) {
		if (!arenas.contains(arena)) {
			throw new IllegalArgumentException(Message.ARENA_NOT_LINKED.format(arena.getName()));
		}
		arenas.remove(arena);
		lobbyHandler.saveLobby(this);
	}

	private void onCountdownTick(int secondsLeft) {
		updateLobbyBoard();

		if (ANNOUNCEMENT_INTERVALS.contains(secondsLeft)) {
			game.allPlayers(p -> {
				Message.LOBBY_COUNTDOWN.send(p, secondsLeft);
				p.playSound(p.getLocation(), SoundUtil.COUNTDOWN_SOUND, .5f, 1f);
			});
		}
	}

	private void onCountdownEnd() {
		try {
			startGame();
		} catch (IllegalArgumentException | IllegalStateException e) {
			game.allPlayers(p -> StringUtil.msgPlain(p, e.getMessage()));
		}
	}

	public void startGame() {
		startGame(false);
	}

	public void startGame(boolean randomTeams) {
		assertCanStart();
		TeamQueue.Policy policy = randomTeams ? TeamQueue.Policy.SHUFFLE : sessionSettings.teamPolicy();
		Map<UUID, TeamType> assignment = assignment(getRules(), policy, Map.of(), null);
		Map<PbArena, Map<TeamType, List<Location>>> compatible = new java.util.LinkedHashMap<>();
		for (PbArena arena : arenas) {
			Map<TeamType, List<Location>> spawns = compatibleSpawns(arena, getRules(), assignment);
			if (spawns != null) compatible.put(arena, spawns);
		}
		if (compatible.isEmpty()) throw noArena();
		PbArena arena = mapVoting.pickArena(List.copyOf(compatible.keySet()));
		launchRound(arena, getRules(), assignment, compatible.get(arena));
		teamQueue.clear();
	}

	public void startSession() {
		assertCanStart();
		PbSession created = new PbSession(getRules(), sessionSettings, arenas, game.playerIds());
		startSessionRound(created, true);
	}

	public void pauseSession() {
		PbSession current = requireSession();
		current.paused = true;
		intermission.cancel();
		game.setPaused(true);
		game.updateAliveScores();
		updateLobbyBoard();
	}

	public void resumeSession() {
		PbSession current = requireSession();
		if (!current.paused) throw new IllegalStateException("Oturum zaten devam ediyor.");
		current.paused = false;
		game.setPaused(false);
		game.updateAliveScores();
		if (!game.isRunning()) startIntermission(current.intermissionLeft);
		updateLobbyBoard();
	}

	public void stopSession() {
		PbSession current = requireSession();
		if (rotating || game.isCleaningRound()) throw new IllegalStateException("Tur değişimi sürüyor.");
		PbGame.RoundResult completed = game.getResult();
		if (completed != null) current.record(completed);
		try {
			endSession("Oturum yönetici tarafından durduruldu.");
		} finally {
			game.stopRound();
			returnMembers(true);
		}
	}

	public void stopGame() {
		if (session != null) {
			stopSession();
		} else if (game.isRunning() && !rotating && !game.isCleaningRound()) {
			game.stopRound();
			returnMembers(false);
		} else {
			throw new IllegalStateException("Durdurulacak tur yok.");
		}
	}

	private PbSession requireSession() {
		if (session == null) throw new IllegalStateException("Etkin oturum yok.");
		return session;
	}

	private void assertCanStart() {
		if (closed || game.isRunning() || session != null || rotating) {
			throw new IllegalStateException("Paintball lobisi yeni başlangıca hazır değil.");
		}
		if (!getRules().acceptsRoster(game.size())) {
			throw new IllegalStateException("Geçerli kadro bu profil için yeterli değil (" + game.size() + ").");
		}
	}

	private Map<UUID, TeamType> assignment(RoundRules profile, TeamQueue.Policy policy,
	                                      Map<UUID, TeamType> previous, GameStats stats) {
		for (UUID id : game.playerIds()) {
			Player player = Bukkit.getPlayer(id);
			if (player == null || !player.isOnline() || !joinSpawn.getWorld().equals(player.getWorld())) {
				throw new IllegalStateException("Kadroda çevrimdışı veya başka dünyada bir oyuncu var.");
			}
		}
		return profile.freeForAll() ? Map.of() : teamQueue.plan(game.playerIds(), policy, previous, stats);
	}

	private Map<TeamType, List<Location>> compatibleSpawns(PbArena arena, RoundRules profile,
	                                                       Map<UUID, TeamType> assignment) {
		if (!arena.isIdle() || !arenas.contains(arena)) return null;
		try {
			return RoundSpawns.plan(arena, joinSpawn.getWorld(), profile, assignment, game.size());
		} catch (IllegalArgumentException e) {
			return null;
		}
	}

	private IllegalStateException noArena() {
		return new IllegalStateException("Kadro için boş, güvenli ve uyumlu bir bağlı arena yok.");
	}

	private void launchRound(PbArena arena, RoundRules profile, Map<UUID, TeamType> assignment,
	                         Map<TeamType, List<Location>> spawns) {
		countdown.cancel();
		try {
			game.start(arena, assignment, profile, ConfigSettings.PLAYER_HEALTH_POINTS, spawns, board::removePlayer);
		} catch (RuntimeException e) {
			if (!closed && !game.isRunning()) {
				long round = game.getRoundId();
				game.allPlayers(p -> cleanMembership(p.getUniqueId(), () -> returnPlayer(p, round)));
			}
			throw e;
		}
	}

	private void startSessionRound(PbSession current, boolean first) {
		Map<UUID, TeamType> assignment = assignment(current.rules, current.settings.teamPolicy(),
				current.previousTeams, current.totals);
		for (int offset = 0; offset < current.rotation.size(); offset++) {
			int index = (current.nextArena + offset) % current.rotation.size();
			PbArena arena = current.rotation.get(index);
			Map<TeamType, List<Location>> spawns = compatibleSpawns(arena, current.rules, assignment);
			if (spawns == null) continue;
			session = current;
			current.waiting = false;
			current.nextArena = (index + 1) % current.rotation.size();
			current.previousTeams = assignment;
			game.setSessionLine(current.progress());
			try {
				launchRound(arena, current.rules, assignment, spawns);
			} catch (RuntimeException e) {
				if (first && session == current) endSession("Oturum başlatılamadı.");
				throw e;
			}
			return;
		}
		throw noArena();
	}

	private void continueSession() {
		PbSession current = session;
		if (closed || current == null || current.paused || game.isRunning()) return;
		if (!current.rules.acceptsRoster(game.size())) {
			current.waiting = true;
			updateLobbyBoard();
			return;
		}
		try {
			startSessionRound(current, false);
		} catch (RuntimeException e) {
			endSession("Oturum sona erdi. " + e.getMessage());
			updateLobbyBoard();
		}
	}

	private void startIntermission(int seconds) {
		session.waiting = false;
		session.intermissionLeft = seconds;
		if (!session.paused && !intermission.isRunning()) intermission.start(seconds);
	}

	private void endSession(String reason) {
		PbSession current = session;
		session = null;
		intermission.cancel();
		game.setSessionLine("");
		if (current == null) return;
		List<String> ranking = current.totals.rankedPlayers(Integer.MAX_VALUE).stream()
				.map(id -> current.totals.rank(id) + ". " + PbGame.playerName(id) + " "
						+ current.totals.getKills(id) + "/" + current.totals.getDeaths(id))
				.collect(Collectors.toList());
		for (UUID id : List.copyOf(current.roster)) {
			Player player = Bukkit.getPlayer(id);
			if (player == null) continue;
			player.sendMessage(reason + " Tamamlanan tur " + current.completed + "/" + current.settings.rounds());
			if (!current.rules.freeForAll()) player.sendMessage(teamWins(current));
			ranking.forEach(player::sendMessage);
		}
	}

	private String sessionWinner(PbSession current) {
		if (current.rules.freeForAll()) {
			List<UUID> ranks = current.totals.rankedPlayers(2);
			if (ranks.isEmpty() || (ranks.size() > 1 && current.totals.rank(ranks.get(1)) == 1)) return "Berabere.";
			return "Oturum birincisi " + PbGame.playerName(ranks.get(0)) + ".";
		}
		int ember = current.teamWins.getOrDefault(TeamType.EMBER, 0);
		int ice = current.teamWins.getOrDefault(TeamType.ICE, 0);
		if (ember == ice) return "Berabere.";
		return "Oturum galibi " + (ember > ice ? TeamType.EMBER.displayName : TeamType.ICE.displayName) + ".";
	}

	public void returnToLobby() {
		if (closed) return;
		PbGame.RoundResult completed = game.takeResult();
		PbSession current = session;
		returnMembers(current != null);
		if (closed) return;
		if (current == null) {
			maybeCountdown();
		} else if (current != session) {
			return;
		} else if (completed == null && game.wasRosterInterrupted()) {
			if (current.rules.acceptsRoster(game.size())) startIntermission(current.settings.intermissionSeconds());
			else {
				current.waiting = true;
				current.intermissionLeft = 0;
			}
		} else if (completed == null) {
			endSession("Tur iptal edildi. Oturum sona erdi.");
		} else {
			current.record(completed);
			if (current.completed >= current.settings.rounds()) {
				endSession("Oturum tamamlandı. " + sessionWinner(current));
			} else if (!current.rules.acceptsRoster(game.size())) {
				current.waiting = true;
				current.intermissionLeft = 0;
			} else {
				startIntermission(current.settings.intermissionSeconds());
			}
		}
		updateLobbyBoard();
	}

	private void returnMembers(boolean keepSpectators) {
		if (closed || rotating) return;
		rotating = true;
		try {
			long round = game.getRoundId();
			for (UUID id : List.copyOf(spectators)) {
				Player player = Bukkit.getPlayer(id);
				if (player == null) {
					spectators.remove(id);
					memberships.remove(id);
					if (session != null) session.roster.remove(id);
				} else if (keepSpectators) {
					cleanMembership(id, () -> promoteSpectator(player, round));
				} else {
					cleanMembership(id, () -> removePlayer(player, true));
				}
			}
			for (UUID id : game.playerIds()) {
				Player player = Bukkit.getPlayer(id);
				if (player != null) cleanMembership(id, () -> returnPlayer(player, round));
				else {
					game.removePlayer(id);
					memberships.remove(id);
					if (session != null) session.roster.remove(id);
				}
			}
		} finally {
			rotating = false;
		}
		updateLobbyBoard();
	}

	private void promoteSpectator(Player player, long round) {
		UUID id = player.getUniqueId();
		Membership membership = memberships.get(id);
		try {
			player.setGameMode(GameMode.ADVENTURE);
			if (!ownsPlayerState(player, membership, GameState.LOBBYING, round)) return;
			if (player.getGameMode() != GameMode.ADVENTURE) throw new IllegalStateException("Game mode transition cancelled.");
			for (Player viewer : Bukkit.getOnlinePlayers()) viewer.showPlayer(plugin, player);
			spectators.remove(id);
			game.joinPlayer(id);
		} catch (RuntimeException e) {
			if (hasMembership(id, membership)) removePlayer(player, true);
			throw e;
		}
	}

	private void maybeCountdown() {
		if (!closed && session == null && !rotating && !game.isRunning() && getRules().acceptsRoster(game.size())
				&& !countdown.isRunning()) {
			countdown.start(ConfigSettings.COUNTDOWN_SECS);
		}
	}

	private void returnPlayer(Player player, long round) {
		UUID id = player.getUniqueId();
		Membership membership = memberships.get(id);
		if (!ownsPlayerState(player, membership, GameState.LOBBYING, round)) return;
		Location spawn = joinSpawn;
		try {
			boolean teleported = LocationUtil.tpWithinWorld(player, spawn);
			if (!ownsPlayerState(player, membership, GameState.LOBBYING, round)) return;
			if (!teleported) {
				removePlayer(player, true);
				return;
			}
			ItemUtil.preparePlayer(player, () -> checkAdmission(player, membership, GameState.LOBBYING, round, spawn.getWorld()));
			equipment.equip(player);
			board.addPlayer(player);
		} catch (RuntimeException e) {
			if (ownsPlayerState(player, membership, GameState.LOBBYING, round)) removePlayer(player, true);
			throw e;
		}
	}

	public void reset() {
		closed = true;
		try {
			countdown.cancel();
			intermission.cancel();
			session = null;
		} finally {
			try {
				game.stopRound();
			} finally {
				for (UUID id : List.copyOf(memberships.keySet())) {
					Player player = Bukkit.getPlayer(id);
					if (player == null) continue;
					try {
						removePlayer(player, true);
					} catch (RuntimeException e) {
						plugin.getLogger().log(Level.SEVERE, "Could not close Paintball membership " + id, e);
					}
				}
				memberships.clear();
				spectators.clear();
				game.reset();
			}
		}
	}

	private void createGameBoard() {
		board = new GameBoard(7);
		board.setTitle(Message.UI_WAIT_FOR_PLAYERS);
		board.setLine(6, Message.UI_PLAYERS);
		board.setLine(5, game.size() + "/" + getRules().rosterLimit());
		board.setLine(3, Message.UI_LOBBY);
		board.setLine(2, name);
	}

	/**
	 * Updates the countdown in the title of the lobby board and current player count.
	 */
	private void updateLobbyBoard() {
		if (session != null) {
			board.setTitle(session.progress());
			board.setLine(1, session.paused ? "Duraklatıldı" : session.waiting ? "Kadro bekleniyor"
					: "Ara " + session.intermissionLeft + " sn");
		} else if (!countdown.isRunning()) {
			board.setLine(1, getRules().mode().name());
			board.setTitle(Message.UI_WAIT_FOR_PLAYERS);
		} else {
			board.setTitle(Message.UI_COUNTDOWN.format(countdown.getSecondsLeft()));
			board.setLine(1, getRules().mode().name());
		}
		board.setLine(5, game.size() + "/" + getRules().rosterLimit());
	}

	public void toYml(ConfigurationSection parentSection) {
		ConfigurationSection section = parentSection.createSection(name);
		section.set("spawn", ConfigUtil.spawnToYmlString(joinSpawn, true));

		if (exitSpawn != null) {
			section.set("exit", ConfigUtil.spawnToYmlString(exitSpawn, true));
		}
		List<String> arenaNames = arenas.stream().map(PbArena::getName).collect(Collectors.toList());
		section.set("arenas", arenaNames);
		if (rules != null) {
			ConfigurationSection roundSection = section.createSection("round");
			rules.write(roundSection);
		}
		if (rules != null || sessionSettings != SessionSettings.DEFAULT) {
			ConfigurationSection sessionSection = section.createSection("session");
			sessionSection.set("rounds", sessionSettings.rounds());
			sessionSection.set("intermission-seconds", sessionSettings.intermissionSeconds());
			sessionSection.set("team-policy", sessionSettings.teamPolicy().name());
		}
	}

	public static PbLobby fromYml(
			String name,
			ConfigurationSection parentSection,
			JavaPlugin plugin,
			PbLobbyHandler lobbyHandler,
			PbArenaHandler arenaHandler,
			PbKitHandler kitHandler,
			CommandTrigger commandTrigger) {
		ConfigurationSection section = parentSection.getConfigurationSection(name);

		try {
			ConfigUtil.assertKeyExists(section, "spawn");
			ConfigUtil.assertKeyExists(section, "arenas");
			Location spawnPos = ConfigUtil.spawnFromYmlString(section.getString("spawn"));
			PbLobby lobby = new PbLobby(name, spawnPos, plugin, lobbyHandler, kitHandler, commandTrigger);

			ConfigurationSection roundSection = section.getConfigurationSection("round");
			if (roundSection != null) lobby.rules = RoundRules.read(roundSection);
			ConfigurationSection sessionSection = section.getConfigurationSection("session");
			if (sessionSection != null) {
				lobby.sessionSettings = new SessionSettings(sessionSection.getInt("rounds", 3),
						sessionSection.getInt("intermission-seconds", 10), TeamQueue.Policy.valueOf(
						sessionSection.getString("team-policy", "PRESERVE").toUpperCase(Locale.ROOT)));
			}

			if (section.contains("exit")) {
				lobby.exitSpawn = LocationUtil.cleanSpawn(ConfigUtil.spawnFromYmlString(section.getString("exit")));
			}
			List<String> arenaNames = section.getStringList("arenas");
			lobbyHandler.linkLoadedArenas(lobby, arenaNames.stream().map(arenaHandler::getArena).collect(Collectors.toList()));

			lobby.updateLobbyBoard();
			plugin.getLogger().info(String.format("  %s loaded", name));
			return lobby;
		} catch (IllegalArgumentException e) {
			throw new IllegalArgumentException(String.format("Could not load lobby %s: %s", name, e.getMessage()));
		}
	}
}
