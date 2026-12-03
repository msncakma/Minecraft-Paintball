package me.gorgeousone.paintball;

import me.gorgeousone.paintball.arena.PbArenaHandler;
import me.gorgeousone.paintball.cmdframework.command.ParentCommand;
import me.gorgeousone.paintball.cmdframework.handler.CommandHandler;
import me.gorgeousone.paintball.command.debug.DebugKillCommand;
import me.gorgeousone.paintball.command.debug.DebugReviveCommand;
import me.gorgeousone.paintball.command.ReloadCommand;
import me.gorgeousone.paintball.command.arena.ArenaAddSpawnCommand;
import me.gorgeousone.paintball.command.arena.ArenaCopyCommand;
import me.gorgeousone.paintball.command.arena.ArenaCreateCommand;
import me.gorgeousone.paintball.command.arena.ArenaDeleteCommand;
import me.gorgeousone.paintball.command.arena.ArenaListSpawnsCommand;
import me.gorgeousone.paintball.command.arena.ArenaMoveCommand;
import me.gorgeousone.paintball.command.arena.ArenaRemoveSpawnCommand;
import me.gorgeousone.paintball.command.arena.ArenaResetCommand;
import me.gorgeousone.paintball.command.arena.ListArenasCommand;
import me.gorgeousone.paintball.command.game.GameJoinCommand;
import me.gorgeousone.paintball.command.game.GameLeaveCommand;
import me.gorgeousone.paintball.command.game.GameStartCommand;
import me.gorgeousone.paintball.command.game.PlayerStatsCommand;
import me.gorgeousone.paintball.command.game.StatsMigrationCommand;
import me.gorgeousone.paintball.command.game.SessionCommand;
import me.gorgeousone.paintball.command.game.MenuCommand;
import me.gorgeousone.paintball.glow.TeammateGlow;
import me.gorgeousone.paintball.menu.MenuCompass;
import me.gorgeousone.paintball.menu.PaintballMenus;
import me.gorgeousone.paintball.papi.PresentationSnapshots;
import me.gorgeousone.paintball.stats.StatsService;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import java.util.List;
import java.util.Map;
import me.gorgeousone.paintball.command.lobby.ListLobbiesCommand;
import me.gorgeousone.paintball.command.lobby.LobbyCreateCommand;
import me.gorgeousone.paintball.command.lobby.LobbyDeleteCommand;
import me.gorgeousone.paintball.command.lobby.LobbyLinkArenaCommand;
import me.gorgeousone.paintball.command.lobby.LobbyListArenasCommand;
import me.gorgeousone.paintball.command.lobby.LobbySetExitCommand;
import me.gorgeousone.paintball.command.lobby.LobbySetSpawnCommand;
import me.gorgeousone.paintball.command.lobby.LobbyUnlinkArenaCommand;
import me.gorgeousone.paintball.event.ChatListener;
import me.gorgeousone.paintball.event.InventoryListener;
import me.gorgeousone.paintball.event.ItemUseListener;
import me.gorgeousone.paintball.event.MovementListener;
import me.gorgeousone.paintball.event.PlayerListener;
import me.gorgeousone.paintball.event.ProjectileListener;
import me.gorgeousone.paintball.event.SkellyInteractListener;
import me.gorgeousone.paintball.game.PbLobbyHandler;
import me.gorgeousone.paintball.kit.KitType;
import me.gorgeousone.paintball.kit.PbKitHandler;
import me.gorgeousone.paintball.papi.GameStatsExpansion;
import me.gorgeousone.paintball.team.TeamType;
import me.gorgeousone.paintball.util.ConfigUtil;
import me.gorgeousone.paintball.util.ItemUtil;
import me.gorgeousone.paintball.util.LocationUtil;
import me.gorgeousone.paintball.util.SoundUtil;
import me.gorgeousone.paintball.util.blocktype.BlockType;
import me.gorgeousone.paintball.util.version.VersionUtil;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Main class to register commands, listeners, load config settings and trigger loading/saving of arenas and lobbies.
 */
