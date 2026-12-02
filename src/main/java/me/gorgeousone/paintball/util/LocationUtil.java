package me.gorgeousone.paintball.util;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.metadata.MetadataValue;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;

public class LocationUtil {

	private static final BlockFace[] CARDINAL_FACES = {
			BlockFace.NORTH,
			BlockFace.EAST,
			BlockFace.SOUTH,
			BlockFace.WEST};

	public static final String TELEPORT_MARKER = "paintball-teleport";
	private static MetadataValue TELEPORT_META;

	// Bukkit teleports on the server thread can call back into Paintball before they move the player.
	private static final Map<UUID, TeleportScope> ARENA_TELEPORTS = new HashMap<>();

	private static final class TeleportScope {
		private Location destination;

		private TeleportScope(Location destination) {
			this.destination = destination;
		}
	}

	public static void createTpMarker(JavaPlugin plugin) {
		TELEPORT_META = new FixedMetadataValue(plugin, true);
	}

	public static BlockFace yawToFace(float yaw) {
		return CARDINAL_FACES[Math.round(yaw / 90f) & 0x3].getOppositeFace();
	}
	
	public static Vector faceToDirection(BlockFace face) {
		return new Vector(face.getModX(), face.getModY(), face.getModZ());
	}
	
	/**
	 * Returns location centered to the middle of the block and facing rounded to the nearest cardinal direction.
	 */
	public static Location cleanSpawn(Location spawn) {
		Vector direction = faceToDirection(yawToFace(spawn.getYaw()));
		spawn.setDirection(direction);
		spawn.setX(spawn.getBlockX() + .5);
		spawn.setY(spawn.getBlockY());
		spawn.setZ(spawn.getBlockZ() + .5);
		return spawn;
	}
	
	/**
	 * Executes a teleportation 1 tick later to prevent "Player moved too quickly" warnings.
	 */
	public static void tpTick(Player player, Location location, JavaPlugin plugin, BooleanSupplier stillValid) {
		new BukkitRunnable() {
			@Override
			public void run() {
				if (player.isOnline() && stillValid.getAsBoolean()) tpWithinWorld(player, location);
			}
		}.runTaskLater(plugin, 1);
	}


	public static boolean tpWithinWorld(Player player, Location location) {
		World world = player.getWorld();
		return world.equals(location.getWorld()) && tpMarked(player, location) && world.equals(player.getWorld());
	}

	public static boolean tpWithinWorld(Player player, Location location, BooleanSupplier ownsRoundPlayer) {
		UUID id = player.getUniqueId();
		World world = player.getWorld();
		if (!world.equals(location.getWorld()) || !ownsRoundPlayer.getAsBoolean()) return false;

		TeleportScope scope = new TeleportScope(player.getLocation().clone());
		TeleportScope parent = ARENA_TELEPORTS.put(id, scope);
		try {
			return teleportMarked(player, location) && ownsRoundPlayer.getAsBoolean()
					&& world.equals(player.getWorld());
		} finally {
			if (parent == null) ARENA_TELEPORTS.remove(id);
			else ARENA_TELEPORTS.put(id, parent);

			// A nested lobby return, exit or rejoin can finish before Bukkit applies the arena move.
			if (player.isOnline()) {
				if (!ownsRoundPlayer.getAsBoolean() && !scope.destination.equals(player.getLocation())) {
					tpMarked(player, scope.destination);
				}
				if (parent != null) parent.destination = player.getLocation().clone();
			}
		}
	}

	public static boolean tpMarked(Player player, Location location) {
		TeleportScope scope = ARENA_TELEPORTS.get(player.getUniqueId());
		boolean teleported = teleportMarked(player, location);
		if (teleported && scope != null) scope.destination = player.getLocation().clone();
		return teleported;
	}

	private static boolean teleportMarked(Player player, Location location) {
		boolean alreadyMarked = player.hasMetadata(TELEPORT_MARKER);
		if (!alreadyMarked) player.setMetadata(TELEPORT_MARKER, TELEPORT_META);
		try {
			return player.teleport(location);
		} finally {
			if (!alreadyMarked) player.removeMetadata(TELEPORT_MARKER, TELEPORT_META.getOwningPlugin());
		}
	}

	public static String humanBlockPos(Location location) {
		return String.format("x:%d, y:%d, z:%d", location.getBlockX(), location.getBlockY(), location.getBlockZ());
	}
	
	public static int getWorldMinY(World world) {
		try {
			return world.getMinHeight();
		} catch (NoSuchMethodError e) {
			return 0;
		}
	}
}
