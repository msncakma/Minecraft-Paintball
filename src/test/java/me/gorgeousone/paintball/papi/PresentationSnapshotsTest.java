package me.gorgeousone.paintball.papi;

import me.gorgeousone.paintball.game.PbLobbyHandler;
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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.mockito.Mockito.*;

public class PresentationSnapshotsTest {
    @Rule public TemporaryFolder directory = new TemporaryFolder();

    @Test public void asyncLookupsUseOnlyPublishedSnapshotAndNeverCallBukkitOrReadDisk() throws Exception {
        JavaPlugin plugin = mock(JavaPlugin.class);
        Server server = mock(Server.class);
        Player player = mock(Player.class);
        PbLobbyHandler lobbies = mock(PbLobbyHandler.class);
        UUID id = UUID.randomUUID();
        when(plugin.getServer()).thenReturn(server);
        when(plugin.getDataFolder()).thenReturn(directory.getRoot());
        when(server.getOnlinePlayers()).thenAnswer(call -> List.of(player));
        when(player.getUniqueId()).thenReturn(id);
        var yaml = directory.newFolder("player_stats").toPath().resolve(id + ".yml");
        Files.writeString(yaml, "kills: 7\ngun-stats:\n  rifle:\n    bullet-hits: 3\n");
        PresentationSnapshots snapshots = new PresentationSnapshots(plugin, lobbies);
        snapshots.refresh();
        clearInvocations(plugin, server, player, lobbies);
        Files.writeString(yaml, "kills: 8\n");

        assertEquals("7", CompletableFuture.supplyAsync(() -> snapshots.value(id, "kills")).get());
        assertEquals("3", snapshots.value(id, "rifle_bullet_hits"));
        assertNull(snapshots.value(null, "active"));
        verifyNoInteractions(plugin, server, player, lobbies);

        when(plugin.getDescription()).thenReturn(new PluginDescriptionFile("Paintball", "test", "example.Paintball"));
        GameStatsExpansion expansion = new GameStatsExpansion(plugin, snapshots);
        OfflinePlayer offlineView = mock(OfflinePlayer.class);
        when(offlineView.getUniqueId()).thenReturn(id);
        assertEquals("7", CompletableFuture.supplyAsync(() -> expansion.onRequest(offlineView, "kills")).get());

        verify(offlineView).getUniqueId();
        verifyNoMoreInteractions(offlineView);

        snapshots.refreshStats(id);
        snapshots.refresh();
        assertEquals("8", snapshots.value(id, "kills"));
        snapshots.clear();
        assertNull(snapshots.value(id, "kills"));
    }
}
