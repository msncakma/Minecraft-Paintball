package me.gorgeousone.paintball.glow;

import org.bukkit.Server;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.Test;

import java.util.logging.Logger;

import static org.mockito.Mockito.*;

public class TeammateGlowTest {
    @Test
    public void disabledConfigDoesNotLookUpProtocolLib() {
        JavaPlugin plugin = mock(JavaPlugin.class);
        when(plugin.getConfig()).thenReturn(new YamlConfiguration());
        TeammateGlow.enable(plugin, null).run();
        verify(plugin, never()).getServer();
    }

    @Test
    public void missingDependencyLeavesAnInertShutdownHookAndLogsTheRequirement() {
        JavaPlugin plugin = mock(JavaPlugin.class);
        Server server = mock(Server.class);
        PluginManager manager = mock(PluginManager.class);
        Logger logger = mock(Logger.class);
        YamlConfiguration config = new YamlConfiguration();
        config.set("presentation.teammate-glow", true);
        when(plugin.getServer()).thenReturn(server);
        when(plugin.getConfig()).thenReturn(config);
        when(plugin.getLogger()).thenReturn(logger);
        when(server.getPluginManager()).thenReturn(manager);

        TeammateGlow.enable(plugin, null).run();

        verify(manager).getPlugin("ProtocolLib");
        verify(logger).warning("Takım arkadaşı parlaması için etkin ProtocolLib 5.4.0 gerekiyor.");
    }
}
