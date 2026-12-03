package me.gorgeousone.paintball.papi;

import me.gorgeousone.paintball.game.PbLobbyHandler;
import me.gorgeousone.paintball.stats.StatsService;
import org.bukkit.OfflinePlayer;
import org.bukkit.Server;
import org.bukkit.plugin.PluginDescriptionFile;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.logging.Logger;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class PresentationSnapshotsTest {
    @Rule public TemporaryFolder directory = new TemporaryFolder();

    @Test public void asyncLookupsUseSharedUuidCacheWithoutBukkitOrYamlOnRequest() throws Exception {
        JavaPlugin plugin = mock(JavaPlugin.class);
        Server server = mock(Server.class);
        Player player = mock(Player.class);
        PbLobbyHandler lobbies = mock(PbLobbyHandler.class);
        UUID id = UUID.randomUUID();
        when(plugin.getServer()).thenReturn(server);
        when(server.getOnlinePlayers()).thenAnswer(call -> List.of(player));
        when(player.getUniqueId()).thenReturn(id);
        when(plugin.getDescription()).thenReturn(new PluginDescriptionFile("Paintball", "test", "example.Paintball"));
        var input = directory.newFolder("legacy-import").toPath();
        var yaml = input.resolve(id + ".yml");
        Files.writeString(yaml, "games-played: 2\ngames-won: 1\nkills: 7\ndeaths: 2\ngun-stats:\n  rifle:\n    bullet-hits: 3\n");
        try (StatsService stats = new StatsService(input.getParent(), null, null, null, Logger.getAnonymousLogger())) {
            assertTrue(stats.requestMigration());
            await(() -> stats.migrationStatus().contains("tamamlandı"));
            PresentationSnapshots snapshots = new PresentationSnapshots(plugin, lobbies, stats);
            snapshots.refresh();
            GameStatsExpansion expansion = new GameStatsExpansion(plugin, snapshots);
            await(() -> "7".equals(snapshots.value(id, "kills")));
            clearInvocations(plugin, server, player, lobbies);
            Files.writeString(yaml, "kills: 8\n");

            assertEquals("7", CompletableFuture.supplyAsync(() -> snapshots.value(id, "kills")).get());
            assertEquals("3", snapshots.value(id, "rifle_bullet_hits"));
            assertEquals("false", snapshots.value(id, "round_active"));
            assertEquals("", snapshots.value(id, "round_score"));
            assertEquals("", snapshots.value(id, "round_top_1"));
            assertEquals("", snapshots.value(id, "chat_context"));
            assertEquals("local", snapshots.value(id, "stats_status"));
            assertNull(snapshots.value(null, "active"));
            verifyNoInteractions(plugin, server, player, lobbies);

            OfflinePlayer offlineView = mock(OfflinePlayer.class);
            when(offlineView.getUniqueId()).thenReturn(id);
            assertEquals("7", CompletableFuture.supplyAsync(() -> expansion.onRequest(offlineView, "kills")).get());
            verify(offlineView).getUniqueId();
            verifyNoMoreInteractions(offlineView);
            snapshots.clear();
            assertNull(snapshots.value(id, "kills"));
        }
    }

    private static void await(BooleanSupplier check) throws InterruptedException {
        long end = System.nanoTime() + 5_000_000_000L;
        while (!check.getAsBoolean() && System.nanoTime() < end) Thread.sleep(20);
        assertTrue(check.getAsBoolean());
    }
}
