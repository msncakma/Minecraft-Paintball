package me.gorgeousone.paintball.stats;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.mariadb.jdbc.MariaDbDataSource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Set;
import java.sql.*;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

import static me.gorgeousone.paintball.stats.StatsServiceTest.*;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

public class MariaStatsIntegrationTest {
    private static final String URL = "jdbc:mariadb://127.0.0.1:34641/paintball_stage4_test";
    private static final String USER = "paintball_stage4";

    @Rule public TemporaryFolder directory = new TemporaryFolder();

    @Test public void schemaReplayOutageMigrationAndSqlReports() throws Exception {
        String control = System.getenv("PAINTBALL_TEST_CONTROL");
        String password = System.getenv("PAINTBALL_TEST_PASSWORD");
        assumeTrue("Private worker fixture must be explicitly enabled", control != null);
        assertEquals(URL, System.getenv("PAINTBALL_TEST_URL"));
        assertEquals(USER, System.getenv("PAINTBALL_TEST_USER"));
        assertTrue(Path.of(control).toRealPath().endsWith("workspace/paintball-nightly-stage4/source/scripts/stage4-worker-db.sh"));
        assertNotNull(password);
        Path root = directory.getRoot().toPath();
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID(), d = UUID.randomUUID();
        EventSnapshot first = round(1000, 2000, "TDM", "alpha", a, List.of(row(a, 2, 1)));
        EventSnapshot last = round(3000, 4000, "DM", "beta", a,
                List.of(row(a, 6, 1), row(b, 6, 1), row(c, 5, 0), row(d, 3, 0)));
        try (MariaStats db = new MariaStats(URL, USER, password);
             MariaStats repeat = new MariaStats(URL, USER, password)) {
            db.initialize();
            repeat.initialize();
            put(db, first);
            put(repeat, first);
            assertEquals("2", db.read(a).value("kills"));
            EventSnapshot incompatible = new EventSnapshot(first.id, null, "ROUND", first.lobby, first.mode,
                    first.arena, first.status, null, a, first.started, first.ended, 1, 0, 0, List.of(row(a, 50, 1)));
            assertThrows(MariaStats.SnapshotConflict.class, () -> put(db, incompatible));
            assertEquals("2", db.read(a).value("kills"));
        }

        StatsService service = remote(root, password);
        try {
            await(() -> "2".equals(service.view(a).value("kills")));
            control(control, "stop");
            await(() -> "offline_cached".equals(service.view(a).status));
            assertEquals("2", service.view(a).value("kills"));
            var ticket = service.reserve();
            assertNotNull(ticket);
            ticket.submit(last);
            await(() -> Files.isRegularFile(root.resolve("mariadb/" + last.id + ".pb")));
        } finally {
            service.close();
            assertTrue(service.awaitClosed(10));
        }
        Files.writeString(root.resolve("mariadb/malformed.pb"), "truncated");
        Files.write(root.resolve("mariadb/" + first.id + ".pb"), SnapshotCodec.encode(first));
        StatsService replay = remote(root, password);
        try {
            await(() -> "offline".equals(replay.view(a).status));
            control(control, "start");
            await(() -> "8".equals(replay.view(a).value("kills")));
            assertFalse(Files.exists(root.resolve("mariadb/" + last.id + ".pb")));
            try (var files = Files.list(root.resolve("mariadb-quarantine"))) {
                assertEquals(1, files.count());
            }
            verifyReports(password, last, a);
            Path input = Files.createDirectory(root.resolve("legacy-import"));
            Files.writeString(input.resolve(a + ".yml"), legacy(11));
            migrate(replay);
            await(() -> "19".equals(replay.view(a).value("kills")));
            migrate(replay);
            Files.writeString(input.resolve(a + ".yml"), legacy(999));
            migrate(replay);
            assertTrue(replay.migrationStatus().contains("çelişen UUID 1"));
            assertEquals("19", replay.view(a).value("kills"));
            verifyReports(password, last, a);
            verifySessionAndAbortedRound(password, a);
        } finally {
            replay.close();
            assertTrue(replay.awaitClosed(10));
        }
        verifyRecoveredSessionAndReadRetry(control, password);
    }

