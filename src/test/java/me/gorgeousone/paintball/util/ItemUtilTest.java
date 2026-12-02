package me.gorgeousone.paintball.util;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.Assert.*;

public class ItemUtilTest {

	@Rule
	public TemporaryFolder temporaryFolder = new TemporaryFolder();

	@Test
	public void findsSnapshotsByExactUuidAcrossPlayerRenames() throws IOException {
		File folder = temporaryFolder.newFolder();
		UUID id = UUID.randomUUID();
		Files.createFile(folder.toPath().resolve(id + "-other.yml"));
		assertNull(ItemUtil.findBackup(folder, id));
		Path legacy = Files.createFile(folder.toPath().resolve("OldName" + id + ".yml"));
		assertEquals(legacy.toFile(), ItemUtil.findBackup(folder, id));
		Files.createFile(folder.toPath().resolve("NewName" + id + ".yml"));
		assertThrows(IOException.class, () -> ItemUtil.findBackup(folder, id));
	}

	@Test
	public void publishesSnapshotUnderUuid() throws IOException {
		Path folder = temporaryFolder.getRoot().toPath().resolve("inventory");
		UUID id = UUID.randomUUID();
		YamlConfiguration snapshot = new YamlConfiguration();
		snapshot.set("gamemode", "SURVIVAL");
		ItemUtil.writeBackup(folder, id, snapshot);
		File file = ItemUtil.findBackup(folder.toFile(), id);
		assertEquals(id + ".yml", file.getName());
		assertEquals("SURVIVAL", YamlConfiguration.loadConfiguration(file).getString("gamemode"));
	}

	@Test
	public void retainsBackupUntilPlayerSaveReturns() throws IOException {
		Path backup = temporaryFolder.newFile().toPath();
		assertThrows(IllegalStateException.class, () -> ItemUtil.persistRestore(() -> {
			assertTrue(Files.exists(backup));
			throw new IllegalStateException("simulated save failure");
		}, backup));
		assertTrue(Files.exists(backup));
		ItemUtil.persistRestore(() -> assertTrue(Files.exists(backup)), backup);
		assertFalse(Files.exists(backup));
	}

	@Test
	public void restoresArmorAndOffhandAndRejectsInvalidSlots() {
		YamlConfiguration snapshot = new YamlConfiguration();
		ItemStack helmet = new ItemStack(Material.IRON_HELMET);
		ItemStack shield = new ItemStack(Material.SHIELD);
		snapshot.set("items.39", helmet);
		snapshot.set("items.40", shield);
		ItemStack[] contents = ItemUtil.readContents(snapshot, 41);
		assertSame(helmet, contents[39]);
		assertSame(shield, contents[40]);
		assertNull(contents[0]);
		snapshot.set("items.41", shield);
		assertThrows(IllegalArgumentException.class, () -> ItemUtil.readContents(snapshot, 41));
	}

	@Test
	public void choosesExitOnlyInTheSnapshotWorld() {
		World world = world();
		Location origin = new Location(world, 1, 2, 3);
		Location exit = new Location(world, 4, 5, 6);
		Location otherExit = new Location(world(), 4, 5, 6);
		assertSame(exit, ItemUtil.restoreDestination(origin, exit, true));
		assertSame(origin, ItemUtil.restoreDestination(origin, otherExit, true));
		assertNull(ItemUtil.restoreDestination(origin, exit, false));
		assertSame(otherExit, ItemUtil.restoreDestination(null, otherExit, true));
	}

	private static World world() {
		return (World) Proxy.newProxyInstance(World.class.getClassLoader(), new Class<?>[]{World.class},
				(proxy, method, args) -> {
					if (method.getName().equals("equals")) return proxy == args[0];
					throw new AssertionError(method);
				});
	}
}
