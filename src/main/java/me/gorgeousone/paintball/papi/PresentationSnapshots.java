package me.gorgeousone.paintball.papi;

import me.gorgeousone.paintball.ConfigSettings;
import me.gorgeousone.paintball.game.PbGame;
import me.gorgeousone.paintball.game.PbLobby;
import me.gorgeousone.paintball.game.PbLobbyHandler;
import me.gorgeousone.paintball.kit.KitType;
import me.gorgeousone.paintball.menu.Presentation;
import me.gorgeousone.paintball.team.PbTeam;
import me.gorgeousone.paintball.util.ConfigUtil;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Main-thread producer. Packet/chat/PAPI callers only read the published immutable values. */
public final class PresentationSnapshots {
    private final JavaPlugin plugin;
    private final PbLobbyHandler lobbies;
    private final Map<UUID, Map<String, String>> totals = new HashMap<>();
    private volatile Map<UUID, Map<String, String>> published = Map.of();

    public PresentationSnapshots(JavaPlugin plugin, PbLobbyHandler lobbies) {
        this.plugin = plugin;
        this.lobbies = lobbies;
    }

    public String value(UUID id, String key) {
        Map<String, String> values = id == null ? null : published.get(id);
        return values == null ? null : values.get(key);
    }

    public void clear() {
        published = Map.of();
        totals.clear();
    }

    public void refreshStats(UUID id) {
        if (totals.containsKey(id)) totals.put(id, readStats(id));
    }

    public void refresh() {
        Map<UUID, Map<String, String>> next = new HashMap<>();
        Set<UUID> online = new HashSet<>();
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            UUID id = player.getUniqueId();
            online.add(id);
            Map<String, String> values = new HashMap<>(totals.computeIfAbsent(id, this::readStats));
            values.put("active", "false");
            values.put("list_prefix", "");
            values.put("observer", "false");
            values.put("role", "");
            values.put("team", "");
            values.put("team_color", "");
            for (String key : java.util.List.of("mode", "lobby", "session", "seconds", "participants", "spectators", "arena", "round_state")) {
                values.put(key, "");
            }
            PbLobby lobby = lobbies.getLobby(id);
            if (lobby != null && lobby.hasPlayer(id)) describe(values, lobby, id);
            next.put(id, Map.copyOf(values));
        }
        totals.keySet().retainAll(online);
        published = Map.copyOf(next);
    }

    private static void describe(Map<String, String> values, PbLobby lobby, UUID id) {
        PbGame game = lobby.getGame();
        boolean observer = lobby.isSpectating(id);
        PbTeam team = observer || !game.isRunning() ? null : game.getTeam(id);
        String color = observer ? "§8" : team == null ? "§7" : team.getType().prefixColor.toString();
        String role = observer ? "İzleyici" : !game.isRunning() ? "Lobide" : game.isAlive(id) ? "Oyuncu" : "Elendi";
        values.put("active", "true");
        values.put("lobby", lobby.getName());
        values.put("role", role);
        values.put("round_state", game.isRunning() ? game.roundStateLabel() : "Lobi");
        values.put("observer", Boolean.toString(observer));
        values.put("team_color", color);
        values.put("team", team == null ? "" : team.getType().displayName);
        values.put("list_prefix", observer ? "§8[İzleyici] §8" : game.isRunning() && !game.isAlive(id) ? "§7[Elendi] " + color : color);
        values.put("mode", Presentation.mode(game.isRunning() ? game.getRules().mode() : lobby.getRules().mode()));
        values.put("session", lobby.sessionStatus());
        values.put("seconds", game.isRunning() ? Integer.toString(game.remainingSeconds()) : "");
        values.put("participants", Integer.toString(game.size()));
        values.put("spectators", Integer.toString(lobby.spectatorCount()));
        values.put("arena", game.getPlayedArena() == null ? "" : game.getPlayedArena().getSpacedName());
        if (team != null) {
            String template = game.isAlive(id) ? ConfigSettings.CHAT_PREFIX_ALIVE : ConfigSettings.CHAT_PREFIX_DEAD;
            String format = template.replace("%", "%%")
                    .replace("%%player%%", "%1$s").replace("%%team-color%%", color);
            values.put("chat_format", format + " %2$s");
        }
    }

    private Map<String, String> readStats(UUID id) {
        File file = ConfigUtil.matchFirstFile(id.toString(), "player_stats", plugin);
        YamlConfiguration yaml = file == null ? new YamlConfiguration() : YamlConfiguration.loadConfiguration(file);
        Map<String, String> stats = new HashMap<>();
        int games = yaml.getInt("games-played");
        int wins = yaml.getInt("games-won");
        int kills = yaml.getInt("kills");
        int deaths = yaml.getInt("deaths");
        stats.put("games_played", Integer.toString(games));
        stats.put("games_won", Integer.toString(wins));
        stats.put("games_lost", Integer.toString(games - wins));
        stats.put("kills", Integer.toString(kills));
        stats.put("deaths", Integer.toString(deaths));
        stats.put("kd", String.format(Locale.ROOT, "%.2f", deaths == 0 ? (double) kills : (double) kills / deaths));
        stats.put("revives", Integer.toString(yaml.getInt("revives")));
        for (KitType kit : KitType.values()) {
            String key = kit.name().toLowerCase(Locale.ROOT);
            String path = "gun-stats." + key.replace('_', '-') + ".";
            int shots = yaml.getInt(path + "shots-fired");
            int hits = yaml.getInt(path + "bullet-hits");
            stats.put(key + "_times_used", Integer.toString(yaml.getInt(path + "times-used")));
            stats.put(key + "_shots_fired", Integer.toString(shots));
            stats.put(key + "_bullet_hits", Integer.toString(hits));
            stats.put(key + "_accuracy", String.format(Locale.ROOT, "%.1f%%", shots == 0 ? 0 : 100.0 * hits / shots));
        }
        return stats;
    }
}