    private void verifyRecoveredSessionAndReadRetry(String controlPath, String password) throws Exception {
        Path root = directory.newFolder("recovery").toPath();
        Path journal = Files.createDirectory(root.resolve("mariadb"));
        UUID player = UUID.randomUUID();
        EventSnapshot start = sessionStart("TDM", 3, player);
        EventSnapshot synced = child(start, 2000, "ICE", List.of(row(player, 2, 1)));
        EventSnapshot retried = child(start, 3000, "EMBER", List.of(row(player, 3, 1)));
        EventSnapshot pending = child(start, 4000, "ICE", List.of(row(player, 5, 2)));
        try (MariaStats db = new MariaStats(URL, USER, password)) {
            db.initialize();
            put(db, synced);
            put(db, retried);
        }
        seed(journal, start, ".open");
        seed(journal, retried, ".pb");
        seed(journal, pending, ".pb");
        control(controlPath, "stop");
        StatsService service = remote(root, password);
        try {
            await(() -> "error".equals(service.view(player).status));
            assertTrue(Files.exists(journal.resolve(start.id + ".open")));
            assertFalse(Files.exists(journal.resolve(start.id + ".pb")));
            control(controlPath, "start");
            await(() -> "10".equals(service.view(player).value("kills")));
            MariaDbDataSource source = new MariaDbDataSource(URL);
            source.setUser(USER);
            source.setPassword(password);
            try (Connection connection = source.getConnection();
                 PreparedStatement query = connection.prepareStatement(
                         "SELECT e.status,e.completed_rounds,e.ember_score,e.ice_score,e.winning_team,p.games,p.kills,g.shots "
                         + "FROM pb_sessions e JOIN pb_participant p ON p.event_id=e.id "
                         + "JOIN pb_event_gun g ON g.event_id=e.id AND g.player_uuid=p.player_uuid WHERE e.id=?")) {
                query.setString(1, start.id.toString());
                try (ResultSet result = query.executeQuery()) {
                    assertTrue(result.next());
                    assertEquals("COMPLETED", result.getString(1));
                    assertEquals(3, result.getInt(2));
                    assertEquals(1, result.getInt(3));
                    assertEquals(2, result.getInt(4));
                    assertEquals("ICE", result.getString(5));
                    assertEquals(3, result.getInt(6));
                    assertEquals(10, result.getInt(7));
                    assertEquals(12, result.getInt(8));
                    assertFalse(result.next());
                }
            }

            control(controlPath, "stop");
            await(() -> service.view(player).status.startsWith("offline"));
            EventSnapshot blocked = round(5000, 6000, "TDM", "alpha", null, List.of(row(player, 7, 0)));
            var ticket = service.reserve();
            assertNotNull(ticket);
            ticket.submit(blocked);
            Path file = journal.resolve(blocked.id + ".pb");
            await(() -> Files.isRegularFile(file));
            Files.setPosixFilePermissions(file, Set.of());
            try {
                control(controlPath, "start");
                await(() -> service.view(player).status.startsWith("error"));
                assertTrue(Files.exists(file));
                try (var quarantined = Files.list(root.resolve("mariadb-quarantine"))) {
                    assertEquals(0, quarantined.count());
                }
            } finally {
                if (Files.exists(file)) Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
            }
            await(() -> "17".equals(service.view(player).value("kills")));
            assertFalse(Files.exists(file));
        } finally {
            service.close();
            assertTrue(service.awaitClosed(10));
        }
    }

