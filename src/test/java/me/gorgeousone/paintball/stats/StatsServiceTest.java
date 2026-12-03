package me.gorgeousone.paintball.stats;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.logging.Logger;

import static org.junit.Assert.*;

public class StatsServiceTest {
    @Rule public TemporaryFolder directory = new TemporaryFolder();

    @Test public void reservationsAreBoundedAndShutdownFlushesAcceptedResults() throws Exception {
        Path root = directory.getRoot().toPath();
        UUID player = UUID.randomUUID();
        EventSnapshot round = round(1000, 3000, "tdm", "alpha", player, List.of(row(player, 3, 2)));
        StatsService service = local(root, 2);
        try {
            await(service::canStart);
            var first = service.reserve();
            var second = service.reserve();
            assertNotNull(first);
            assertNotNull(second);
            assertNull(service.reserve());
            second.cancel();
            first.submit(round);
        } finally {
            service.close();
            assertTrue(service.awaitClosed(5));
        }
        assertTrue(Files.isRegularFile(root.resolve("local/" + round.id + ".pb")));
        try (StatsService reopened = local(root, 2)) {
            await(() -> "3".equals(reopened.view(player).value("kills")));
            assertEquals("local", reopened.view(player).status);
        }
    }

    @Test public void rejectedSessionReservationLeavesLastSlotForStandaloneRound() throws Exception {
        Path root = directory.getRoot().toPath();
        StatsService service = local(root, 2);
        try {
            await(service::canStart);
            StatsService.Ticket existing = service.reserve();
            assertNotNull(existing);
            assertNull(service.reserveSession());
            StatsService.Ticket last = service.reserve();
            assertNotNull(last);
            last.cancel();
            existing.cancel();
            StatsService.SessionTickets pair = service.reserveSession();
            assertNotNull(pair);
            assertNull(service.reserve());
            pair.session.cancel();
            pair.firstRound.cancel();
        } finally {
            service.close();
            assertTrue(service.awaitClosed(5));
        }
        try (var files = Files.list(root.resolve("local"))) {
            assertEquals(0, files.count());
        }
    }

    @Test public void reconcilesFinalRoundDuringResultsAndKeepsExistingFinalSnapshot() throws Exception {
        Path root = directory.getRoot().toPath();
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        EventSnapshot start = sessionStart("TDM", 2, a);
        EventSnapshot first = child(start, 2000, "ICE", List.of(row(a, 3, 1)));
        EventSnapshot last = child(start, 4000, null, List.of(row(a, 5, 2), row(b, 2, 0)));
        StatsService before = local(root, 3);
        try {
            await(before::canStart);
            StatsService.SessionTickets pair = before.reserveSession();
            assertNotNull(pair);
            pair.session.checkpointStart(start);
            pair.firstRound.submit(first);
            await(before::canStart);
            before.reserve().submit(last);
        } finally {
            before.close();
            assertTrue(before.awaitClosed(5));
        }
        Path journal = root.resolve("local");
        EventSnapshot otherStart = sessionStart("TDM", 1, a);
        EventSnapshot authoritative = new EventSnapshot(otherStart.id, null, "SESSION", "test", "TDM", null,
                "ABORTED", null, null, 1000, 6000, 0, 0, 0, List.of());
        seed(journal, otherStart, ".open");
        seed(journal, authoritative, ".pb");
        StatsService after = local(root, 3);
        try {
            await(after::canStart);
            EventSnapshot result = load(journal, start.id);
            assertEquals("COMPLETED", result.status);
            assertEquals("ICE", result.winningTeam);
            assertNull(result.winner);
            assertEquals(4000, result.ended);
            assertEquals(2, result.completedRounds);
            assertEquals(0, result.emberScore);
            assertEquals(1, result.iceScore);
            assertEquals(2, result.participants.size());
            var totals = result.participants.stream().filter(p -> p.id.equals(a)).findFirst().orElseThrow();
            assertEquals(8, totals.kills);
            assertEquals(3, totals.deaths);
            assertEquals(2, totals.games);
            assertEquals(8, totals.guns.get("rifle").shots);
            assertEquals(6000, load(journal, otherStart.id).ended);
            assertFalse(Files.exists(journal.resolve(start.id + ".open")));
            await(() -> "8".equals(after.view(a).value("kills")));
        } finally {
            after.close();
            assertTrue(after.awaitClosed(5));
        }
    }

