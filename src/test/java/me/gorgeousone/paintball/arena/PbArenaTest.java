package me.gorgeousone.paintball.arena;

import me.gorgeousone.paintball.Message;
import me.gorgeousone.paintball.command.arena.ArenaResetCommand;
import me.gorgeousone.paintball.util.ConfigUtil;
import me.gorgeousone.paintball.util.SchemUtil;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.Location;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.mockito.MockedStatic;

import java.io.File;
import java.util.logging.Logger;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class PbArenaTest {

	@Rule public TemporaryFolder directory = new TemporaryFolder();

	@Test
	public void failedRoundPasteStaysReservedUntilAdministrativeResetSucceeds() {
		File schematic = new File(directory.getRoot(), "test.schem");
		JavaPlugin plugin = mock(JavaPlugin.class);
		when(plugin.getDataFolder()).thenReturn(directory.getRoot());
		when(plugin.getLogger()).thenReturn(Logger.getLogger("arena-test"));
		PbArena arena = new PbArena("test", schematic, new Location(null, 0, 0, 0), plugin, null);
		AtomicInteger pastes = new AtomicInteger();
		AtomicReference<PbArena> currentArena = new AtomicReference<>(arena);
		try (MockedStatic<SchemUtil> schematics = mockStatic(SchemUtil.class)) {
			schematics.when(() -> SchemUtil.pasteSchem(schematic, arena.getSchemPos())).thenAnswer(call -> {
				assertFalse("arena must be unavailable while pasting", currentArena.get().isIdle());
				if (pastes.incrementAndGet() == 1) throw new IllegalArgumentException("failed paste");
				return null;
			});
			arena.reserve();
			assertThrows(IllegalArgumentException.class, arena::resetSchem);
			assertThrows(IllegalArgumentException.class, arena::resetSchemAfterRound);
			assertFalse(arena.isIdle());
			assertThrows(IllegalArgumentException.class, arena::reserve);
			YamlConfiguration saved = new YamlConfiguration();
			var arenas = saved.createSection("arenas");
			var entry = arenas.createSection("test");
			entry.set("schematic", "test.schem");
			entry.set("position", "position");
			entry.createSection("spawns");
			try (MockedStatic<ConfigUtil> config = mockStatic(ConfigUtil.class)) {
				config.when(() -> ConfigUtil.loadConfig("arenas", plugin)).thenReturn(saved);
				config.when(() -> ConfigUtil.blockPosFromYmlString("position")).thenReturn(arena.getSchemPos());
				config.when(() -> ConfigUtil.blockPosToYmlString(any())).thenReturn("position");
				config.when(() -> ConfigUtil.assertKeyExists(any(), anyString())).thenCallRealMethod();
				PbArenaHandler handler = new PbArenaHandler(plugin);
				handler.loadArenas(directory.getRoot().getPath(), plugin.getLogger());
				PbArena reloaded = handler.getArena("test");
				assertNotNull(reloaded);
				assertFalse(reloaded.isIdle());
				currentArena.set(reloaded);
				CommandSender admin = mock(CommandSender.class);
				Message previous = Message.ARENA_RESET;
				try {
					Message.ARENA_RESET = new Message("reset");
					new ArenaResetCommand(handler).onCommand(admin, new String[]{"test"});
					verify(admin).sendMessage("reset");
				} finally {
					Message.ARENA_RESET = previous;
				}
				assertTrue(reloaded.isIdle());
				reloaded.resetSchemAfterRound();
				assertEquals(2, pastes.get());
			}
		}
	}
}
