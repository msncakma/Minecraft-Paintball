package me.gorgeousone.paintball.arena;

import me.gorgeousone.paintball.Message;
import me.gorgeousone.paintball.team.TeamType;
import me.gorgeousone.paintball.util.ConfigUtil;
import me.gorgeousone.paintball.util.LocationUtil;
import me.gorgeousone.paintball.util.SchemUtil;
import me.gorgeousone.paintball.util.StringUtil;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A class to store and manage the settings of a paintball arena.
 * Like the schematic file, the spawn points for the teams and the position of the schematic in the world.
 */
public class PbArena {
	
	private final JavaPlugin plugin;
	private final PbArenaHandler arenaHandler;
	private final String name;
	private final File schemFile;
	private Location schemPos;
	private Reservation reservation = Reservation.IDLE;

	private enum Reservation { IDLE, ACTIVE, RESETTING, QUARANTINED }
	private final Map<TeamType, List<Location>> teamSpawns;
	private final List<Location> neutralSpawns = new ArrayList<>();
	
	public PbArena(String name, File schemFile, Location schemPos, JavaPlugin plugin, PbArenaHandler arenaHandler) {
		this.plugin = plugin;
		this.arenaHandler = arenaHandler;
		this.name = name;
		this.schemFile = schemFile;
		this.schemPos = LocationUtil.cleanSpawn(schemPos);
		this.teamSpawns = new HashMap<>();
		
		schemPos.setX(schemPos.getBlockX());
		schemPos.setY(schemPos.getBlockY());
		schemPos.setZ(schemPos.getBlockZ());
		
		for (TeamType teamType : TeamType.values()) {
			teamSpawns.put(teamType, new LinkedList<>());
		}
	}
	
	public PbArena(PbArena other, String name, Location schemPos) {
		this.plugin = other.plugin;
		this.arenaHandler = other.arenaHandler;
		this.name = name;
		this.schemFile = other.schemFile;
		this.schemPos = LocationUtil.cleanSpawn(schemPos);
		this.teamSpawns = new HashMap<>();
		
		Location dist = this.schemPos.clone().subtract(other.getSchemPos());
		
		for (TeamType teamType : other.teamSpawns.keySet()) {
			List<Location> spawns = new ArrayList<>();
			
			for (Location spawn : other.teamSpawns.get(teamType)) {
				Location spawnCopy = spawn.clone().add(dist);
				spawnCopy.setWorld(this.schemPos.getWorld());
				spawns.add(spawnCopy);
			}
			teamSpawns.put(teamType, spawns);
		}
		for (Location spawn : other.neutralSpawns) {
			Location copy = spawn.clone().add(dist);
			copy.setWorld(this.schemPos.getWorld());
			neutralSpawns.add(copy);
		}
	}
	
	public String getName() {
		return name;
	}
	
	public String getSpacedName() {
		return name.replace('_', ' ');
	}
	
	public Location getSchemPos() {
		return schemPos.clone();
	}
	
	public void addSpawn(TeamType teamType, Location spawnPos) {
		assertIdle();
		if (!schemPos.getWorld().equals(spawnPos.getWorld())) {
			throw new IllegalArgumentException("Doğma noktası arena dünyasında olmalı.");
		}
		Location spawn = LocationUtil.cleanSpawn(spawnPos.clone());
		List<Location> spawns = teamType == null ? neutralSpawns : teamSpawns.get(teamType);
		if (spawns.stream().anyMatch(existing -> existing.distanceSquared(spawn) < 1)) {
			throw new IllegalArgumentException("Bu doğma noktası zaten kayıtlı.");
		}
		spawns.add(spawn);
		arenaHandler.saveArena(this);
	}

	public Location removeSpawn(TeamType teamType, int index) {
		assertIdle();
		List<Location> spawns = teamType == null ? neutralSpawns : teamSpawns.get(teamType);
		if (index < 1 || index > spawns.size()) throw new IllegalArgumentException("Geçersiz doğma noktası numarası.");
		Location removed = spawns.remove(index - 1);
		arenaHandler.saveArena(this);
		return removed;
	}

	public List<Location> getNeutralSpawns() {
		return List.copyOf(neutralSpawns);
	}

	public void assertSchematicExists() {
		if (!schemFile.isFile()) {
			throw new IllegalArgumentException(Message.ARENA_SCHEM_MISSING.format(schemFile.getName(), name));
		}
	}

	public void setupSchem() {
		try {
			SchemUtil.pasteSchemWithBackup(schemFile, schemPos, name, plugin);
		} catch (IOException e) {
			throw new IllegalArgumentException(StringUtil.format("Could not find the schematic of arena %s.", name));
		}
	}
	
	public boolean isIdle() {
		return reservation == Reservation.IDLE;
	}

	public void assertIdle() {
		if (!isIdle()) throw new IllegalArgumentException("Arena " + name + " is in use or needs a successful reset.");
	}

	public void reserve() {
		assertIdle();
		markDirty();
		reservation = Reservation.ACTIVE;
	}

	public void resetSchemAfterRound() {
		if (reservation == Reservation.ACTIVE) pasteAndRelease();
	}

	public void resetSchem() {
		if (reservation == Reservation.ACTIVE || reservation == Reservation.RESETTING) {
			throw new IllegalArgumentException("Arena " + name + " is in use.");
		}
		markDirty();
		pasteAndRelease();
	}

	private Path dirtyMarker() {
		return dirtyMarker(plugin, name);
	}