    @Test public void partialAndLegacySessionRecoveryPreserveOnlyKnownResults() throws Exception {
        Path root = directory.getRoot().toPath();
        Path journal = Files.createDirectory(root.resolve("local"));
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        EventSnapshot partial = sessionStart("TDM", 2, a);
        EventSnapshot legacy = sessionStart("TDM", 0, a);
        for (EventSnapshot start : List.of(partial, legacy)) {
            seed(journal, start, ".open");
            seed(journal, child(start, 2000, "EMBER", List.of(row(a, 4, 1))), ".pb");
            EventSnapshot aborted = new EventSnapshot(UUID.randomUUID(), start.id, "ROUND", "test", "TDM",
                    "alpha", "ABORTED", null, null, 3000, 4000, 0, 3, 0, List.of(row(a, 100, 0)));
            seed(journal, aborted, ".pb");
            EventSnapshot interrupted = new EventSnapshot(UUID.randomUUID(), start.id, "ROUND", "test", "TDM",
                    "alpha", "ABORTED", null, null, 4100, EventSnapshot.UNKNOWN_END, 0, -1, -1,
                    List.of(new EventSnapshot.Participant(b, "ICE", false, 0, 0, 0, 0, 0, Map.of())));
            seed(journal, interrupted, ".open");
        }
        try (StatsService service = local(root, 2)) {
            await(service::canStart);
            for (EventSnapshot start : List.of(partial, legacy)) {
                EventSnapshot result = load(journal, start.id);
                assertEquals("ABORTED", result.status);
                assertNull(result.winningTeam);
                assertNull(result.winner);
                assertEquals(EventSnapshot.UNKNOWN_END, result.ended);
                assertEquals(1, result.completedRounds);
                assertEquals(1, result.emberScore);
                assertEquals(2, result.participants.size());
                assertEquals(4, result.participants.stream().mapToInt(p -> p.kills).sum());
            }
        }
    }

    @Test public void recoveredDmWinnerUsesCumulativeKillsAndDeathsAndPreservesTies() throws Exception {
        Path root = directory.getRoot().toPath();
        Path journal = Files.createDirectory(root.resolve("local"));
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        EventSnapshot decisive = sessionStart("DM", 2, a);
        EventSnapshot tied = sessionStart("DM", 1, a);
        seed(journal, decisive, ".open");
        seed(journal, tied, ".open");
        seed(journal, child(decisive, 2000, null, List.of(row(a, 2, 0), row(b, 5, 2))), ".pb");
        seed(journal, child(decisive, 3000, null, List.of(row(a, 3, 1), row(b, 0, 0))), ".pb");
        seed(journal, child(tied, 2000, null, List.of(row(a, 4, 1), row(b, 4, 1))), ".pb");
        try (StatsService service = local(root, 2)) {
            await(service::canStart);
            assertEquals(a, load(journal, decisive.id).winner);
            assertEquals("COMPLETED", load(journal, tied.id).status);
            assertNull(load(journal, tied.id).winner);
        }
    }

    @Test public void localReadIoFailureLeavesJournalEntryInPlaceForRetry() throws Exception {
        Path root = directory.getRoot().toPath();
        Path journal = Files.createDirectory(root.resolve("local"));
        UUID player = UUID.randomUUID();
        EventSnapshot event = round(1000, 2000, "TDM", "alpha", player, List.of(row(player, 7, 1)));
        Path staged = root.resolve("valid-record");
        StatsService.publish(staged, SnapshotCodec.encode(event));
        Path entry = Files.createDirectory(journal.resolve(event.id + ".pb"));
        StatsService service = local(root, 2);
        try {
            await(() -> "error".equals(service.view(player).status));
            assertTrue(Files.isDirectory(entry));
            Files.delete(entry);
            Files.move(staged, entry);
            await(service::canStart);
            await(() -> "7".equals(service.view(player).value("kills")));
            try (var files = Files.list(root.resolve("local-quarantine"))) {
                assertEquals(0, files.count());
            }
        } finally {
            service.close();
            assertTrue(service.awaitClosed(5));
        }
    }

