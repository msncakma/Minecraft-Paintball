package me.gorgeousone.paintball.menu;

import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

final class ChestMenu implements InventoryHolder {
    interface Action {
        void run(Player player, ClickType click);
    }

    final Map<Integer, Action> actions = new HashMap<>();
    private final UUID owner;
    private final Predicate<Player> access;
    private final BooleanSupplier current;
    private boolean invalidated;
    Inventory inventory;

    ChestMenu(UUID owner, Predicate<Player> access, BooleanSupplier current) {
        this.owner = owner;
        this.access = access;
        this.current = current;
    }

    @Override public Inventory getInventory() {
        return inventory;
    }

    void checkAccess(Player player) {
        if (!owner.equals(player.getUniqueId()) || !player.hasPermission("paintball.play") || !access.test(player)) {
            throw new IllegalStateException(Presentation.NO_ACCESS);
        }
    }

    boolean isCurrentView(Player player) {
        return !invalidated && player.getOpenInventory().getTopInventory() == inventory;
    }

    void close(Player player) {
        if (!owner.equals(player.getUniqueId())) return;
        invalidated = true;
        player.closeInventory();
    }

    void activate(Player player, int slot, ClickType click) {
        Action action = actions.get(slot);
        if (action == null) return;
        checkAccess(player);
        if (!current.getAsBoolean()) throw new IllegalStateException(Presentation.STALE);
        action.run(player, click);
    }
}
