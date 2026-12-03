package me.gorgeousone.paintball.util;

import com.google.common.collect.MapMaker;
import me.gorgeousone.paintball.ConfigSettings;
import me.gorgeousone.paintball.menu.MenuCompassItem;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

public abstract class ItemUtil {

	private static final String BACKUPS_FOLDER = "backups/inventory/";

	// Bukkit admission, quit and restore callbacks run synchronously on the server thread.
	private static final Set<UUID> RESTORING = new HashSet<>();
	// Weak keys use object identity, so a reconnect with the same UUID starts fresh.
	private static final Map<Player, Boolean> RESTORED_CONNECTIONS = new MapMaker().weakKeys().makeMap();

	private ItemUtil() {}

	public static ItemStack nameItem(ItemStack item, String displayName) {
		ItemMeta meta = item.getItemMeta();
		meta.setDisplayName(displayName);
		item.setItemMeta(meta);
		return item;
	}

	public static void setModelData(ItemMeta meta, int data) {
		try {
			meta.setCustomModelData(data);
		} catch (NoSuchMethodError oneThirteen) {
			meta.setUnbreakable(true);
		}
	}

	public static void addMagicGlow(ItemStack item) {
		ItemMeta meta = item.getItemMeta();
		meta.addEnchant(Enchantment.ARROW_INFINITE, 1, false);
		meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
		item.setItemMeta(meta);
	}

	public static void removeMagicGlow(ItemStack item) {
		ItemMeta meta = item.getItemMeta();
		meta.removeEnchant(Enchantment.ARROW_INFINITE);
		item.setItemMeta(meta);
	}

	public static void saveInventory(Player player, Location spawn, JavaPlugin plugin) {
		File folder = new File(plugin.getDataFolder(), BACKUPS_FOLDER);
		try {
			if (findBackup(folder, player.getUniqueId()) != null) {
				throw new IllegalStateException("A Paintball player backup is still pending. Use /pb leave to recover it.");
			}
			MenuCompassItem.clear(player);
			writeBackup(folder.toPath(), player.getUniqueId(), snapshot(player, spawn));
		} catch (IOException e) {
			plugin.getLogger().log(Level.SEVERE, "Could not save Paintball backup for " + player.getUniqueId(), e);
			throw new IllegalStateException("Could not save your Paintball player backup.");
		}
	}

	private static YamlConfiguration snapshot(Player player, Location spawn) {
		YamlConfiguration backup = new YamlConfiguration();
		backup.set("origin", player.getLocation());
		backup.set("gamemode", player.getGameMode().name());
		backup.set("allow-flight", player.getAllowFlight());
		backup.set("flying", player.isFlying());
		backup.set("collidable", player.isCollidable());
		backup.set("max-health", getPlayerBaseHealth(player));
		backup.set("health", player.getHealth());
		backup.set("food", player.getFoodLevel());
		backup.set("level", player.getLevel());
		backup.set("exp", player.getExp());
		backup.set("total-exp", player.getTotalExperience());
		backup.set("speed", player.getPotionEffect(PotionEffectType.SPEED));
		backup.set("blindness", player.getPotionEffect(PotionEffectType.BLINDNESS));
		backup.set("saturation", player.getSaturation());
		backup.set("exhaustion", player.getExhaustion());
		backup.set("spawn", spawn);

		ConfigurationSection itemSection = backup.createSection("items");
		PlayerInventory inv = player.getInventory();
		ItemStack[] contents = inv.getContents();

		for (int i = 0; i < contents.length; ++i) {
			ItemStack item = contents[i];

			if (item != null) {
				itemSection.set("" + i, item);
			}
		}
		return backup;
	}

	static File findBackup(File folder, UUID id) throws IOException {
		if (Files.notExists(folder.toPath())) return null;
		File[] matches = folder.listFiles(file -> file.isFile() && file.getName().endsWith(id + ".yml"));
		if (matches == null) throw new IOException("Cannot read backup directory " + folder);
		if (matches.length > 1) throw new IOException("Ambiguous Paintball backups for " + id);
		return matches.length == 1 ? matches[0] : null;
	}

	static void writeBackup(Path folder, UUID id, YamlConfiguration backup) throws IOException {
		Files.createDirectories(folder);
		Path temporary = Files.createTempFile(folder, "snapshot-", ".tmp");
		try {
			backup.save(temporary.toFile());
			Files.move(temporary, folder.resolve(id + ".yml"), StandardCopyOption.ATOMIC_MOVE);
		} finally {
			Files.deleteIfExists(temporary);
		}
	}