    static EventSnapshot sessionStart(String mode, int target, UUID player) {
        return new EventSnapshot(UUID.randomUUID(), null, "SESSION", "test", mode, null, "ABORTED", null, null,
                1000, EventSnapshot.UNKNOWN_END, -1, -1, -1,
                List.of(new EventSnapshot.Participant(player, null, false, 0, 0, 0, 0, 0, Map.of())), target);
    }

    static EventSnapshot child(EventSnapshot session, long end, String team, List<EventSnapshot.Participant> rows) {
        return new EventSnapshot(UUID.randomUUID(), session.id, "ROUND", session.lobby, session.mode, "alpha",
                "COMPLETED", team, null, end - 500, end, 1, 0, 0, rows);
    }

    static void seed(Path journal, EventSnapshot event, String suffix) throws Exception {
        StatsService.publish(journal.resolve(event.id + suffix), SnapshotCodec.encode(event));
    }

    private static EventSnapshot load(Path journal, UUID event) throws Exception {
        return SnapshotCodec.decode(Files.readAllBytes(journal.resolve(event + ".pb")));
    }

    @Test public void recoversStartedRoundAsAbortedWithUnknownEnd() throws Exception {
        Path root = directory.getRoot().toPath();
        UUID player = UUID.randomUUID(), event = UUID.randomUUID();
        EventSnapshot start = new EventSnapshot(event, null, "ROUND", "test", "TDM", "alpha",
                "ABORTED", null, null, 1000, EventSnapshot.UNKNOWN_END, 0, -1, -1,
                List.of(new EventSnapshot.Participant(player, "EMBER", false, 0, 0, 0, 0, 0, Map.of())));
        StatsService before = local(root, 2);
        try {
            await(before::canStart);
            before.reserve().checkpointStart(start);
        } finally {
            before.close();
            assertTrue(before.awaitClosed(5));
        }
        assertTrue(Files.exists(root.resolve("local/" + event + ".open")));
        StatsService after = local(root, 2);
        try {
            await(after::canStart);
            assertFalse(Files.exists(root.resolve("local/" + event + ".open")));
            EventSnapshot recovered = SnapshotCodec.decode(Files.readAllBytes(root.resolve("local/" + event + ".pb")));
            assertEquals("ABORTED", recovered.status);
            assertEquals(EventSnapshot.UNKNOWN_END, recovered.ended);
            assertEquals(player, recovered.participants.get(0).id);
            await(() -> "0".equals(after.view(player).value("games_played")));
        } finally {
            after.close();
            assertTrue(after.awaitClosed(5));
        }
    }

    @Test public void journalWriteFailureKeepsResultAndBlocksNewRoundsUntilRetry() throws Exception {
        Path root = directory.getRoot().toPath();
        StatsService service = local(root, 2);
        try {
            await(service::canStart);
            UUID player = UUID.randomUUID();
            EventSnapshot event = round(1000, 2000, "TDM", "alpha", player, List.of(row(player, 3, 2)));
            Path blocker = Files.createDirectory(root.resolve("local/" + event.id + ".pb.part"));
            service.reserve().submit(event);
            await(() -> service.view(player).status.startsWith("error"));
            assertNull(service.reserve());
            Files.delete(blocker);
            await(service::canStart);
            await(() -> "3".equals(service.view(player).value("kills")));
        } finally {
            service.close();
            assertTrue(service.awaitClosed(5));
        }
    }

