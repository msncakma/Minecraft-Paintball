package me.gorgeousone.paintball.command.game;

import me.gorgeousone.paintball.cmdframework.command.BaseCommand;
import me.gorgeousone.paintball.menu.PaintballMenus;
import me.gorgeousone.paintball.menu.Presentation;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;

public final class MenuCommand extends BaseCommand {
    private final PaintballMenus menus;

    public MenuCommand(PaintballMenus menus) {
        super("menu");
        addAlias("menü");
        this.menus = menus;
    }

    @Override protected void onCommand(CommandSender sender, String[] args) {
        Player player = (Player) sender;
        try {
            if (args.length == 0) openPlayer(menus, player);
            else if (args.length == 1 && List.of("admin", "yönetim", "yonetim").contains(args[0])) {
                menus.openAdmin(player, 0);
            } else if (args.length == 1 && List.of("help", "yardım", "yardim").contains(args[0])) {
                menus.openHelp(player);
            } else sendUsage(sender);
        } catch (IllegalStateException e) {
            Presentation.send(player, e.getMessage());
        }
    }

    public static void openPlayer(PaintballMenus menus, Player player) {
        if (!player.hasPermission("paintball.play")) {
            Presentation.send(player, Presentation.NO_ACCESS);
            return;
        }
        try {
            menus.openPlayer(player);
        } catch (IllegalStateException e) {
            Presentation.send(player, e.getMessage());
        }
    }

    @Override public String getUsage() {
        return "/pb menü [yardım|yönetim]";
    }
}