	public static void preparePlayer(Player player, Runnable checkOwnership) {
		PlayerInventory inventory = player.getInventory();
		inventory.setContents(new ItemStack[inventory.getSize()]);
		player.removePotionEffect(PotionEffectType.SPEED);
		checkOwnership.run();
		player.removePotionEffect(PotionEffectType.BLINDNESS);
		checkOwnership.run();
		player.setFlying(false);
		player.setAllowFlight(false);
		player.setCollidable(true);
		setPlayerMaxHealth(player, 2 * ConfigSettings.PLAYER_HEALTH_POINTS);
		player.setHealth(Math.min(2 * ConfigSettings.PLAYER_HEALTH_POINTS,
				player.getAttribute(Attribute.GENERIC_MAX_HEALTH).getValue()));
		player.setFoodLevel(20);
		player.setLevel(0);
		player.setExp(0);
		player.setTotalExperience(0);
	}

	public static boolean isRestoring(UUID id) {
		return RESTORING.contains(id);
	}

	public static boolean restoredOnConnection(Player player) {
		return RESTORED_CONNECTIONS.containsKey(player);
	}

	public static boolean hasPlayerBackup(Player player, JavaPlugin plugin) {
		try {
			return findBackup(new File(plugin.getDataFolder(), BACKUPS_FOLDER), player.getUniqueId()) != null;
		} catch (IOException e) {
			return true; // Use the restore path to report unreadable or ambiguous backups.
		}
	}

	public static boolean loadPlayerBackup(Player player, JavaPlugin plugin, boolean doTeleport) {
		return loadPlayerBackup(player, plugin, doTeleport, false);
	}

	public static boolean loadPlayerBackup(Player player, JavaPlugin plugin, boolean doTeleport, boolean clearEquipment) {
		return restorePlayer(player, plugin, doTeleport, false, clearEquipment, false);
	}

	public static boolean rollbackPlayerBackup(Player player, JavaPlugin plugin, boolean clearEquipment) {
		return restorePlayer(player, plugin, true, true, clearEquipment, false);
	}

	public static boolean restorePlayerInPlace(Player player, JavaPlugin plugin) {
		return restorePlayer(player, plugin, false, false, false, true);
	}

	private static boolean restorePlayer(Player player, JavaPlugin plugin, boolean doTeleport,
			boolean rollback, boolean clearEquipment, boolean inPlace) {
		UUID id = player.getUniqueId();
		if (!RESTORING.add(id)) return false;
		try {
			File file = findBackup(new File(plugin.getDataFolder(), BACKUPS_FOLDER), id);
			if (file == null) return false;
			YamlConfiguration backup = new YamlConfiguration();
			backup.load(file);
			GameMode mode = GameMode.valueOf(backup.getString("gamemode", ""));
			ItemStack[] contents = readContents(backup, player.getInventory().getSize());
			Location origin = backup.getLocation("origin");
			if (backup.contains("origin") && origin == null) throw new IllegalStateException("Missing snapshot origin");
			if (inPlace && (origin == null || !origin.getWorld().equals(player.getWorld()))) {
				throw new IllegalStateException("In-place recovery requires the original snapshot world.");
			}
			if (clearEquipment && origin != null && origin.getWorld().equals(player.getWorld())) {
				player.getInventory().setContents(new ItemStack[contents.length]);
			}
			Location exit = rollback ? null : backup.getLocation("spawn");
			Location destination = restoreDestination(origin, exit, doTeleport ||
					(origin != null && !origin.getWorld().equals(player.getWorld())));
			if (destination != null && !(rollback && destination.equals(player.getLocation()))
					&& !LocationUtil.tpMarked(player, destination)) {
				throw new IllegalStateException("Teleport to the snapshot destination was cancelled.");
			}
			Location expectedWorld = destination != null ? destination : origin;
			checkRestoreWorld(player, expectedWorld);
			player.setGameMode(mode);
			checkRestoreWorld(player, expectedWorld);
			if (player.getGameMode() != mode) throw new IllegalStateException("Restore game mode change was cancelled.");
			applyBackup(player, backup, mode);
			checkRestoreWorld(player, expectedWorld);
			PlayerInventory inventory = player.getInventory();
			ItemStack[] beforeRestore = inventory.getContents();
			try {
				inventory.setContents(contents);
				persistRestore(player::saveData, file.toPath());
			} catch (IOException | RuntimeException failure) {
				// Keep the snapshot as the sole usable copy if persistence did not finish.
				try {
					inventory.setContents(beforeRestore);
				} catch (RuntimeException rollbackFailure) {
					failure.addSuppressed(rollbackFailure);
				}
				throw failure;
			}
			RESTORED_CONNECTIONS.put(player, true);
			return true;
		} catch (IOException | InvalidConfigurationException | RuntimeException e) {
			plugin.getLogger().log(Level.WARNING, "Paintball backup retained for " + id, e);
			player.sendMessage("Your Paintball backup is pending. Use /pb leave to retry or /pb leave --here in the original world. Contact an administrator if it still fails.");
			return false;
		} finally {
			RESTORING.remove(id);
		}
	}

