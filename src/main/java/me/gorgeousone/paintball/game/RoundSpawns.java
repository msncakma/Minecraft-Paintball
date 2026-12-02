package me.gorgeousone.paintball.game;

import me.gorgeousone.paintball.arena.PbArena;
import me.gorgeousone.paintball.team.TeamType;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Validates a complete spawn plan before a round reserves an arena. */
final class RoundSpawns {
	private RoundSpawns() {}

	static Map<TeamType, List<Location>> plan(PbArena arena, World world, RoundRules rules,
	                                         Map<UUID, TeamType> assignment, int rosterSize) {
		arena.assertIdle();
		arena.assertSchematicExists();
		Map<TeamType, List<Location>> result = new HashMap<>();
		if (rules.freeForAll()) {
			List<Location> neutral = safeSpawns(arena.getNeutralSpawns(), world);
			requireCapacity(neutral, rosterSize);
			result.put(null, neutral);
			return result;
		}

		List<Location> ember = safeSpawns(arena.getSpawns(TeamType.EMBER), world);
		List<Location> ice = safeSpawns(arena.getSpawns(TeamType.ICE), world);
		int emberRequired = required(rules, assignment, TeamType.EMBER);
		int iceRequired = required(rules, assignment, TeamType.ICE);
		requireCapacity(ice, iceRequired);
		int sharedAvailable = ice.size() - iceRequired;
		List<Location> emberPlan = new ArrayList<>();
		// Ember-only points leave Ice capacity unchanged. Cap shared claims so Ice can still start.
		for (Location spawn : ember) {
			if (!containsBlock(ice, spawn)) {
				emberPlan.add(spawn);
			} else if (sharedAvailable > 0) {
				emberPlan.add(spawn);
				sharedAvailable--;
			}
		}
		requireCapacity(emberPlan, emberRequired);
		ice.removeIf(spawn -> containsBlock(emberPlan, spawn));
		result.put(TeamType.EMBER, emberPlan);
		result.put(TeamType.ICE, ice);
		return result;
	}

	private static int required(RoundRules rules, Map<UUID, TeamType> assignment, TeamType team) {
		if (!rules.respawns() && rules.teamSize() == 0) return 1;
		return (int) assignment.values().stream().filter(team::equals).count();
	}

	private static List<Location> safeSpawns(List<Location> spawns, World world) {
		List<Location> safe = new ArrayList<>();
		for (Location spawn : spawns) {
			if (!Objects.equals(world, spawn.getWorld())) {
				throw new IllegalArgumentException("Arena doğma noktası lobi dünyasında olmalı.");
			}
			if (safe(spawn) && !containsBlock(safe, spawn)) safe.add(spawn.clone());
		}
		return safe;
	}

	private static void requireCapacity(List<Location> spawns, int required) {
		if (spawns.size() < required) {
			throw new IllegalArgumentException("Yeterli ayrı ve güvenli doğma noktası yok (gereken " + required + ").");
		}
	}

	private static boolean containsBlock(List<Location> spawns, Location spawn) {
		return spawns.stream().anyMatch(other -> sameBlock(other, spawn));
	}

	private static boolean sameBlock(Location first, Location second) {
		return first.getBlockX() == second.getBlockX() && first.getBlockY() == second.getBlockY()
				&& first.getBlockZ() == second.getBlockZ();
	}

	static boolean safe(Location spawn) {
		World world = spawn.getWorld();
		if (world == null || !Double.isFinite(spawn.getX()) || !Double.isFinite(spawn.getY())
				|| !Double.isFinite(spawn.getZ()) || !world.getWorldBorder().isInside(spawn)) return false;
		Location head = spawn.clone().add(0, 1, 0);
		Location floor = spawn.clone().subtract(0, 1, 0);
		if (!spawn.getBlock().isPassable() || !head.getBlock().isPassable() || !floor.getBlock().getType().isSolid()) {
			return false;
		}
		return !hazard(spawn.getBlock().getType()) && !hazard(head.getBlock().getType())
				&& !hazard(floor.getBlock().getType());
	}

	private static boolean hazard(Material material) {
		switch (material.name()) {
			case "WATER": case "LAVA": case "FIRE": case "SOUL_FIRE": case "CACTUS":
			case "MAGMA_BLOCK": case "CAMPFIRE": case "SOUL_CAMPFIRE": case "POWDER_SNOW":
			case "SWEET_BERRY_BUSH": case "WITHER_ROSE": case "NETHER_PORTAL": case "END_PORTAL":
				return true;
			default:
				return false;
		}
	}
}
