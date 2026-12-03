package me.gorgeousone.paintball.stats;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.mariadb.jdbc.MariaDbDataSource;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.*;

final class MariaStats implements AutoCloseable {
    private final HikariDataSource pool;
    private boolean initialized;

    MariaStats(String url, String user, String password) throws SQLException {
        MariaDbDataSource source = new MariaDbDataSource(url);
        source.setUser(user);
        source.setPassword(password);
        HikariConfig config = new HikariConfig();
        config.setDataSource(source);
        config.setMaximumPoolSize(2);
        config.setMinimumIdle(0);
        config.setConnectionTimeout(1500);
        config.setInitializationFailTimeout(-1);
        config.setPoolName("PaintballStats");
        pool = new HikariDataSource(config);
    }

    void initialize() throws SQLException, IOException {
        if (initialized) return;
        try (Connection connection = pool.getConnection(); Statement statement = connection.createStatement();
             InputStream schema = MariaStats.class.getResourceAsStream("/sql/V1.sql")) {
            String[] statements = new String(schema.readAllBytes(), StandardCharsets.UTF_8).split(";");
            statement.execute(statements[0]);
            try (ResultSet versions = statement.executeQuery("SELECT MAX(version) FROM pb_schema")) {
                versions.next();
                int version = versions.getInt(1);
                if (version > 1) throw new SQLException("Unsupported schema version");
                if (version == 1) {
                    initialized = true;
                    return;
                }
            }
            for (int i = 1; i < statements.length; i++) {
                if (!statements[i].isBlank()) statement.execute(statements[i]);
            }
            statement.executeUpdate("INSERT IGNORE INTO pb_schema(version) VALUES (1)");
            initialized = true;
        }
    }

    void store(EventSnapshot event, byte[] fingerprint) throws SQLException {
        try (Connection connection = pool.getConnection()) {
            connection.setAutoCommit(false);
            try {
                if (event.kind.equals("LEGACY")) {
                    storeLegacy(connection, event.participants.get(0), fingerprint);
                } else {
                    storeEvent(connection, event, fingerprint);
                }
                connection.commit();
            } catch (SQLException | RuntimeException e) {
                connection.rollback();
                throw e;
            }
        }
    }

    private void storeEvent(Connection c, EventSnapshot e, byte[] hash) throws SQLException {
        try {
            update(c, "INSERT INTO pb_event VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                    e.id, e.session, e.kind, e.lobby, e.mode, e.arena, e.status, e.winningTeam, e.winner,
                    utc(e.started), e.ended == EventSnapshot.UNKNOWN_END ? null : utc(e.ended),
                    known(e.completedRounds), known(e.emberScore), known(e.iceScore), hash);
        } catch (SQLException failure) {
            if (failure.getErrorCode() == 1062
                    && exists(c, "SELECT fingerprint FROM pb_event WHERE id=? FOR UPDATE", e.id, hash)) return;
            throw failure;
        }
        try (PreparedStatement participants = c.prepareStatement("INSERT INTO pb_participant VALUES (?,?,?,?,?,?,?,?,?)");
             PreparedStatement guns = c.prepareStatement("INSERT INTO pb_event_gun VALUES (?,?,?,?,?,?)")) {
            for (EventSnapshot.Participant p : e.participants) {
                bind(participants, e.id, p.id, p.team, p.departed, p.games, p.wins, p.kills, p.deaths, p.revives);
                participants.addBatch();
                for (var entry : p.guns.entrySet()) {
                    EventSnapshot.Gun g = entry.getValue();
                    bind(guns, e.id, p.id, entry.getKey(), g.uses, g.shots, g.hits);
                    guns.addBatch();
                }
            }
            participants.executeBatch();
            guns.executeBatch();
        }
    }

    private void storeLegacy(Connection c, EventSnapshot.Participant p, byte[] hash) throws SQLException {
        try {
            update(c, "INSERT INTO pb_legacy VALUES (?,?,?,?,?,?,?)",
                    p.id, hash, p.games, p.wins, p.kills, p.deaths, p.revives);
        } catch (SQLException e) {
            if (e.getErrorCode() == 1062 && exists(c, "SELECT source_hash FROM pb_legacy WHERE player_uuid=? FOR UPDATE", p.id, hash)) return;
            throw e;
        }
        for (var entry : p.guns.entrySet()) {
            EventSnapshot.Gun gun = entry.getValue();
            update(c, "INSERT INTO pb_legacy_gun VALUES (?,?,?,?,?)",
                    p.id, entry.getKey(), gun.uses, gun.shots, gun.hits);
        }
    }

