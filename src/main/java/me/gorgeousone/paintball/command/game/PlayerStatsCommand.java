package me.gorgeousone.paintball.command.game;

import me.gorgeousone.paintball.Message;
import me.gorgeousone.paintball.PaintballPlugin;
import me.gorgeousone.paintball.cmdframework.argument.ArgType;
import me.gorgeousone.paintball.cmdframework.argument.ArgValue;
import me.gorgeousone.paintball.cmdframework.argument.Argument;
import me.gorgeousone.paintball.cmdframework.command.ArgCommand;
import me.gorgeousone.paintball.kit.KitType;
import me.gorgeousone.paintball.stats.StatsService;
import me.gorgeousone.paintball.stats.StatsView;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** Displays cached statistics. Offline players can be selected by their UUID. */
public class PlayerStatsCommand extends ArgCommand {
    private final PaintballPlugin plugin;

    public PlayerStatsCommand(PaintballPlugin plugin) {
        super("stats");
        addAlias("istatistik");
        addArg(new Argument("player-or-uuid", ArgType.STRING).setDefault("~"));
        setPlayerRequired(false);
        this.plugin = plugin;
    }

    @Override
    protected void executeArgs(CommandSender sender, List<ArgValue> argValues, Set<String> usedFlags) {
        String target = argValues.get(0).get();
        if (target.equals("~")) {
            if (sender instanceof Player) showStats(plugin, sender, (Player) sender);
            else Message.STATS_PLAYER_REQUIRED.send(sender);
            return;
        }
        Player player = Bukkit.getPlayerExact(target);
        if (player != null) {
            showStats(plugin, sender, player);
            return;
        }
        try {
            UUID id = UUID.fromString(target);
            if (!id.toString().equalsIgnoreCase(target)) throw new IllegalArgumentException("UUID");
            showStats(plugin.stats(), sender, id, id.toString());
        } catch (IllegalArgumentException e) {
            sender.sendMessage("Çevrimdışı oyuncu için UUID kullanın. /pb stats <uuid>");
        }
    }

    public static String state(PaintballPlugin plugin, UUID id) {
        return plugin.stats() == null ? "İstatistik deposu başlatılıyor" : plugin.stats().view(id).description();
    }

    public static void showStats(PaintballPlugin plugin, CommandSender sender, OfflinePlayer player) {
        showStats(plugin.stats(), sender, player.getUniqueId(), player.getName());
    }

    private static void showStats(StatsService service, CommandSender sender, UUID id, String name) {
        if (service == null) {
            sender.sendMessage("İstatistik deposu başlatılıyor.");
            return;
        }
        StatsView view = service.view(id);
        sender.sendMessage("§7" + view.description() + (view.hasValues() ? "" : ". Biraz sonra tekrar bak."));
        if (!view.hasValues()) return;
        sender.sendMessage("§eİstatistik · " + name
                + "\n§7Oynanan tur §f" + view.value("games_played")
                + "\n§7Galibiyet / mağlubiyet §f" + view.value("games_won") + "/" + view.value("games_lost")
                + "\n§7Eleme / ölüm §f" + view.value("kills") + "/" + view.value("deaths") + " " + view.value("kd")
                + "\n§7Canlandırma §f" + view.value("revives"));
        for (KitType kit : KitType.values()) {
            String key = kit.name().toLowerCase(Locale.ROOT);
            sender.sendMessage("§e" + kit.gunName + " §7Seçim §f" + view.value(key + "_times_used")
                    + " §7Atış §f" + view.value(key + "_shots_fired") + " §7İsabet §f" + view.value(key + "_accuracy"));
        }
    }

    @Override
    protected List<String> onTabComplete(CommandSender sender, String[] stringArgs) {
        return Bukkit.getOnlinePlayers().stream().map(Player::getName).collect(Collectors.toList());
    }
}
