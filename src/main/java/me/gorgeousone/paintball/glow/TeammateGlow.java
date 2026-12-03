package me.gorgeousone.paintball.glow;

import me.gorgeousone.paintball.game.PbLobbyHandler;
import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.lang.reflect.InvocationTargetException;
import java.util.logging.Level;

/** Optional integration entry point. The base plugin links only to this class. */
public final class TeammateGlow {
    public static Runnable enable(JavaPlugin plugin, PbLobbyHandler lobbies) {
        if (!plugin.getConfig().getBoolean("presentation.teammate-glow")) return () -> {};

        Plugin protocol = plugin.getServer().getPluginManager().getPlugin("ProtocolLib");
        if (protocol == null || !protocol.isEnabled() || !protocol.getDescription().getVersion().equals("5.4.0")) {
            plugin.getLogger().warning("Takım arkadaşı parlaması için etkin ProtocolLib 5.4.0 gerekiyor.");
            return () -> {};
        }
        if (!Bukkit.getBukkitVersion().startsWith("1.20.4-")) {
            plugin.getLogger().warning("Takım arkadaşı parlaması için hedef sunucu Paper 1.20.4.");
            return () -> {};
        }
        try {
            // Resolve Paper's tracking method only here so the base Spigot API stays unchanged.
            Class<?> adapter = Class.forName("me.gorgeousone.paintball.glow.ProtocolLibGlow");
            return (Runnable) adapter.getConstructor(JavaPlugin.class, PbLobbyHandler.class, java.lang.reflect.Method.class)
                    .newInstance(plugin, lobbies, Entity.class.getMethod("getTrackedBy"));
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof Error && !(e.getCause() instanceof LinkageError)) {
                throw (Error) e.getCause();
            }
            plugin.getLogger().log(Level.WARNING, "Takım arkadaşı parlaması başlatılamadı.", e.getCause());
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            plugin.getLogger().log(Level.WARNING, "Takım arkadaşı parlaması başlatılamadı.", e);
        }
        return () -> {};
    }

    private TeammateGlow() {}
}