    private static boolean exists(Connection c, String sql, UUID id, byte[] hash) throws SQLException {
        try (PreparedStatement statement = c.prepareStatement(sql)) {
            bind(statement, id);
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next()) return false;
                if (!Arrays.equals(hash, rows.getBytes(1))) throw new SnapshotConflict();
                return true;
            }
        }
    }

    static final class SnapshotConflict extends SQLException {
        SnapshotConflict() { super("Immutable snapshot conflict"); }
    }

    void ping() throws SQLException {
        try (Connection c = pool.getConnection()) {
            if (!c.isValid(1)) throw new SQLException("MariaDB unavailable");
        }
    }

    List<EventSnapshot> sessionRounds(UUID session) throws SQLException {
        String sql = "SELECT e.id,e.lobby,e.mode,e.arena,e.status,e.winning_team,e.started_utc,e.ended_utc,"
                + "p.player_uuid,p.team,p.departed,p.games,p.wins,p.kills,p.deaths,p.revives,"
                + "g.gun,g.uses_count,g.shots,g.hits FROM pb_rounds e "
                + "LEFT JOIN pb_participant p ON p.event_id=e.id "
                + "LEFT JOIN pb_event_gun g ON g.event_id=p.event_id AND g.player_uuid=p.player_uuid "
                + "WHERE e.session_id=? ORDER BY e.id,p.player_uuid";
        List<EventSnapshot> rounds = new ArrayList<>();
        try (Connection c = pool.getConnection(); PreparedStatement statement = c.prepareStatement(sql)) {
            bind(statement, session);
            try (ResultSet rows = statement.executeQuery()) {
                boolean more = rows.next();
                while (more) {
                    String id = rows.getString("id");
                    String lobby = rows.getString("lobby"), mode = rows.getString("mode"), arena = rows.getString("arena");
                    String status = rows.getString("status"), team = rows.getString("winning_team");
                    long started = epoch(rows, "started_utc"), ended = epoch(rows, "ended_utc");
                    List<EventSnapshot.Participant> participants = new ArrayList<>();
                    do {
                        String player = rows.getString("player_uuid");
                        if (player == null) {
                            more = rows.next();
                            break;
                        }
                        String playerTeam = rows.getString("team");
                        boolean departed = rows.getBoolean("departed");
                        int games = rows.getInt("games"), wins = rows.getInt("wins"), kills = rows.getInt("kills");
                        int deaths = rows.getInt("deaths"), revives = rows.getInt("revives");
                        Map<String, EventSnapshot.Gun> guns = new HashMap<>();
                        do {
                            String gun = rows.getString("gun");
                            if (gun != null) guns.put(gun, new EventSnapshot.Gun(rows.getInt("uses_count"),
                                    rows.getInt("shots"), rows.getInt("hits")));
                            more = rows.next();
                        } while (more && id.equals(rows.getString("id")) && player.equals(rows.getString("player_uuid")));
                        participants.add(new EventSnapshot.Participant(UUID.fromString(player), playerTeam, departed,
                                games, wins, kills, deaths, revives, guns));
                    } while (more && id.equals(rows.getString("id")));
                    rounds.add(new EventSnapshot(UUID.fromString(id), session, "ROUND", lobby, mode, arena,
                            status, team, null, started, ended, 0, 0, 0, participants));
                }
            }
        }
        return rounds;
    }

    private static long epoch(ResultSet rows, String column) throws SQLException {
        LocalDateTime time = rows.getObject(column, LocalDateTime.class);
        return time == null ? EventSnapshot.UNKNOWN_END : time.toInstant(ZoneOffset.UTC).toEpochMilli();
    }

    StatsView read(UUID id) throws SQLException {
        StatsView.Totals totals = new StatsView.Totals();
        try (Connection c = pool.getConnection();
             PreparedStatement summary = c.prepareStatement(
                     "SELECT SUM(games),SUM(wins),SUM(kills),SUM(deaths),SUM(revives) FROM ("
                     + "SELECT games,wins,kills,deaths,revives FROM pb_round_results WHERE player_uuid=? UNION ALL "
                     + "SELECT games,wins,kills,deaths,revives FROM pb_legacy WHERE player_uuid=?) totals");
             PreparedStatement guns = c.prepareStatement(
                     "SELECT gun,SUM(uses_count),SUM(shots),SUM(hits) FROM ("
                     + "SELECT g.gun,g.uses_count,g.shots,g.hits FROM pb_event_gun g "
                     + "JOIN pb_round_results r ON r.event_id=g.event_id AND r.player_uuid=g.player_uuid "
                     + "WHERE g.player_uuid=? UNION ALL "
                     + "SELECT gun,uses_count,shots,hits FROM pb_legacy_gun WHERE player_uuid=?) totals GROUP BY gun")) {
            c.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            c.setAutoCommit(false);
            bind(summary, id, id);
            try (ResultSet rows = summary.executeQuery()) {
                if (rows.next()) {
                    totals.games = rows.getLong(1);
                    totals.wins = rows.getLong(2);
                    totals.kills = rows.getLong(3);
                    totals.deaths = rows.getLong(4);
                    totals.revives = rows.getLong(5);
                }
            }
            bind(guns, id, id);
            try (ResultSet rows = guns.executeQuery()) {
                while (rows.next()) totals.addGun(rows.getString(1), rows.getLong(2), rows.getLong(3), rows.getLong(4));
            }
            c.commit();
        }
        return totals.view("synced");
    }

    private static Integer known(int value) {
        return value < 0 ? null : value;
    }

    private static LocalDateTime utc(long time) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(time), ZoneOffset.UTC);
    }

    private static void update(Connection c, String sql, Object... values) throws SQLException {
        try (PreparedStatement statement = c.prepareStatement(sql)) {
            bind(statement, values);
            statement.executeUpdate();
        }
    }

    private static void bind(PreparedStatement statement, Object... values) throws SQLException {
        for (int i = 0; i < values.length; i++) {
            Object value = values[i];
            statement.setObject(i + 1, value instanceof UUID ? value.toString() : value);
        }
    }

    @Override public void close() { pool.close(); }
}
