package me.gorgeousone.paintball.command.game;

import me.gorgeousone.paintball.cmdframework.command.BaseCommand;
import me.gorgeousone.paintball.stats.StatsService;
import org.bukkit.command.CommandSender;

/** Explicitly imports staged legacy copies on the stats worker. */
public final class StatsMigrationCommand extends BaseCommand {
    private final StatsService stats;

    public StatsMigrationCommand(StatsService stats) {
        super("stats-migrate");
        this.stats = stats;
        setPermission("paintball.configure");
        setPlayerRequired(false);
    }

    @Override public void onCommand(CommandSender sender, String[] args) {
        if (args.length == 1 && args[0].equals("status")) {
            sender.sendMessage(stats.migrationStatus());
        } else if (args.length == 1 && args[0].equals("confirm")) {
            sender.sendMessage(stats.requestMigration() ? "Geçiş sıraya alındı. /pb stats-migrate status"
                    : "Geçiş zaten sırada veya depo kapanıyor.");
        } else {
            sender.sendMessage("YAML kopyalarını persistence/legacy-import dizinine hazırlayın.");
            sender.sendMessage("/pb stats-migrate confirm · yedekler ve içe alır");
            sender.sendMessage("/pb stats-migrate status · geçiş durumunu gösterir");
        }
    }
}
