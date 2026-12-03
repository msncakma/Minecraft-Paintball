package me.gorgeousone.paintball.game;

import me.gorgeousone.paintball.CommandTrigger;
import me.gorgeousone.paintball.Message;
import me.gorgeousone.paintball.arena.PbArena;
import me.gorgeousone.paintball.arena.PbArenaHandler;
import me.gorgeousone.paintball.kit.PbKitHandler;
import me.gorgeousone.paintball.menu.PaintballMenus;
import me.gorgeousone.paintball.team.PbTeam;
import me.gorgeousone.paintball.util.ConfigUtil;
import me.gorgeousone.paintball.util.ItemUtil;
import me.gorgeousone.paintball.util.StringUtil;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
	private boolean closing;
	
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
		if (restored) player.sendMessage("Paintball envanter yedeğin geri yüklendi.");
		return true;
	}

	public void closeLobbies() {
		closing = true;
		for (PbLobby lobby : List.copyOf(lobbies.values())) {
			try {
				lobby.reset();
			} catch (RuntimeException e) {
				plugin.getLogger().log(Level.SEVERE, "Could not close Paintball lobby " + lobby.getName(), e);
			}
		}
	}
}
