package me.gorgeousone.paintball.papi;

import me.gorgeousone.paintball.ConfigSettings;
import me.gorgeousone.paintball.game.PbGame;
import me.gorgeousone.paintball.game.PbLobby;
import me.gorgeousone.paintball.game.PbLobbyHandler;
import me.gorgeousone.paintball.menu.Presentation;
import me.gorgeousone.paintball.team.PbTeam;
import me.gorgeousone.paintball.stats.StatsService;
import me.gorgeousone.paintball.stats.StatsView;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.UUID;

/** Main-thread producer. Packet/chat/PAPI callers only read the published immutable values. */
public final class PresentationSnapshots {
    private final JavaPlugin plugin;
    private final PbLobbyHandler lobbies;
    private final StatsService stats;
    private volatile boolean closed;
    private volatile Map<UUID, Map<String, String>> published = Map.of();

    public PresentationSnapshots(JavaPlugin plugin, PbLobbyHandler lobbies, StatsService stats) {
        this.plugin = plugin;
        this.lobbies = lobbies;
        this.stats = stats;
    }

    public String value(UUID id, String key) {
        if (closed || id == null) return null;
        if (StatsView.isKey(key)) return stats.view(id).value(key);
        Map<String, String> values = published.get(id);
        return values == null ? null : values.get(key);
    }

    public void clear() {
        published = Map.of();
        closed = true;
    }

    public void refresh() {
        Map<UUID, Map<String, String>> next = new HashMap<>();
        Map<PbGame, PbGame.RoundPresentation> rounds = new HashMap<>();
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            UUID id = player.getUniqueId();
            stats.view(id);
            Map<String, String> values = new HashMap<>();
            values.put("active", "false");
            values.put("list_prefix", "");
            values.put("observer", "false");
            values.put("round_active", "false");
            values.put("role", "");
            values.put("team", "");
            values.put("team_color", "");
            for (String key : List.of("round_score", "round_outcome", "round_top_1", "round_top_2", "round_top_3", "chat_context", "mode", "lobby", "session", "seconds", "participants", "spectators", "arena", "round_state")) {
                values.put(key, "");
            }
            PbLobby lobby = lobbies.getLobby(id);
            if (lobby != null && lobby.hasPlayer(id)) describe(values, lobby, id, rounds);
            next.put(id, Map.copyOf(values));
        }
        published = Map.copyOf(next);
    }

    private static void describe(Map<String, String> values, PbLobby lobby, UUID id,
                                 Map<PbGame, PbGame.RoundPresentation> rounds) {
        PbGame game = lobby.getGame();
        boolean observer = lobby.isSpectating(id);
        PbTeam team = observer || !game.isRunning() ? null : game.getTeam(id);
        String color = observer ? "§8" : team == null ? "§7" : team.getType().prefixColor.toString();
        String role = observer ? "İzleyici" : !game.isRunning() ? "Lobide" : game.isAlive(id) ? "Oyuncu"
                : game.getRules().respawns() ? "Doğmayı bekliyor" : "Elendi";
        values.put("active", "true");
        values.put("round_active", Boolean.toString(game.isRunning()));
        values.put("lobby", lobby.getName());
        values.put("role", role);
        values.put("round_state", game.isRunning() ? game.roundStateLabel() : "Lobi");
        values.put("observer", Boolean.toString(observer));
        values.put("team_color", color);
        values.put("team", team == null ? "" : team.getType().displayName);
        values.put("list_prefix", color + "[" + role + "] " + color);
        values.put("mode", Presentation.mode(game.isRunning() ? game.getRules().mode() : lobby.getRules().mode()));
        values.put("session", lobby.sessionStatus());
        values.put("seconds", game.isRunning() ? Integer.toString(game.remainingSeconds()) : "");
        values.put("participants", Integer.toString(game.size()));
        values.put("spectators", Integer.toString(lobby.spectatorCount()));
        values.put("arena", game.getPlayedArena() == null ? "" : game.getPlayedArena().getSpacedName());
        String context = color + "[" + role + (team == null ? "" : " · " + team.getType().displayName + color);
        values.put("chat_context", context + "]§r ");
        if (game.isRunning()) {
            PbGame.RoundPresentation round = rounds.computeIfAbsent(game, PbGame::roundPresentation);
            values.put("round_score", round.score());
            values.put("round_outcome", round.outcome());
            for (int i = 0; i < round.top().size(); i++) {
                values.put("round_top_" + (i + 1), round.top().get(i));
            }
        }
        if (team != null) {
            String template = game.isAlive(id) ? ConfigSettings.CHAT_PREFIX_ALIVE : ConfigSettings.CHAT_PREFIX_DEAD;
            String format = template.replace("%", "%%")
                    .replace("%%player%%", "%1$s").replace("%%team-color%%", color);
            values.put("chat_format", format + " %2$s");
        }
    }

}