public final class PaintballPlugin extends JavaPlugin {
	
	private PbLobbyHandler lobbyHandler;
	private PbKitHandler kitHandler;
	private PbArenaHandler arenaHandler;
	private CommandTrigger commandTrigger;
	private PaintballMenus menus;
	private MenuCompass menuCompass;
	private PresentationSnapshots snapshots;
	private StatsService stats;
	private Runnable unhookPapi = () -> {};
	private Runnable stopGlow = () -> {};
	private long tuningRevision;

	@Override
	public void onEnable() {
		setupVersion();
		LocationUtil.createTpMarker(this);
		loadLeftoverPlayerBackups();

		PbKitHandler.createKits(this);
		this.kitHandler = new PbKitHandler();
		this.arenaHandler = new PbArenaHandler(this);
		this.commandTrigger = new CommandTrigger();
		this.lobbyHandler = new PbLobbyHandler(this, kitHandler, commandTrigger);

		reload();
		ConfigSettings.loadSchemFolder(this, getConfig());

		String backend = getConfig().getString("persistence.backend", "local");
		if (!List.of("local", "mariadb").contains(backend)) {
			throw new IllegalArgumentException("persistence.backend: local veya mariadb kullanın.");
		}
		String url = backend.equals("mariadb") ? System.getenv().getOrDefault("PAINTBALL_DB_URL", "") : null;
		stats = new StatsService(getDataFolder().toPath().resolve("persistence"),
				url, System.getenv("PAINTBALL_DB_USER"), System.getenv("PAINTBALL_DB_PASSWORD"),
				System.getenv().getOrDefault("PAINTBALL_DB_TLS", "verify-full"), getLogger());
		getLogger().info("Paintball istatistik deposu: " + backend);
		loadBackup();
		ConfigSettings.BUKKIT_SIDEBAR = getConfig().getBoolean("presentation.bukkit-sidebar", true);
		menus = new PaintballMenus(this, lobbyHandler, arenaHandler, kitHandler);
		lobbyHandler.setMenus(menus);
		menuCompass = new MenuCompass(this, lobbyHandler, menus);
		lobbyHandler.setInventoryReconciliation(menuCompass::reconcileLater);
		snapshots = new PresentationSnapshots(this, lobbyHandler, stats);
		getServer().getScheduler().runTaskTimer(this, snapshots::refresh, 0, 5);
		stopGlow = TeammateGlow.enable(this, lobbyHandler);
		registerCommands();
		registerListeners();
		Bukkit.getOnlinePlayers().forEach(menuCompass::reconcileLater);
		hookPapi();
	}
	
	@Override
	public void onDisable() {
		try {
			if (menuCompass != null) menuCompass.shutdown(Bukkit.getOnlinePlayers());
			stopGlow.run();
			if (menus != null) menus.closeMenus();
			unhookPapi.run();
			if (snapshots != null) snapshots.clear();
		} finally {
			try {
				if (lobbyHandler != null) lobbyHandler.closeLobbies();
			} finally {
				if (stats != null) stats.close();
			}
		}
	}
	
	public void reload() {
		lobbyHandler.assertTuningIdle();
		int previousMinimum = ConfigSettings.MIN_PLAYERS;
		loadConfigSettings();
		loadLanguage();
		KitType.updateLanguage();
		KitType.updateItems();
		TeamType.updateItems();
		applyServerTuning(previousMinimum);
		if (menuCompass != null) Bukkit.getOnlinePlayers().forEach(menuCompass::reconcileLater);
	}
	
	public void restoreTuning(List<String> paths) {
		YamlConfiguration defaults = ConfigUtil.loadDefaultConfig("config", this);
		Map<String, Object> values = new java.util.HashMap<>();
		for (String path : paths) values.put(path, defaults.get(path));
		saveTuning(values);
	}

