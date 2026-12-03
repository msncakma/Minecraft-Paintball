package me.gorgeousone.paintball.kit;

import me.gorgeousone.paintball.ConfigSettings;
import me.gorgeousone.paintball.Message;
import me.gorgeousone.paintball.util.ItemUtil;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionData;
import org.bukkit.potion.PotionType;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Class for creating a kit selection UI and storing the selected kits of players.
 */
public class PbKitHandler {
	
	private static Map<KitType, AbstractKit> KITS;
	private static ItemStack WATER_BOMBS;
	
	private final Map<UUID, KitType> playerKits;
	
	public PbKitHandler() {
		this.playerKits = new HashMap<>();
	}
	
	public static void createKits(JavaPlugin plugin) {
		KITS = new HashMap<>();
		KITS.put(KitType.RIFLE, new RifleKit());
		KITS.put(KitType.SHOTGUN, new ShotgunKit(plugin));
		KITS.put(KitType.MACHINE_GUN, new MachineGunKit(plugin));
		//		KITS.put(KitType.SNIPER, new SniperKit());
	}
	
	public void updateConfigKitVals() {
		getKit(KitType.RIFLE).updateSpecs(1, ConfigSettings.RIFLE_BULLET_DMG, ConfigSettings.RIFLE_BULLET_SPEED, ConfigSettings.RIFLE_BULLET_SPREAD);
		getKit(KitType.SHOTGUN).updateSpecs(ConfigSettings.SHOTGUN_BULLET_COUNT, ConfigSettings.SHOTGUN_BULLET_DMG, ConfigSettings.SHOTGUN_BULLET_SPEED, ConfigSettings.SHOTGUN_BULLET_SPREAD);
		getKit(KitType.MACHINE_GUN).updateSpecs(1, ConfigSettings.MACHINE_GUN_BULLET_DMG, ConfigSettings.MACHINE_GUN_BULLET_SPEED, ConfigSettings.MACHINE_GUN_MAX_BULLET_SPREAD);
		WATER_BOMBS = createWaterBombs();
	}
	
	public static AbstractKit getKit(KitType kitType) {
		return KITS.get(kitType);
	}
	
	public boolean hasPlayerKit(UUID playerId) {
		return playerKits.containsKey(playerId);
	}

	public KitType getKitType(UUID playerId) {
		playerKits.putIfAbsent(playerId, KitType.RIFLE);
		return playerKits.get(playerId);
	}
	
	public void setKit(UUID playerId, KitType kitType) {
		removePlayer(playerId);
		playerKits.put(playerId, kitType);
	}
	
	public void removePlayer(UUID playerId) {
		if (!playerKits.containsKey(playerId)) {
			return;
		}
		clearKitState(playerId);
		playerKits.remove(playerId);
	}
	
	public void clearKitState(UUID playerId) {
		KitType kit = playerKits.get(playerId);
		if (kit != null) getKit(kit).removePlayer(playerId);
	}

	public static ItemStack getWaterBombs() {
		return WATER_BOMBS.clone();
	}
	
	private static ItemStack createWaterBombs() {
		ItemStack waterBombs = new ItemStack(Material.SPLASH_POTION, ConfigSettings.WATER_BOMB_COUNT);
		PotionMeta meta = (PotionMeta) waterBombs.getItemMeta();
		meta.setDisplayName(Message.UI_WATER_BOMB);
		meta.setBasePotionData(new PotionData(PotionType.AWKWARD));
		ItemUtil.setModelData(meta, 1337);
		waterBombs.setItemMeta(meta);
		return waterBombs;
	}
	
}