	private static void checkRestoreWorld(Player player, Location destination) {
		if (destination != null && !destination.getWorld().equals(player.getWorld())) {
			throw new IllegalStateException("Player is outside the snapshot world.");
		}
	}

	static Location restoreDestination(Location origin, Location exit, boolean doTeleport) {
		if (origin == null) return doTeleport ? exit : null;
		if (doTeleport && exit != null && origin.getWorld().equals(exit.getWorld())) return exit;
		return doTeleport ? origin : null;
	}

	private static void applyBackup(Player player, YamlConfiguration backup, GameMode mode) {
		boolean allowFlight = backup.getBoolean("allow-flight", mode == GameMode.CREATIVE || mode == GameMode.SPECTATOR);
		player.setAllowFlight(allowFlight);
		player.setFlying(allowFlight && backup.getBoolean("flying", mode == GameMode.SPECTATOR));
		player.setCollidable(backup.getBoolean("collidable", true));
		player.getAttribute(Attribute.GENERIC_MAX_HEALTH).setBaseValue(backup.getDouble("max-health", 20));
		double maxHealth = player.getAttribute(Attribute.GENERIC_MAX_HEALTH).getValue();
		player.setHealth(Math.min(backup.getDouble("health", 20), maxHealth));
		player.setFoodLevel(backup.getInt("food", 20));
		if (backup.contains("saturation")) player.setSaturation((float) backup.getDouble("saturation"));
		if (backup.contains("exhaustion")) player.setExhaustion((float) backup.getDouble("exhaustion"));
		float legacyXp = (float) backup.getDouble("xp", 0);
		player.setLevel(backup.getInt("level", (int) legacyXp));
		player.setExp((float) backup.getDouble("exp", legacyXp % 1));
		if (backup.contains("total-exp")) player.setTotalExperience(backup.getInt("total-exp"));
		if (backup.contains("origin")) restoreEffect(player, backup, "speed", PotionEffectType.SPEED);
		restoreEffect(player, backup, "blindness", PotionEffectType.BLINDNESS);
	}

	private static void restoreEffect(Player player, YamlConfiguration backup, String key, PotionEffectType type) {
		player.removePotionEffect(type);
		PotionEffect effect = (PotionEffect) backup.get(key);
		if (effect != null) player.addPotionEffect(effect);
	}

	static ItemStack[] readContents(YamlConfiguration backup, int size) {
		ConfigurationSection items = backup.getConfigurationSection("items");
		if (items == null) throw new IllegalArgumentException("Missing snapshot inventory");
		ItemStack[] result = new ItemStack[size];
		for (String key : items.getKeys(false)) {
			int slot = Integer.parseInt(key);
			ItemStack item = items.getItemStack(key);
			if (slot < 0 || slot >= size || item == null) throw new IllegalArgumentException("Invalid snapshot slot " + key);
			if (!MenuCompassItem.isOwned(item)) result[slot] = item;
		}
		return result;
	}

	static void persistRestore(Runnable savePlayer, Path backup) throws IOException {
		savePlayer.run();
		Files.delete(backup);
	}

	private static double getPlayerBaseHealth(Player player) {
		return player.getAttribute(Attribute.GENERIC_MAX_HEALTH).getBaseValue();
	}

	private static void setPlayerMaxHealth(Player player, double value) {
		AttributeInstance health = player.getAttribute(Attribute.GENERIC_MAX_HEALTH);
		health.setBaseValue(value);
	}
}