	public void saveTuning(Map<String, ?> values) {
		lobbyHandler.assertTuningIdle();
		YamlConfiguration candidate = new YamlConfiguration();
		String previous = getConfig().saveToString();
		try {
			candidate.loadFromString(previous);
		} catch (InvalidConfigurationException e) {
			throw new IllegalStateException("Genel ayarlar okunamadı.", e);
		}
		values.forEach(candidate::set);
		if ((values.containsKey("game.min-players") || values.containsKey("game.max-players"))
				&& ConfigSettings.clamp(candidate.getInt("game.min-players"), 2, 24)
				> ConfigSettings.clamp(candidate.getInt("game.max-players"), 2, 24)) {
			throw new IllegalArgumentException("En az oyuncu sayısı varsayılan kapasiteyi aşamaz.");
		}
		int previousMinimum = ConfigSettings.MIN_PLAYERS;
		ConfigUtil.saveAtomically(candidate.saveToString(), "config", this);
		reloadConfig();
		ConfigSettings.loadSettings(getConfig());
		applyServerTuning(previousMinimum);
	}

	private void applyServerTuning(int previousMinimum) {
		kitHandler.updateConfigKitVals();
		if (ConfigSettings.MIN_PLAYERS < previousMinimum) lobbyHandler.reconcileLobbyCountdowns();
		lobbyHandler.updateLobbyUis();
		tuningRevision++;
	}

	public long getTuningRevision() {
		return tuningRevision;
	}

	public StatsService stats() {
		return stats;
	}

	/**
	 * Configure materials and sounds depending on legacy or aquatic MC version
	 */
	private void setupVersion() {
		VersionUtil.setup(this);
		BlockType.setup(VersionUtil.IS_LEGACY_SERVER);
		SoundUtil.setup();
	}
	
	private void registerCommands() {
		ParentCommand pbCmd = new ParentCommand("paintball") {
			@Override public void onCommand(org.bukkit.command.CommandSender sender, String[] args) {
				if (sender instanceof Player && (args.length == 0 || (args.length == 1
						&& List.of("help", "yardım", "yardim").contains(args[0])))) {
					try {
						if (args.length == 0) MenuCommand.openPlayer(menus, (Player) sender);
						else menus.openHelp((Player) sender);
					} catch (IllegalStateException e) {
						me.gorgeousone.paintball.menu.Presentation.send(sender, e.getMessage());
					}
					return;
				}
				super.onCommand(sender, args);
			}
		};
		pbCmd.setPlayerRequired(false);
		pbCmd.addAlias("pb");
		pbCmd.addAlias("boyatopu");
		
		ParentCommand arenaCmd = new ParentCommand("arena");
		arenaCmd.setPermission("paintball.configure");
		arenaCmd.setPlayerRequired(false);
		
		arenaCmd.addChild(new ArenaCreateCommand(arenaHandler));
		arenaCmd.addChild(new ArenaDeleteCommand(arenaHandler, lobbyHandler));
		arenaCmd.addChild(new ArenaCopyCommand(arenaHandler));
		arenaCmd.addChild(new ArenaAddSpawnCommand(arenaHandler));
		arenaCmd.addChild(new ArenaMoveCommand(arenaHandler));
		arenaCmd.addChild(new ArenaRemoveSpawnCommand(arenaHandler));
		arenaCmd.addChild(new ArenaListSpawnsCommand(arenaHandler));
		arenaCmd.addChild(new ArenaResetCommand(arenaHandler));
		
		ParentCommand lobbyCmd = new ParentCommand("lobby");
		lobbyCmd.setPermission("paintball.configure");
		lobbyCmd.setPlayerRequired(false);
		
		lobbyCmd.addChild(new LobbyCreateCommand(lobbyHandler));
		lobbyCmd.addChild(new LobbyDeleteCommand(lobbyHandler));
		lobbyCmd.addChild(new LobbySetSpawnCommand(lobbyHandler));
		lobbyCmd.addChild(new LobbySetExitCommand(lobbyHandler));
		lobbyCmd.addChild(new LobbyLinkArenaCommand(lobbyHandler, arenaHandler));
		lobbyCmd.addChild(new LobbyUnlinkArenaCommand(lobbyHandler, arenaHandler));
		lobbyCmd.addChild(new LobbyListArenasCommand(lobbyHandler));
		
		ParentCommand listCmd = new ParentCommand("list");
		lobbyCmd.setPermission("paintball.configure");
		lobbyCmd.setPlayerRequired(false);
		
		listCmd.addChild(new ListLobbiesCommand(lobbyHandler));
		listCmd.addChild(new ListArenasCommand(arenaHandler));
		
		pbCmd.addChild(arenaCmd);
		pbCmd.addChild(lobbyCmd);
		pbCmd.addChild(listCmd);
		pbCmd.addChild(new MenuCommand(menus));
		pbCmd.addChild(new GameJoinCommand(lobbyHandler));
		pbCmd.addChild(new GameStartCommand(lobbyHandler));
		pbCmd.addChild(new SessionCommand(lobbyHandler));
		pbCmd.addChild(new GameLeaveCommand(lobbyHandler));
		pbCmd.addChild(new PlayerStatsCommand(this));
		pbCmd.addChild(new StatsMigrationCommand(stats));
		pbCmd.addChild(new ReloadCommand(this));
		
		pbCmd.addChild(new DebugKillCommand(lobbyHandler));
		pbCmd.addChild(new DebugReviveCommand(lobbyHandler));
		
		CommandHandler cmdHandler = new CommandHandler(this);
		cmdHandler.registerCommand(pbCmd);
	}
	
