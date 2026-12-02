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
		return game.getPlayedArena().getSpawns(game.getTeams().iterator().next().getType()).get(0).clone().add(0, 2, 0);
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
		Admission admission = admission(state, memberships.size(), 0, ConfigSettings.MAX_PLAYERS);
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
				if (game.size() >= ConfigSettings.MIN_PLAYERS && !countdown.isRunning()) {
					countdown.start(ConfigSettings.COUNTDOWN_SECS);
				}
				Message.LOBBY_YOU_JOIN.send(player, name);
				if (arenas.isEmpty()) Message.LOBBY_ARENA_MISSING.send(player, name);
			}
			checkAdmission(player, membership, state, round, world);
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
				if (game.size() < ConfigSettings.MIN_PLAYERS) cleanMembership(id, countdown::cancel);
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

		if (!game.isRunning() && !countdown.isRunning() && game.size() >= ConfigSettings.MIN_PLAYERS) {
			countdown.start(ConfigSettings.COUNTDOWN_SECS);
		}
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
		if (closed) throw new IllegalStateException("This Paintball lobby is closing.");
		if (arenas.isEmpty()) {
			throw new IllegalStateException(Message.LOBBY_ARENA_MISSING.format(name, name));
		}
		if (game.size() < ConfigSettings.MIN_PLAYERS) {
			throw new IllegalStateException(Message.LOBBY_UNDERFULL.format(game.size(), ConfigSettings.MIN_PLAYERS));
		}
		if (game.getState() != GameState.LOBBYING) {
			throw new IllegalStateException(Message.LOBBY_RUNNING.format());
		}
		List<PbArena> available = arenas.stream().filter(PbArena::isIdle)
				.filter(arena -> game.getTeams().stream().allMatch(team -> arena.getSpawns(team.getType()).stream()
						.allMatch(spawn -> joinSpawn.getWorld().equals(spawn.getWorld()))))
				.collect(Collectors.toList());
		if (available.isEmpty()) throw new IllegalStateException("No linked Paintball arena is available in the lobby world.");
		countdown.cancel();
		PbArena arenaToPlay = mapVoting.pickArena(available);
		arenaToPlay.assertIsPlayable();
		arenaToPlay.assertIdle();
		try {
			game.allPlayers(board::removePlayer);
			game.start(arenaToPlay, teamQueue, ConfigSettings.PLAYER_HEALTH_POINTS, randomTeams);
		} catch (RuntimeException e) {
			if (!closed && !game.isRunning()) game.allPlayers(board::addPlayer);
			throw e;
		}
	}

	public void returnToLobby() {
		if (closed) return;
		for (UUID spectator : List.copyOf(spectators)) {
			Player player = Bukkit.getPlayer(spectator);
			if (player != null) cleanMembership(spectator, () -> removePlayer(player, true));
			else {
				spectators.remove(spectator);
				memberships.remove(spectator);
			}
		}
		long round = game.getRoundId();
		game.allPlayers(player -> cleanMembership(player.getUniqueId(), () -> returnPlayer(player, round)));
		if (closed || round != game.getRoundId()) return;
		if (game.size() >= ConfigSettings.MIN_PLAYERS) countdown.start(ConfigSettings.COUNTDOWN_SECS);
		updateLobbyBoard();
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
		board.setLine(5, game.size() + "/" + ConfigSettings.MAX_PLAYERS);
		board.setLine(3, Message.UI_LOBBY);
		board.setLine(2, name);
	}

	/**
	 * Updates the countdown in the title of the lobby board and current player count.
	 */
	private void updateLobbyBoard() {
		if (game.size() < ConfigSettings.MIN_PLAYERS) {
			board.setTitle(Message.UI_WAIT_FOR_PLAYERS);
		} else {
			board.setTitle(Message.UI_COUNTDOWN.format(countdown.getSecondsLeft()));
		}
		board.setLine(5, game.size() + "/" + ConfigSettings.MAX_PLAYERS);
	}

	public void toYml(ConfigurationSection parentSection) {
		ConfigurationSection section = parentSection.createSection(name);
		section.set("spawn", ConfigUtil.spawnToYmlString(joinSpawn, true));

		if (exitSpawn != null) {
			section.set("exit", ConfigUtil.spawnToYmlString(exitSpawn, true));
		}
		List<String> arenaNames = arenas.stream().map(PbArena::getName).collect(Collectors.toList());
		section.set("arenas", arenaNames);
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

			if (section.contains("exit")) {
				lobby.setExitSpawn(ConfigUtil.spawnFromYmlString(section.getString("exit")));
			}
			List<String> arenaNames = section.getStringList("arenas");
			arenaNames.forEach(n -> lobbyHandler.linkArena(lobby, arenaHandler.getArena(n)));

			plugin.getLogger().info(String.format("  %s loaded", name));
			return lobby;
		} catch (IllegalArgumentException e) {
			throw new IllegalArgumentException(String.format("Could not load lobby %s: %s", name, e.getMessage()));
		}
	}
}
