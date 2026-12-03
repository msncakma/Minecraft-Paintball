package me.gorgeousone.paintball.game;

import me.gorgeousone.paintball.CommandTrigger;
import me.gorgeousone.paintball.Message;
import me.gorgeousone.paintball.arena.PbArena;
import me.gorgeousone.paintball.arena.PbArenaHandler;
import me.gorgeousone.paintball.kit.PbKitHandler;
import me.gorgeousone.paintball.menu.PaintballMenus;
import me.gorgeousone.paintball.menu.Presentation;
import me.gorgeousone.paintball.team.PbTeam;
import me.gorgeousone.paintball.util.ConfigUtil;
import me.gorgeousone.paintball.util.ItemUtil;
import me.gorgeousone.paintball.util.StringUtil;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Class to load and manage lobbies
 */
public class PbLobbyHandler {
	
	private final JavaPlugin plugin;
	private YamlConfiguration backupConfig;
	private PaintballMenus menus;
	private final PbKitHandler kitHandler;
	private final CommandTrigger commandTrigger;
	private final Map<String, PbLobby> lobbies;
	private final Map<UUID, PendingEntry> pendingEntries = new HashMap<>();
	private boolean closing;
	private Consumer<Player> reconcileInventory = player -> {};

	// The request object is the token. It owns no player state or Player reference.
	private static final class PendingEntry {
		private final PbLobby lobby;
		private final World world;
		private final List<?> lobbyState;
		private BukkitTask task;
		private boolean cancelled;

		private PendingEntry(PbLobby lobby, World world) {
			this.lobby = lobby;
			this.world = world;
			this.lobbyState = lobby.entryState();
		}
	}
	
	public PbLobbyHandler(JavaPlugin plugin, PbKitHandler kitHandler, CommandTrigger commandTrigger) {
		this.plugin = plugin;
		this.backupConfig = ConfigUtil.loadConfig("lobbies", plugin);
		this.kitHandler = kitHandler;
		this.commandTrigger = commandTrigger;
		this.lobbies = new HashMap<>();
	}
	
	public void setMenus(PaintballMenus menus) {
		this.menus = menus;
	}

	public void setInventoryReconciliation(Consumer<Player> reconciliation) {
		reconcileInventory = reconciliation;
	}

	void reconcileInventory(Player player) {
		if (!closing) reconcileInventory.accept(player);
	}

	public boolean hasPlayerKit(UUID id) {
		return kitHandler.hasPlayerKit(id);
	}

	public boolean hasPendingEntry(UUID id) {
		return pendingEntries.containsKey(id);
	}

	public void closeMenu(Player player) {
		if (menus != null) menus.closeMenu(player);
	}

	void openKit(Player player, PbLobby lobby) {
		if (menus != null) menus.openKit(player, lobby);
	}

	void openVote(Player player, PbLobby lobby) {
		if (menus != null) menus.openVote(player, lobby, 0);
	}

	public void assertTuningIdle() {
		if (closing || lobbies.values().stream().anyMatch(PbLobby::usesServerTuning)) {
			throw new IllegalStateException("Genel ayar için geri sayımların, turların ve oturumların bitmesini bekle.");
		}
	}

	public void updateLobbyUis() {
		lobbies.values().forEach(PbLobby::updateUi);
	}

	public void reconcileLobbyCountdowns() {
		lobbies.values().forEach(PbLobby::reconcileCountdown);
	}
	
	public PbLobby createLobby(String name, Location spawn) {
		if (lobbies.containsKey(name)) {
			throw new IllegalArgumentException(Message.LOBBY_EXISTS.format(name));
		}
		PbLobby lobby = new PbLobby(name, spawn, plugin, this, kitHandler, commandTrigger);
		saveLobby(lobby);
		lobbies.put(lobby.getName(), lobby);
		return lobby;
	}
	
	private void registerLobby(PbLobby lobby) {
		String name = lobby.getName();
		
		if (lobbies.containsKey(name)) {
			throw new IllegalArgumentException(Message.LOBBY_EXISTS.format(name));
		}
		lobbies.put(name, lobby);
	}
	