	private void registerListeners() {
		PluginManager manager = Bukkit.getPluginManager();
		manager.registerEvents(new PlayerListener(this, lobbyHandler, kitHandler), this);
		manager.registerEvents(menuCompass, this);
		manager.registerEvents(new ItemUseListener(lobbyHandler), this);
		manager.registerEvents(new InventoryListener(lobbyHandler), this);
		manager.registerEvents(new MovementListener(lobbyHandler), this);
		boolean externalChat = getConfig().getBoolean("presentation.external-chat")
				|| manager.isPluginEnabled("msnChat");
		if (!externalChat) manager.registerEvents(new ChatListener(snapshots), this);
		
		manager.registerEvents(new ProjectileListener(this, lobbyHandler), this);
		manager.registerEvents(new SkellyInteractListener(lobbyHandler), this);
	}
	
	private void loadConfigSettings() {
		reloadConfig();
		getConfig().options().copyDefaults(true);
		saveConfig();
		ConfigSettings.loadSettings(getConfig());
		commandTrigger.loadCommands(getConfig());
	}
	
	private void loadLanguage() {
		Message.loadLanguage(ConfigUtil.loadConfig("language", this));
	}

	private void loadLeftoverPlayerBackups() {
		//I hope no one runs this on a 1000+ player server
		for (Player player : Bukkit.getOnlinePlayers()) {
			ItemUtil.loadPlayerBackup(player, this, true);
		}
	}

	private void loadBackup() {
		try {
			arenaHandler.loadArenas(ConfigSettings.SCHEM_FOLDER, getLogger());
		} catch (IllegalArgumentException e) {
			getLogger().warning(e.getMessage());
		}
		try {
			lobbyHandler.loadLobbies(arenaHandler);
		} catch (IllegalArgumentException e) {
			getLogger().warning(e.getMessage());
		}
	}

	private void hookPapi() {
		if (Bukkit.getPluginManager().getPlugin("PlaceholderAPI") != null) {
			GameStatsExpansion expansion = new GameStatsExpansion(this, snapshots);
			if (expansion.register()) {
				unhookPapi = expansion::unregister;
				getLogger().info("PlaceholderAPI için Paintball alanları eklendi.");
			} else {
				getLogger().warning("PlaceholderAPI Paintball alanları kaydedilemedi.");
			}
		} else {
			getLogger().warning("PlaceholderAPI bulunamadı. Paintball alanları devre dışı.");
		}
	}
}