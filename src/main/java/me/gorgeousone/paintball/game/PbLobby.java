package me.gorgeousone.paintball.game;

import me.gorgeousone.paintball.PaintballPlugin;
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
import me.gorgeousone.paintball.kit.KitType;
import me.gorgeousone.paintball.menu.Presentation;
import me.gorgeousone.paintball.stats.EventSnapshot;
import me.gorgeousone.paintball.stats.StatsService;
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
	private final TimerBossBar timerBar = new TimerBossBar();
	private final PbGame game;
	private final Map<UUID, Membership> memberships = new HashMap<>();
	private final Set<UUID> departing = new LinkedHashSet<>();
	private final Set<UUID> spectators = new LinkedHashSet<>();
	private final TeamQueue teamQueue;
	private final MapVoting mapVoting;
	private final PbCountdown countdown;
	private final PbCountdown intermission;
	private int countdownTotal;
	private int intermissionTotal;
	private RoundRules rules;
	private SessionSettings sessionSettings = SessionSettings.DEFAULT;
	private PbSession session;
	private boolean rotating;
	private LobbyEquipment equipment;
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
		this.joinSpawn = LocationUtil.cleanSpawn(joinSpawn.clone());

		this.arenas = new LinkedList<>();
		this.teamQueue = new TeamQueue();
		this.mapVoting = new MapVoting();
		this.game = new PbGame(plugin, kitHandler, this::returnToLobby, commandTrigger, timerBar);

		this.equipment = new LobbyEquipment(teamQueue::onQueueForTeam, this::onMapVote, this::onSelectKit, this::onQuit, kitHandler);
		this.countdown = new PbCountdown(this::onCountdownTick, this::onCountdownEnd, plugin);
		this.intermission = new PbCountdown(seconds -> {
			if (session != null) {
				session.intermissionLeft = seconds;
				updateIntermissionBar();
			}
			updateLobbyBoard();
		}, () -> {
			timerBar.clear();
			continueSession();
		}, plugin);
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
		Location previous = joinSpawn;
		joinSpawn = LocationUtil.cleanSpawn(pos.clone());
		try {
			lobbyHandler.saveLobby(this);
		} catch (RuntimeException e) {
			joinSpawn = previous;
			throw e;
		}
		settingsRevision++;
	}

	public Location getExitSpawn() {
		return exitSpawn != null ? exitSpawn : joinSpawn.getWorld().getSpawnLocation();
	}

	public void setExitSpawn(Location pos) {
		Location previous = exitSpawn;
		exitSpawn = LocationUtil.cleanSpawn(pos.clone());
		try {
			lobbyHandler.saveLobby(this);
		} catch (RuntimeException e) {
			exitSpawn = previous;
			throw e;
		}
		settingsRevision++;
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

	public int spectatorCount() { return spectators.size(); }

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

	private final Map<Integer, LobbyProfile> savedProfiles = new java.util.HashMap<>();
	private long settingsRevision;

	public boolean usesServerTuning() {
		return session != null || game.isRunning() || game.isCleaningRound() || rotating || countdown.isRunning();
	}

	public List<?> menuState() {
		return List.of(settingsRevision, game.getRoundId(), game.getState(), session == null ? this : session,
				session != null && session.paused, session != null && session.waiting, closed, rotating, Map.copyOf(memberships), countdown.isRunning(),
				getArenas());
	}

	public void assertConfigurable() {
		if (closed || session != null || game.isRunning() || game.isCleaningRound() || rotating) {
			throw new IllegalStateException("Önce mevcut turu veya oturumu bitir.");
		}
	}

	public void configure(RoundRules profile, SessionSettings settings) {
		assertConfigurable();
		RoundRules effective = profile == null ? RoundRules.defaults() : profile;
		if (memberships.size() > effective.rosterLimit()) throw new IllegalArgumentException("Yeni kapasite mevcut kadrodan küçük.");
		RoundRules previousRules = rules;
		SessionSettings previousSettings = sessionSettings;
		sessionSettings = java.util.Objects.requireNonNull(settings);
		rules = profile;
		try {
			lobbyHandler.saveLobby(this);
		} catch (RuntimeException e) {
			rules = previousRules;
			sessionSettings = previousSettings;
			throw e;
		}
		settingsRevision++;
		cancelLobbyCountdown();
		maybeCountdown();
		updateLobbyBoard();
	}

	public LobbyProfile savedProfile(int slot) {
		return savedProfiles.get(slot);
	}

	public void saveProfile(int slot) {
		assertConfigurable();
		LobbyProfile previous = savedProfiles.put(slot, new LobbyProfile(getRules(), sessionSettings));
		try {
			lobbyHandler.saveLobby(this);
		} catch (RuntimeException e) {
			if (previous == null) savedProfiles.remove(slot);
			else savedProfiles.put(slot, previous);
			throw e;
		}
		settingsRevision++;
	}

	void replaceRotation(List<PbArena> rotation) {
		assertConfigurable();
		if (new java.util.HashSet<>(rotation).size() != rotation.size()) {
			throw new IllegalArgumentException("Arena rotasyonunda tekrar var.");
		}
		List<PbArena> previous = getArenas();
		arenas.clear();
		arenas.addAll(rotation);
		try {
			lobbyHandler.saveLobby(this);
		} catch (RuntimeException e) {
			arenas.clear();
			arenas.addAll(previous);
			throw e;
		}
		settingsRevision++;
		maybeCountdown();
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
		return Presentation.mode(profile.mode()) + " · Kapasite " + profile.rosterLimit() + (profile.freeForAll() ? "" : " · Takım başı " + (profile.teamSize() == 0 ? "esnek" : profile.teamSize()))
				+ " · Süre " + profile.seconds() + " sn"
				+ (profile.respawns() ? " · Skor " + profile.scoreLimit()
				+ " · Yeniden doğuş " + profile.respawnSeconds() + " sn · Koruma " + profile.protectionSeconds() + " sn" : "")
				+ " · " + sessionSettings.rounds() + " tur · Ara " + sessionSettings.intermissionSeconds()
				+ " sn · " + sessionSettings.teamPolicy();
	}

	private static String teamWins(PbSession current) {
		return "Kor " + current.teamWins.getOrDefault(TeamType.EMBER, 0)
				+ " / Buz " + current.teamWins.getOrDefault(TeamType.ICE, 0);
	}

	List<?> entryState() {
		return List.of(settingsRevision, game.getRoundId(), game.getState(), session == null ? this : session,
				session != null && session.paused, session != null && session.waiting, closed, rotating,
				joinSpawn.clone(), getExitSpawn().clone(), getArenas());
	}

	Admission validateAdmission(UUID playerId) {
		PbLobby currentLobby = lobbyHandler.getLobby(playerId);
		if (currentLobby != null) {
			throw new IllegalArgumentException(Message.LOBBY_ALREADY_JOINED.format(currentLobby.getName()));
		}
		if (closed || lobbyHandler.isClosing()) {
			throw new IllegalStateException("Paintball lobisi kapanıyor.");
		}
		GameState state = game.getState();
		if (rotating) throw new IllegalStateException("Paintball turu değişiyor. Birazdan tekrar katılabilirsiniz.");
		Admission admission = admission(state, memberships.size(), 0, (session == null ? getRules() : session.rules).rosterLimit());
		if (admission == Admission.FULL) {
			throw new IllegalStateException(Message.LOBBY_FULL.format(name));
		}
		if (session != null && session.history.size() >= EventSnapshot.MAX_PARTICIPANTS
				&& !session.history.contains(playerId)) {
			throw new IllegalStateException("Oturum katılımcı geçmişi kapasiteye ulaştı.");
		}
		if (admission == Admission.SPECTATOR && !game.canSpectate()) {
			throw new IllegalStateException("Arena hazırlanınca tekrar katılmayı dene.");
		}
		return admission;
	}

	/**
	 * Admits a player already in the lobby world and saves and replaces their inventory.
	 */
	public void joinPlayer(Player player) {
		UUID playerId = player.getUniqueId();
		boolean spectating = validateAdmission(playerId) == Admission.SPECTATOR;
		GameState state = game.getState();
		long round = game.getRoundId();
		Location spawn = spectating ? getSpectatorSpawn() : joinSpawn;
		World world = spawn.getWorld();
		if (!player.getWorld().equals(world)) {
			throw new IllegalStateException("Katılmadan önce Paintball lobisinin dünyasına git.");
		}
		ItemUtil.saveInventory(player, getExitSpawn(), plugin);
		Membership membership = new Membership();
		memberships.put(playerId, membership);
		try {
			if (!LocationUtil.tpWithinWorld(player, spawn)) {
				throw new IllegalStateException("Paintball lobisine ışınlanamadın.");
			}
			checkAdmission(player, membership, state, round, world);
			membership.prepared = true;
			ItemUtil.preparePlayer(player, () -> checkAdmission(player, membership, state, round, world));
			GameMode mode = spectating ? GameMode.SPECTATOR : GameMode.ADVENTURE;
			player.setGameMode(mode);
			checkAdmission(player, membership, state, round, world);
			if (player.getGameMode() != mode) throw new IllegalStateException("Oyun modu geçişi iptal edildi.");
			if (spectating) {
				player.setAllowFlight(true);
				player.setFlying(true);
				player.setCollidable(false);
				spectators.add(playerId);
				Bukkit.getOnlinePlayers().forEach(this::hideSpectatorsFrom);
				checkAdmission(player, membership, state, round, world);
				game.addSpectatorBoard(player);
				player.sendMessage(state == GameState.OVER ? game.outcomeLine() : "Maç devam ediyor. İzleyicisin.");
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
			if (!spectating) timerBar.add(player);
			if (session != null) {
				session.roster.add(playerId);
				session.history.add(playerId);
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
			throw new IllegalStateException("Paintball katılımı kesildi.");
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
			if (session != null && session.roster.remove(id)) session.departed.add(id);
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
				if (!getRules().acceptsRoster(game.size())) cleanMembership(id, this::cancelLobbyCountdown);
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
				lobbyHandler.reconcileInventory(player);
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
		lobbyHandler.openKit(event.getPlayer(), this);
	}

	private void onMapVote(SlotClickEvent event) {
		lobbyHandler.openVote(event.getPlayer(), this);
	}

	public void assertCanChoose(Player player) {
		UUID id = player.getUniqueId();
		if (closed || rotating || !game.hasPlayer(id) || game.isRunning() || isSpectating(id)) {
			throw new IllegalStateException("Bu seçimi lobiye döndüğünde yapabilirsin.");
		}
	}

	public void chooseKit(Player player, KitType kit) {
		assertCanChoose(player);
		if (kitHandler.getKitType(player.getUniqueId()) == kit) return;
		kitHandler.setKit(player.getUniqueId(), kit);
		equipment.changeKit(player, kit);
	}

	public void chooseTeam(Player player, TeamType team) {
		assertCanChoose(player);
		teamQueue.togglePreference(player, team);
	}

	public PbArena voteOf(UUID player) {
		return mapVoting.getVote(player);
	}

	public void vote(Player player, PbArena arena) {
		assertCanChoose(player);
		if (!arenas.contains(arena)) throw new IllegalArgumentException("Arena artık lobiye bağlı değil.");
		mapVoting.toggleVote(player.getUniqueId(), arena);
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
		List<PbArena> rotation = getArenas();
		rotation.remove(arena);
		replaceRotation(rotation);
	}

	private void startLobbyCountdown(int seconds) {
		countdown.start(seconds);
		countdownTotal = seconds;
		updateCountdownBar(countdown.getSecondsLeft());
		game.allPlayers(timerBar::add);
	}

	private void cancelLobbyCountdown() {
		if (!countdown.isRunning()) return;
		countdown.cancel();
		timerBar.clear();
	}

	private void updateCountdownBar(int seconds) {
		timerBar.show("Lobi geri sayımı", seconds, countdownTotal);
	}

	private void onCountdownTick(int secondsLeft) {
		updateCountdownBar(secondsLeft);
		updateLobbyBoard();

		if (ANNOUNCEMENT_INTERVALS.contains(secondsLeft)) {
			game.allPlayers(p -> {
				Message.LOBBY_COUNTDOWN.send(p, secondsLeft);
				p.playSound(p.getLocation(), SoundUtil.COUNTDOWN_SOUND, .5f, 1f);
			});
		}
	}

	private void onCountdownEnd() {
		timerBar.clear();
		if (!persistenceReady()) {
			startLobbyCountdown(2);
			return;
		}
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
		cancelLobbyCountdown();
		launchRound(arena, getRules(), assignment, compatible.get(arena), null, null, () -> {});
		teamQueue.clear();
	}

	public void startSession() {
		assertCanStart();
		PbSession created = new PbSession(getRules(), sessionSettings, arenas, game.playerIds());
		try {
			startSessionRound(created, true);
		} finally {
			if (session != created && created.ticket != null) {
				created.ticket.cancel();
				created.ticket = null;
			}
		}
	}

	public void pauseSession() {
		PbSession current = requireSession();
		current.paused = true;
		if (intermission.isRunning()) {
			intermission.cancel();
			updateIntermissionBar();
		}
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
		if (!rotating && !game.isRunning()) {
			if (current.waiting) startIntermission(current.intermissionLeft);
			else scheduleIntermission();
		}
		updateLobbyBoard();
	}

	public void stopSession() {
		PbSession current = requireSession();
		if (rotating || game.isCleaningRound()) throw new IllegalStateException("Tur değişimi sürüyor.");
		PbGame.RoundResult completed = game.getResult();
		if (completed != null) current.record(completed);
		try {
			game.stopRound();
		} finally {
			endSession("Oturum yönetici tarafından durduruldu.");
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

	private StatsService stats() {
		return plugin instanceof PaintballPlugin ? ((PaintballPlugin) plugin).stats() : null;
	}

	private boolean persistenceReady() {
		StatsService stats = stats();
		return stats == null || stats.canStart();
	}

	private IllegalStateException persistenceBusy() {
		return new IllegalStateException("İstatistik yazımı bekleniyor. Biraz sonra tekrar deneyin.");
	}

	private void assertCanStart() {
		if (!persistenceReady()) throw persistenceBusy();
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
	                         Map<TeamType, List<Location>> spawns, PbSession current,
	                         StatsService.Ticket ticket, Runnable onArenaReserved) {
		try {
			game.start(arena, assignment, profile, ConfigSettings.PLAYER_HEALTH_POINTS, spawns, board::removePlayer,
					name, current == null ? null : current.id, ticket, onArenaReserved);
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
			cancelLobbyCountdown();
			StatsService stats = stats();
			StatsService.SessionTickets tickets = first && stats != null ? stats.reserveSession() : null;
			if (first && stats != null && tickets == null) throw persistenceBusy();
			if (tickets != null) current.ticket = tickets.session;
			current.waiting = false;
			current.nextArena = (index + 1) % current.rotation.size();
			current.previousTeams = assignment;
			try {
				launchRound(arena, current.rules, assignment, spawns, current,
						tickets == null ? null : tickets.firstRound, () -> {
							if (first && current.ticket != null) {
								current.ticket.checkpointStart(new EventSnapshot(current.id, null, "SESSION", name,
										current.rules.mode().name(), null, "ABORTED", null, null, current.started,
										EventSnapshot.UNKNOWN_END, -1, -1, -1,
										current.totals.persistenceRows(current.history, Map.of(), current.departed, true, false),
										current.settings.rounds()));
							}
							session = current;
							game.setSessionLine(current.progress());
						});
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
		if (!persistenceReady()) {
			startIntermission(2);
			return;
		}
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
		intermissionTotal = seconds;
		scheduleIntermission();
	}

	private void scheduleIntermission() {
		if (intermission.isRunning()) return;
		if (!session.paused) intermission.start(session.intermissionLeft);
		updateIntermissionBar();
		game.allPlayers(timerBar::add);
	}

	private void updateIntermissionBar() {
		timerBar.show(session.paused ? "Ara duraklatıldı" : "Tur arası", session.intermissionLeft, intermissionTotal);
	}

	private void endSession(String reason) {
		PbSession current = session;
		session = null;
		intermission.cancel();
		timerBar.clear();
		game.setSessionLine("");
		if (current == null) return;
		persistSession(current);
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

	private void persistSession(PbSession current) {
		if (current.ticket == null) return;
		boolean completed = current.completed >= current.settings.rounds();
		int ember = current.teamWins.getOrDefault(TeamType.EMBER, 0);
		int ice = current.teamWins.getOrDefault(TeamType.ICE, 0);
		String team = completed && !current.rules.freeForAll() && ember != ice
				? (ember > ice ? TeamType.EMBER : TeamType.ICE).name() : null;
		List<UUID> ranks = current.totals.rankedPlayers(2);
		UUID winner = completed && current.rules.freeForAll() && !ranks.isEmpty()
				&& (ranks.size() == 1 || current.totals.rank(ranks.get(1)) != 1) ? ranks.get(0) : null;
		current.ticket.submit(new EventSnapshot(current.id, null, "SESSION", name, current.rules.mode().name(),
				null, completed ? "COMPLETED" : "ABORTED", team, winner, current.started, System.currentTimeMillis(),
				current.completed, ember, ice,
				current.totals.persistenceRows(current.history, Map.of(), current.departed, true, completed)));
		current.ticket = null;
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
		if (current != null && completed != null) current.record(completed);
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
					if (session != null && session.roster.remove(id)) session.departed.add(id);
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
					if (session != null && session.roster.remove(id)) session.departed.add(id);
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
			if (player.getGameMode() != GameMode.ADVENTURE) throw new IllegalStateException("Oyun modu geçişi iptal edildi.");
			for (Player viewer : Bukkit.getOnlinePlayers()) {
				viewer.showPlayer(plugin, player);
				if (!ownsPlayerState(player, membership, GameState.LOBBYING, round)) return;
			}
			spectators.remove(id);
			game.joinPlayer(id);
		} catch (RuntimeException e) {
			if (hasMembership(id, membership)) removePlayer(player, true);
			throw e;
		}
	}

	void reconcileCountdown() {
		if (!arenas.isEmpty() && !usesServerTuning()) maybeCountdown();
	}

	private void maybeCountdown() {
		if (!closed && session == null && !rotating && !game.isRunning() && getRules().acceptsRoster(game.size())
				&& !countdown.isRunning()) {
			startLobbyCountdown(ConfigSettings.COUNTDOWN_SECS);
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
			cancelLobbyCountdown();
			intermission.cancel();
			timerBar.clear();
			PbSession current = session;
			session = null;
			if (current != null) {
				PbGame.RoundResult completed = game.getResult();
				if (completed != null) current.record(completed);
				persistSession(current);
			}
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
		board.setTitle(Presentation.BRAND);
		board.setLine(6, Message.UI_PLAYERS);
		board.setLine(5, game.size() + "/" + getRules().rosterLimit() + " · İzleyici " + spectators.size());
		board.setLine(3, Message.UI_LOBBY);
		board.setLine(2, name);
	}

	/**
	 * Updates the countdown in the title of the lobby board and current player count.
	 */
	private void updateLobbyBoard() {
		if (session != null) {
			board.setLine(4, session.progress());
			board.setLine(1, session.paused ? "Duraklatıldı" : session.waiting ? "Kadro bekleniyor"
					: "Ara " + session.intermissionLeft + " sn");
		} else if (!countdown.isRunning()) {
			board.setLine(4, Message.UI_WAIT_FOR_PLAYERS);
			board.setLine(1, Presentation.mode(getRules().mode()));
			board.setTitle(Presentation.BRAND);
		} else {
			board.setLine(4, Message.UI_COUNTDOWN.format(countdown.getSecondsLeft()));
			board.setLine(1, Presentation.mode(getRules().mode()));
		}
		board.setLine(5, game.size() + "/" + getRules().rosterLimit() + " · İzleyici " + spectators.size());
	}

	public void toYml(ConfigurationSection parentSection) {
		ConfigurationSection section = parentSection.createSection(name);
		section.set("spawn", ConfigUtil.spawnToYmlString(joinSpawn, true));

		if (exitSpawn != null) {
			section.set("exit", ConfigUtil.spawnToYmlString(exitSpawn, true));
		}
		List<String> arenaNames = arenas.stream().map(PbArena::getName).collect(Collectors.toList());
		section.set("arenas", arenaNames);
		savedProfiles.forEach((slot, profile) -> profile.write(section.createSection("profiles." + slot)));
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

			for (int slot = 1; slot <= 3; slot++) {
				String path = "profiles." + slot;
				if (!section.contains(path)) continue;
				try {
					lobby.savedProfiles.put(slot, LobbyProfile.read(section.getConfigurationSection(path)));
				} catch (IllegalArgumentException e) {
					plugin.getLogger().warning(name + ": Profil " + slot + " atlandı: " + e.getMessage());
				}
			}
			if (section.contains("exit")) {
				lobby.exitSpawn = LocationUtil.cleanSpawn(ConfigUtil.spawnFromYmlString(section.getString("exit")));
			}
			List<String> arenaNames = section.getStringList("arenas");
			for (String arenaName : arenaNames) {
				PbArena arena = arenaHandler.getArena(arenaName);
				if (arena == null) plugin.getLogger().warning(name + ": Kayıtlı arena bulunamadı: " + arenaName);
				else lobbyHandler.linkLoadedArenas(lobby, List.of(arena));
			}

			lobby.updateLobbyBoard();
			plugin.getLogger().info(String.format("  %s loaded", name));
			return lobby;
		} catch (IllegalArgumentException e) {
			throw new IllegalArgumentException(String.format("Could not load lobby %s: %s", name, e.getMessage()));
		}
	}
}