	private static Path dirtyMarker(JavaPlugin plugin, String name) {
		String id = UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8)).toString();
		return plugin.getDataFolder().toPath().resolve("backups/arenas").resolve(id + ".dirty");
	}

	private void markDirty() {
		Path marker = dirtyMarker();
		try {
			Files.createDirectories(marker.getParent());
			if (Files.notExists(marker)) Files.createFile(marker);
		} catch (IOException e) {
			reservation = Reservation.QUARANTINED;
			throw new IllegalArgumentException("Could not record Paintball arena ownership for " + name, e);
		}
	}

	private void pasteAndRelease() {
		reservation = Reservation.RESETTING;
		try {
			SchemUtil.pasteSchem(schemFile, schemPos);
			Files.delete(dirtyMarker());
			reservation = Reservation.IDLE;
		} catch (IOException | RuntimeException e) {
			reservation = Reservation.QUARANTINED;
			throw new IllegalArgumentException("Could not reset arena " + name + ". Correct the cause and retry /pb arena reset " + name + ".", e);
		}
	}

	public void moveTo(Location pos) {
		removeSchem();
		Location newSchemPos = LocationUtil.cleanSpawn(pos);
		Location dist = newSchemPos.clone().subtract(schemPos);
		schemPos = newSchemPos;
		
		for (TeamType teamType : teamSpawns.keySet()) {
			for (Location spawn : teamSpawns.get(teamType)) {
				spawn.add(dist);
				spawn.setWorld(schemPos.getWorld());
			}
		}
		for (Location spawn : neutralSpawns) {
			spawn.add(dist);
			spawn.setWorld(schemPos.getWorld());
		}
		setupSchem();
	}
	
	public void removeSchem() {
		assertIdle();
		try {
			SchemUtil.resetSchemFromBackup(name, schemPos, plugin);
		} catch (IOException e) {
			throw new IllegalArgumentException(StringUtil.format("The find the backup schematic to remove arena %s. But removed arena.", name));
		}
	}
	
	public boolean hasSpawns(TeamType teamType) {
		return teamSpawns.containsKey(teamType);
	}
	
	public List<Location> getSpawns(TeamType type) {
		return teamSpawns.get(type);
	}
	
	public void toYml(ConfigurationSection parentSection) {
		ConfigurationSection section = parentSection.createSection(name);
		section.set("schematic", schemFile.getName());
		section.set("position", ConfigUtil.blockPosToYmlString(schemPos));
		ConfigurationSection spawnsSection = section.createSection("spawns");
		
		for (TeamType teamType : teamSpawns.keySet()) {
			List<String> spawnStrings = new ArrayList<>();
			
			for (Location spawn : teamSpawns.get(teamType)) {
				spawnStrings.add(ConfigUtil.spawnToYmlString(spawn, false));
			}
			spawnsSection.set(teamType.name().toLowerCase(), spawnStrings);
		}
		if (!neutralSpawns.isEmpty()) {
			spawnsSection.set("neutral", neutralSpawns.stream()
					.map(spawn -> ConfigUtil.spawnToYmlString(spawn, false)).collect(java.util.stream.Collectors.toList()));
		}
	}
	
	public static PbArena fromYml(String name,
			ConfigurationSection parentSection,
			String schemFolder,
			JavaPlugin plugin,
			PbArenaHandler arenaHandler) {
		ConfigurationSection section = parentSection.getConfigurationSection(name);
		PbArena arena;
		try {
			ConfigUtil.assertKeyExists(section, "schematic");
			ConfigUtil.assertKeyExists(section, "position");
			ConfigUtil.assertKeyExists(section, "spawns");
			String schematic = section.getString("schematic");
			boolean quarantined = !Files.notExists(dirtyMarker(plugin, name));
			File schemFile = quarantined ? new File(schemFolder, schematic)
					: ConfigUtil.schemFileFromYml(schematic, schemFolder);
			Location schemPos = ConfigUtil.blockPosFromYmlString(section.getString("position"));
			arena = new PbArena(name, schemFile, schemPos, plugin, arenaHandler);
			if (quarantined) arena.reservation = Reservation.QUARANTINED;
		} catch (IllegalArgumentException e) {
			throw new IllegalArgumentException(String.format("Could not load arena %s: %s", name, e.getMessage()));
		}
		ConfigurationSection spawnsSection = section.getConfigurationSection("spawns");
		
		for (String teamName : spawnsSection.getKeys(false)) {
			TeamType teamType;
			List<String> spawnStrings;
			try {
				teamType = teamName.equals("neutral") ? null : ConfigUtil.teamTypeFromYml(teamName);
				spawnStrings = spawnsSection.getStringList(teamName);
			} catch (IllegalArgumentException e) {
				throw new IllegalArgumentException(String.format("Could not load arena %s: %s", name, e.getMessage()));
			}
			try {
				for (String spawnString : spawnStrings) {
					Location spawn = ConfigUtil.spawnFromYmlString(spawnString, arena.getSchemPos().getWorld());
					List<Location> spawns = teamType == null ? arena.neutralSpawns : arena.teamSpawns.get(teamType);
					spawns.add(LocationUtil.cleanSpawn(spawn));
				}
			} catch (IllegalArgumentException e) {
				throw new IllegalArgumentException(String.format("Could not load arena %s team %s spawns: %s", arena, teamName, e.getMessage()));
			}
		}
		plugin.getLogger().info(String.format("  %s loaded", name));
		return arena;
	}
	
	public void assertIsPlayable() {
		if (!schemFile.exists()) {
			throw new IllegalArgumentException(Message.ARENA_SCHEM_MISSING.format(schemFile.getName(), name));
		}
		for (TeamType teamType : TeamType.values()) {
			if (!teamSpawns.containsKey(teamType) || teamSpawns.get(teamType).isEmpty()) {
				throw new IllegalArgumentException(Message.TEAM_SPAWN_MISSING.format(name, teamType.displayName));
			}
		}
	}
}
