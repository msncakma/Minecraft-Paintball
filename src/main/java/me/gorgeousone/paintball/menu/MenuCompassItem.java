package me.gorgeousone.paintball.menu;

import me.gorgeousone.paintball.util.version.Version;
import me.gorgeousone.paintball.util.version.VersionUtil;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

public final class MenuCompassItem {
    private static final NamespacedKey KEY = new NamespacedKey("minecraftpaintball", "menu_compass");
    private static final byte MARKER = 1;
    private static final Version FIRST_PDC_VERSION = new Version("1.14");

    private MenuCompassItem() {}

    static boolean supported() {
        return VersionUtil.SERVER_VERSION == null || !VersionUtil.SERVER_VERSION.isBelow(FIRST_PDC_VERSION);
    }

    public static boolean isOwned(ItemStack item) {
        if (item == null || item.getType() != Material.COMPASS || !supported()) return false;
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return false;
        PersistentDataContainer data = meta.getPersistentDataContainer();
        return data.has(KEY, PersistentDataType.BYTE)
                && Byte.valueOf(MARKER).equals(data.get(KEY, PersistentDataType.BYTE));
    }

    static ItemStack create() {
        ItemStack item = new ItemStack(Material.COMPASS);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName("Paintball Menüsü");
        meta.getPersistentDataContainer().set(KEY, PersistentDataType.BYTE, MARKER);
        item.setItemMeta(meta);
        return item;
    }

    public static void clear(Player player) {
        clean(player, -1);
    }

    // Keep one single-item stack in the requested slot and remove all other marked copies.
    static boolean clean(Player player, int keepSlot) {
        PlayerInventory inventory = player.getInventory();
        ItemStack[] contents = inventory.getContents();
        boolean kept = false;
        for (int slot = 0; slot < contents.length; slot++) {
            ItemStack item = contents[slot];
            if (!isOwned(item)) continue;
            if (slot == keepSlot && item.getAmount() == 1) {
                kept = true;
            } else {
                inventory.setItem(slot, null);
            }
        }
        if (isOwned(player.getItemOnCursor())) player.setItemOnCursor(null);
        return kept;
    }
}