	public void deleteLobby(PbLobby lobby) {
		String name = lobby.getName();
		
		if (!lobbies.containsKey(name)) {
			return;
		}
		lobby.reset();
		lobbies.remove(name);
		
		ConfigurationSection lobbiesSection = backupConfig.getConfigurationSection("lobbies");
		lobbiesSection.set(name, null);
		ConfigUtil.saveConfig(backupConfig, "lobbies", plugin);
	}
	
	/**
	 * Starts entry on the server thread. Only PbLobby.joinPlayer takes inventory ownership.
	 */
	public void enterLobby(Player player, PbLobby lobby) {
		UUID id = player.getUniqueId();
		if (closing) throw new IllegalStateException("Paintball kapanıyor.");
		checkPlayPermission(player);
		if (getLobby(lobby.getName()) != lobby) {
			throw new IllegalStateException(Message.LOBBY_MISSING.format(lobby.getName()));
		}
		if (pendingEntries.containsKey(id)) {
			throw new IllegalStateException("Paintball katılım geçişi zaten devam ediyor.");
		}
		Location destination = lobby.getJoinSpawn().clone();
		World world = destination.getWorld();
		if (player.getWorld().equals(world)) {
			try {
				lobby.joinPlayer(player);
			} finally {
				reconcileInventory(player);
			}
			return;
		}

		lobby.validateAdmission(id);
		if (ItemUtil.hasPlayerBackup(player, plugin)) {
			throw new IllegalStateException("Önce /pb leave ile Paintball envanter yedeğini geri yükle.");
		}
		PendingEntry entry = new PendingEntry(lobby, world);
		pendingEntries.put(id, entry);
		try {
			boolean teleported = player.teleport(destination);
			if (entry.cancelled || pendingEntries.get(id) != entry || !player.isOnline()) return;
			if (!teleported) throw new IllegalStateException("Paintball dünyasına geçiş iptal edildi.");
			entry.task = Bukkit.getScheduler().runTask(plugin, () -> finishEntry(id, entry));
		} finally {
			if (entry.task == null && pendingEntries.remove(id, entry)) reconcileInventory(player);
		}
	}

	private void finishEntry(UUID id, PendingEntry entry) {
		if (!pendingEntries.remove(id, entry) || entry.cancelled || closing) return;
		Player player = Bukkit.getPlayer(id);
		if (player == null || !player.isOnline()) return;
		PbLobby lobby = entry.lobby;
		if (!entry.world.equals(player.getWorld()) || getLobby(lobby.getName()) != lobby
				|| !entry.lobbyState.equals(lobby.entryState())) {
			reconcileInventory(player);
			player.sendMessage("Paintball katılımı kesildi. Tekrar katılmayı dene.");
			return;
		}
		try {
			checkPlayPermission(player);
			lobby.joinPlayer(player);
		} catch (IllegalArgumentException | IllegalStateException e) {
			player.sendMessage(e.getMessage());
		} finally {
			reconcileInventory(player);
		}
	}

	private void checkPlayPermission(Player player) {
		if (!player.hasPermission("paintball.play")) throw new IllegalStateException(Presentation.NO_ACCESS);
	}

	public boolean cancelPendingEntry(UUID id) {
		PendingEntry entry = pendingEntries.get(id);
		if (entry == null || entry.cancelled) return false;
		entry.cancelled = true;
		if (entry.task != null) {
			pendingEntries.remove(id, entry);
			entry.task.cancel();
			if (!closing) {
				Player player = Bukkit.getPlayer(id);
				if (player != null) reconcileInventory(player);
			}
		}
		// While teleport hooks are on the stack, keep the cancelled token until teleport returns.
		return true;
	}

	public PbLobby getLobby(String lobbyName) {
		return lobbies.getOrDefault(lobbyName, null);
	}
	
	public PbLobby getLobby(UUID playerId) {
		for (PbLobby lobby : lobbies.values()) {
			if (lobby.ownsPlayer(playerId)) {
				return lobby;
			}
		}
		return null;
	}
	
	public PbGame getGame(UUID playerId) {
		PbLobby lobby = getLobby(playerId);
		return lobby == null || !lobby.getGame().hasPlayer(playerId) ? null : lobby.getGame();
	}
	
	public Collection<PbLobby> getLobbies() {
		return lobbies.values();
	}
	
	public boolean isPlaying(UUID playerId) {
		for (PbLobby lobby : lobbies.values()) {
			if (lobby.hasPlayer(playerId)) {
				return true;
			}
		}
		return false;
	}
	