    @Test public void malformedLocalJournalIsQuarantined() throws Exception {
        Path root = directory.getRoot().toPath();
        Path journal = Files.createDirectory(root.resolve("local"));
        Files.writeString(journal.resolve("broken.pb"), "bad file");
        try (StatsService service = local(root, 2)) {
            UUID player = UUID.randomUUID();
            await(() -> service.view(player).hasValues());
            try (var files = Files.list(root.resolve("local-quarantine"))) {
                assertEquals(1, files.count());
            }
        }
    }

    @Test public void explicitMigrationBacksUpAndRejectsConflictingOrInvalidCopies() throws Exception {
        Path root = directory.getRoot().toPath();
        Path input = Files.createDirectory(root.resolve("legacy-import"));
        UUID player = UUID.randomUUID(), conflict = UUID.randomUUID(), malformed = UUID.randomUUID();
        Files.writeString(input.resolve(player + ".yml"), legacy(7));
        Files.writeString(input.resolve("OldName" + player + ".yml"), legacy(7));
        Files.writeString(input.resolve(conflict + ".yml"), legacy(3));
        Files.writeString(input.resolve("NewName" + conflict + ".yml"), legacy(4));
        Files.writeString(input.resolve(malformed + ".yml"), legacy(9) + "kills: 1000\n");
        try (StatsService service = local(root, 2)) {
            await(() -> "0".equals(service.view(player).value("kills")));
            migrate(service);
            await(() -> "7".equals(service.view(player).value("kills")));
            await(() -> "0".equals(service.view(conflict).value("kills")));
            await(() -> "0".equals(service.view(malformed).value("kills")));
            assertTrue(service.migrationStatus().contains("çelişen UUID 1, geçersiz dosya 1"));
            migrate(service);
            assertEquals("7", service.view(player).value("kills"));
            Files.delete(input.resolve("OldName" + player + ".yml"));
            Files.writeString(input.resolve(player + ".yml"), legacy(77));
            migrate(service);
            assertTrue(service.migrationStatus().contains("çelişen UUID 2"));
            assertEquals("7", service.view(player).value("kills"));
            try (var files = Files.list(root.resolve("legacy-backup"))) {
                assertEquals(5, files.count());
            }
            assertTrue(Files.exists(input.resolve(player + ".yml")));
        }
    }

    @Test public void codecRejectsCorruptAndTruncatedSnapshots() throws Exception {
        UUID id = UUID.randomUUID();
        EventSnapshot event = round(1000, 2000, "dm", "alpha", id, List.of(row(id, 2, 1)));
        byte[] bytes = SnapshotCodec.encode(event);
        assertEquals(event.id, SnapshotCodec.decode(bytes).id);
        assertThrows(java.io.IOException.class, () -> SnapshotCodec.decode(java.util.Arrays.copyOf(bytes, bytes.length - 1)));
        bytes[10] ^= 5;
        assertThrows(java.io.IOException.class, () -> SnapshotCodec.decode(bytes));
    }

    static String legacy(int kills) {
        return "games-played: 2\ngames-won: 1\nkills: " + kills + "\ndeaths: 2\n";
    }

    static void migrate(StatsService service) throws Exception {
        assertTrue(service.requestMigration());
        await(() -> service.migrationStatus().contains("tamamlandı"));
    }

    static StatsService local(Path root, int capacity) {
        return new StatsService(root, null, null, null, "verify-full", Logger.getAnonymousLogger(), capacity);
    }

    static EventSnapshot round(long start, long end, String mode, String arena, UUID winner,
                               List<EventSnapshot.Participant> rows) {
        return new EventSnapshot(UUID.randomUUID(), null, "ROUND", "test", mode, arena, "COMPLETED",
                null, winner, start, end, 1, 0, 0, rows);
    }

    static EventSnapshot.Participant row(UUID id, int kills, int deaths) {
        return new EventSnapshot.Participant(id, "EMBER", false, 1, 0, kills, deaths, 0,
                Map.of("rifle", new EventSnapshot.Gun(1, 4, 2)));
    }

    static void await(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + 15_000_000_000L;
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) Thread.sleep(25);
        assertTrue("Timed out waiting for stats worker", condition.getAsBoolean());
    }
}