    private static void verifySessionAndAbortedRound(String password, UUID player) throws Exception {
        UUID id = UUID.randomUUID();
        EventSnapshot session = new EventSnapshot(id, null, "SESSION", "test", "TDM", null, "COMPLETED",
                "ICE", null, 4500, 8000, 3, 1, 2, List.of(row(player, 100, 5)));
        EventSnapshot interrupted = new EventSnapshot(UUID.randomUUID(), id, "ROUND", "test", "TDM", "alpha",
                "ABORTED", null, null, 9000, EventSnapshot.UNKNOWN_END, 0, -1, -1, List.of(row(player, 400, 0)));
        try (MariaStats db = new MariaStats(URL, USER, password)) {
            db.initialize();
            put(db, interrupted);
            put(db, session);
            assertEquals("19", db.read(player).value("kills"));
        }
        MariaDbDataSource source = new MariaDbDataSource(URL);
        source.setUser(USER);
        source.setPassword(password);
        try (Connection c = source.getConnection(); Statement sql = c.createStatement()) {
            try (ResultSet results = sql.executeQuery("SELECT kind,winning_team,winner_uuid FROM pb_latest_event")) {
                assertTrue(results.next());
                assertEquals("SESSION", results.getString(1));
                assertEquals("ICE", results.getString(2));
                assertNull(results.getString(3));
            }
            try (ResultSet results = sql.executeQuery("SELECT kills FROM pb_session_totals")) {
                assertTrue(results.next());
                assertEquals(100, results.getInt(1));
            }
            try (ResultSet results = sql.executeQuery(
                    "SELECT ended_utc,ember_score FROM pb_rounds WHERE status='ABORTED'")) {
                assertTrue(results.next());
                assertNull(results.getString(1));
                assertNull(results.getString(2));
            }
        }
    }

    private static void verifyReports(String password, EventSnapshot last, UUID winner) throws Exception {
        MariaDbDataSource source = new MariaDbDataSource(URL);
        source.setUser(USER);
        source.setPassword(password);
        try (Connection connection = source.getConnection(); Statement queries = connection.createStatement()) {
            try (ResultSet results = queries.executeQuery("SELECT id,winner_uuid,ended_utc FROM pb_latest_event")) {
                assertTrue(results.next());
                assertEquals(last.id.toString(), results.getString(1));
                assertEquals(winner.toString(), results.getString(2));
                assertEquals(LocalDateTime.of(1970, 1, 1, 0, 0, 4), results.getObject(3, LocalDateTime.class));
            }
            try (ResultSet results = queries.executeQuery("SELECT place FROM pb_latest_top3 ORDER BY place")) {
                for (int rank : new int[]{1, 1, 3}) {
                    assertTrue(results.next());
                    assertEquals(rank, results.getInt(1));
                }
                assertFalse(results.next());
            }
            try (var sql = MariaStats.class.getResourceAsStream("/sql/window-leaderboard.sql");
                 PreparedStatement window = connection.prepareStatement(new String(sql.readAllBytes(), StandardCharsets.UTF_8))) {
                window.setObject(1, LocalDateTime.of(1970, 1, 1, 0, 0, 2));
                window.setObject(2, LocalDateTime.of(1970, 1, 1, 0, 0, 4));
                window.setString(3, "TDM");
                window.setString(4, "TDM");
                window.setString(5, "alpha");
                window.setString(6, "alpha");
                try (ResultSet results = window.executeQuery()) {
                    assertTrue(results.next());
                    assertEquals(winner.toString(), results.getString("player_uuid"));
                    assertEquals(2, results.getInt("kills"));
                    assertFalse(results.next());
                }
                window.setNull(3, Types.VARCHAR);
                window.setNull(5, Types.VARCHAR);
                try (ResultSet results = window.executeQuery()) {
                    assertTrue(results.next());
                    assertEquals(2, results.getInt("kills"));
                    assertFalse(results.next());
                }
                window.setString(5, "beta");
                window.setString(6, "beta");
                try (ResultSet results = window.executeQuery()) {
                    assertFalse(results.next());
                }
                window.setObject(2, LocalDateTime.of(1970, 1, 1, 0, 0, 5));
                window.setString(3, "TDM");
                window.setString(4, "TDM");
                window.setNull(5, Types.VARCHAR);
                try (ResultSet results = window.executeQuery()) {
                    assertTrue(results.next());
                    assertEquals(2, results.getInt("kills"));
                    assertFalse(results.next());
                }
            }
        }
    }

    private static void put(MariaStats db, EventSnapshot event) throws Exception {
        db.store(event, SnapshotCodec.hash(SnapshotCodec.encode(event)));
    }

    private static StatsService remote(Path root, String password) {
        return new StatsService(root, URL, USER, password, "disable", Logger.getAnonymousLogger(), 4);
    }

    private static void control(String executable, String action) throws Exception {
        Process process = new ProcessBuilder(executable, action).inheritIO().start();
        assertTrue(process.waitFor(12, TimeUnit.SECONDS));
        assertEquals(0, process.exitValue());
    }
}
