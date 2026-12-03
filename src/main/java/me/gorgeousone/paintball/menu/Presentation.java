package me.gorgeousone.paintball.menu;

import me.gorgeousone.paintball.game.RoundRules;
import me.gorgeousone.paintball.game.TeamQueue;
import org.bukkit.command.CommandSender;

public final class Presentation {
    public static final String BRAND = "§6§lZurnaCraft §8· §fPaintball";
    public static final String NO_ACCESS = "Bu işlem için yetkin yok.";
    public static final String STALE = "Durum değişti. Menüyü yeniden aç.";
    public static final String CONFIGURE = "paintball.configure";
    public static final String MODERATOR = "paintball.moderator";

    private Presentation() {}

    public static boolean canConfigure(CommandSender sender) {
        return sender.hasPermission(CONFIGURE);
    }

    public static boolean canModerate(CommandSender sender) {
        return sender.hasPermission(MODERATOR);
    }

    public static void send(CommandSender target, String line) {
        target.sendMessage(BRAND + " §8» §f" + line);
    }

    public static String mode(RoundRules.Mode mode) {
        switch (mode) {
            case ELIMINATION: return "Eleme";
            case TDM: return "Takımlı skor (TDM)";
            case DM: return "Herkes tek (FFA)";
            default: throw new AssertionError(mode);
        }
    }

    public static String policy(TeamQueue.Policy policy) {
        switch (policy) {
            case PRESERVE: return "Takımları koru";
            case SHUFFLE: return "Takımları karıştır";
            case BALANCED: return "Skora göre dengele";
            default: throw new AssertionError(policy);
        }
    }
}
