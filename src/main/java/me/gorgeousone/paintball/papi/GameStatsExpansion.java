package me.gorgeousone.paintball.papi;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public class GameStatsExpansion extends PlaceholderExpansion {
    private final String version;
    private final PresentationSnapshots snapshots;

    public GameStatsExpansion(JavaPlugin plugin, PresentationSnapshots snapshots) {
        this.version = plugin.getDescription().getVersion();
        this.snapshots = snapshots;
    }

    @Override public @NotNull String getIdentifier() { return "paintball"; }
    @Override public @NotNull String getAuthor() { return "Gorgeousone, ZurnaCraft"; }
    @Override public @NotNull String getVersion() { return version; }
    @Override public boolean persist() { return true; }

    @Override public @Nullable String onRequest(OfflinePlayer player, @NotNull String key) {
        return snapshots.value(player == null ? null : player.getUniqueId(), key);
    }
}