	public PbTeam getTeam(ArmorStand reviveSkelly) {
		for (PbLobby lobby : lobbies.values()) {
			for (PbTeam team : lobby.getGame().getTeams()) {
				if (team.hasReviveSkelly(reviveSkelly)) {
					return team;
				}
			}
		}
		return null;
	}
	
	void linkLoadedArenas(PbLobby lobby, List<PbArena> arenas) {
		for (PbArena arena : arenas) link(lobby, arena);
	}

	public void linkArena(PbLobby lobby, PbArena arena) {
		List<PbArena> rotation = lobby.getArenas();
		if (rotation.contains(arena)) {
			throw new IllegalArgumentException(Message.ARENA_ALREADY_LINKED.format(arena.getName(), lobby.getName()));
		}
		rotation.add(arena);
		replaceRotation(lobby, rotation);
	}

	private void link(PbLobby lobby, PbArena arena) {
		for (PbLobby other : lobbies.values()) {
			if (other.getArenas().contains(arena)) {
				throw new IllegalArgumentException(Message.ARENA_ALREADY_LINKED.format(arena.getName(), lobby.getName()));
			}
		}
		lobby.linkArena(arena);
	}
	
	public void unlinkArena(PbArena arena) {
		for (PbLobby lobby : lobbies.values()) {
			if (lobby.getArenas().contains(arena)) {
				lobby.unlinkArena(arena);
				return;
			}
		}
	}
	
	public void saveLobby(PbLobby lobby) {
		YamlConfiguration candidate = new YamlConfiguration();
		try {
			candidate.loadFromString(backupConfig.saveToString());
		} catch (org.bukkit.configuration.InvalidConfigurationException e) {
			throw new IllegalStateException("Lobi ayarları okunamadı.", e);
		}
		ConfigurationSection section = candidate.getConfigurationSection("lobbies");
		if (section == null) section = candidate.createSection("lobbies");
		lobby.toYml(section);
		ConfigUtil.saveAtomically(candidate.saveToString(), "lobbies", plugin);
		backupConfig = candidate;
	}

	public boolean availableFor(PbLobby lobby, PbArena arena) {
		return lobbies.values().stream().noneMatch(other -> other != lobby && other.getArenas().contains(arena));
	}

	public void replaceRotation(PbLobby lobby, List<PbArena> rotation) {
		if (rotation.stream().anyMatch(arena -> !availableFor(lobby, arena))) {
			throw new IllegalArgumentException("Arena başka bir lobiye bağlı.");
		}
		lobby.replaceRotation(rotation);
	}

	public void loadLobbies(PbArenaHandler arenaHandler) {
		Logger logger = plugin.getLogger();
		logger.info("Loading lobbies:");
		ConfigUtil.assertKeyExists(backupConfig, "lobbies");
		ConfigurationSection lobbySection = backupConfig.getConfigurationSection("lobbies");
		
		for (String name : lobbySection.getKeys(false)) {
			try {
				PbLobby lobby = PbLobby.fromYml(name, lobbySection, plugin, this, arenaHandler, kitHandler, commandTrigger);
				registerLobby(lobby);
			} catch (IllegalArgumentException e) {
				logger.warning(e.getMessage());
			}
		}
		logger.info(String.format("Loaded %d lobbies", lobbies.size()));
	}
	
	public boolean isClosing() {
		return closing;
	}

	public boolean recoverPlayer(Player player, boolean inPlace) {
		if (!ItemUtil.hasPlayerBackup(player, plugin)) return false;
		boolean restored = inPlace ? ItemUtil.restorePlayerInPlace(player, plugin)
				: ItemUtil.loadPlayerBackup(player, plugin, true);
		if (restored) {
			reconcileInventory(player);
			player.sendMessage("Paintball envanter yedeğin geri yüklendi.");
		}
		return true;
	}

	public void closeLobbies() {
		closing = true;
		for (UUID id : List.copyOf(pendingEntries.keySet())) cancelPendingEntry(id);
		pendingEntries.clear();
		for (PbLobby lobby : List.copyOf(lobbies.values())) {
			try {
				lobby.reset();
			} catch (RuntimeException e) {
				plugin.getLogger().log(Level.SEVERE, "Could not close Paintball lobby " + lobby.getName(), e);
			}
		}
	}
}
