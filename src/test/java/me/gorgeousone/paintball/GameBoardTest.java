package me.gorgeousone.paintball;

import org.bukkit.ChatColor;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;
import org.junit.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

public class GameBoardTest {

	@Test
	public void restoresTheScoreboardReplacedOnFirstAttach() {
		Fixture fixture = new Fixture();
		fixture.gameBoard.addPlayer(fixture.player);
		fixture.gameBoard.addPlayer(fixture.player);
		assertSame(fixture.matchBoard, fixture.currentBoard);

		fixture.gameBoard.removePlayer(fixture.player);
		assertSame(fixture.previousBoard, fixture.currentBoard);
	}

	@Test
	public void leavesAnExternalScoreboardInstalledDuringTheMatchIntact() {
		Fixture fixture = new Fixture();
		fixture.gameBoard.addPlayer(fixture.player);
		Scoreboard replacement = fake(Scoreboard.class, null);
		fixture.currentBoard = replacement;

		fixture.gameBoard.removePlayer(fixture.player);
		assertSame(replacement, fixture.currentBoard);
	}

	@Test
	public void repeatedAttachDoesNotReclaimAnExternalScoreboard() {
		Fixture fixture = new Fixture();
		fixture.gameBoard.addPlayer(fixture.player);
		Scoreboard replacement = fake(Scoreboard.class, null);
		fixture.currentBoard = replacement;

		fixture.gameBoard.addPlayer(fixture.player);
		assertSame(replacement, fixture.currentBoard);
	}

	@Test
	public void removesTheDepartedPlayersTeamEntry() {
		Fixture fixture = new Fixture();
		fixture.gameBoard.addPlayer(fixture.player);
		Team team = fixture.gameBoard.createTeam("red", ChatColor.RED);
		team.addEntry(fixture.player.getName());
		assertEquals(ChatColor.RED, fixture.teamColor);

		fixture.gameBoard.removePlayer(fixture.player);
		assertNull(fixture.teamEntry);
	}

	@Test
	public void leavesTheListNameUnderExternalControl() {
		Fixture fixture = new Fixture();
		fixture.gameBoard.addPlayer(fixture.player);
		String initialListName = "[VIP] Tester";
		assertEquals(initialListName, fixture.player.getPlayerListName());
		fixture.listName = "[Admin] Tester";

		fixture.gameBoard.removePlayer(fixture.player);
		assertEquals("[Admin] Tester", fixture.player.getPlayerListName());
	}

	@Test
	public void removingAnUntrackedPlayerDoesNotChangeTheirScoreboard() {
		Fixture fixture = new Fixture();
		fixture.gameBoard.removePlayer(fixture.player);
		assertSame(fixture.previousBoard, fixture.currentBoard);
	}

	@Test
	public void externalSidebarStillReceivesPaintballTeamsDuringTeamRounds() {
		boolean original = ConfigSettings.BUKKIT_SIDEBAR;
		try {
			ConfigSettings.BUKKIT_SIDEBAR = false;
			Fixture fixture = new Fixture();
			fixture.gameBoard.addPlayer(fixture.player);
			assertSame(fixture.previousBoard, fixture.currentBoard);

			GameBoard teamBoard = new GameBoard(fixture.matchBoard, 0, true);
			assertFalse(fixture.sidebarDisplayed);
			teamBoard.addPlayer(fixture.player);
			assertSame(fixture.matchBoard, fixture.currentBoard);
			teamBoard.removePlayer(fixture.player);
			assertSame(fixture.previousBoard, fixture.currentBoard);
		} finally {
			ConfigSettings.BUKKIT_SIDEBAR = original;
		}
	}

	private static final class Fixture {
		private final Scoreboard previousBoard = fake(Scoreboard.class, null);
		private Scoreboard currentBoard = previousBoard;
		private String listName = "[VIP] Tester";
		private ChatColor teamColor;
		private String teamEntry;
		private boolean sidebarDisplayed;
		private final Team team = fake(Team.class, (proxy, method, args) -> {
			switch (method.getName()) {
				case "setColor": teamColor = (ChatColor) args[0]; return null;
				case "addEntry": teamEntry = (String) args[0]; return null;
				case "removeEntry":
					assertEquals(teamEntry, args[0]);
					teamEntry = null;
					return true;
				default: throw new AssertionError(method);
			}
		});
		private final Scoreboard matchBoard = fake(Scoreboard.class, (proxy, method, args) -> {
			switch (method.getName()) {
				case "registerNewObjective": return fake(Objective.class, (p, m, a) -> {
					if (m.getName().equals("setDisplaySlot")) sidebarDisplayed = true;
					return null;
				});
				case "registerNewTeam": return team;
				case "getEntryTeam": return args[0].equals(teamEntry) ? team : null;
				default: throw new AssertionError(method);
			}
		});
		private final GameBoard gameBoard = new GameBoard(matchBoard, 0);
		private final UUID playerId = UUID.randomUUID();
		private final Player player = fake(Player.class, (proxy, method, args) -> {
			switch (method.getName()) {
				case "getUniqueId": return playerId;
				case "getName": return "Tester";
				case "getScoreboard": return currentBoard;
				case "setScoreboard": currentBoard = (Scoreboard) args[0]; return null;
				case "getPlayerListName": return listName;
				default: throw new AssertionError(method);
			}
		});
	}

	private static <T> T fake(Class<T> type, InvocationHandler handler) {
		return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler != null ? handler :
				(proxy, method, args) -> { throw new AssertionError(method); }));
	}
}
