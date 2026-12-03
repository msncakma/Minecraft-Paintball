package me.gorgeousone.paintball;

import me.gorgeousone.paintball.util.StringUtil;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Score;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.UUID;

/**
 * Class to create a scoreboard with a title and indexed lines.
 */
public class GameBoard {
	
	private final Scoreboard board;
	private final Objective objective;
	private final boolean ownsTeams;
	private final Map<Integer, String> lines;
	private final Map<UUID, Scoreboard> previousBoards = new HashMap<>();
	
	public GameBoard(int size) {
		this(size, false);
	}

	public GameBoard(int size, boolean ownsTeams) {
		this(Bukkit.getScoreboardManager().getNewScoreboard(), size, ownsTeams);
	}

	GameBoard(Scoreboard board, int size) {
		this(board, size, false);
	}

	GameBoard(Scoreboard board, int size, boolean ownsTeams) {
		this.board = board;
		this.ownsTeams = ownsTeams;
		this.objective = board.registerNewObjective("paintball", "dummy");
		if (ConfigSettings.BUKKIT_SIDEBAR) this.objective.setDisplaySlot(DisplaySlot.SIDEBAR);
		this.lines = new HashMap<>();
		
		for (int lineIdx = 1; lineIdx <= size; ++lineIdx) {
			String blank = StringUtil.pad(lineIdx);
			Score line = objective.getScore(blank);
			line.setScore(lineIdx);
			lines.put(lineIdx, blank);
		}
	}
	
	public void setTitle(String text) {
		objective.setDisplayName(text);
	}
	
	public void addPlayer(Player player) {
		if ((ConfigSettings.BUKKIT_SIDEBAR || ownsTeams) && previousBoards.putIfAbsent(player.getUniqueId(), player.getScoreboard()) == null) {
			player.setScoreboard(board);
		}
	}
	
	public void removePlayer(Player player) {
		Scoreboard previous = previousBoards.remove(player.getUniqueId());
		if (previous == null) {
			return;
		}
		try {
			Team team = board.getEntryTeam(player.getName());
			if (team != null) team.removeEntry(player.getName());
		} finally {
			if (player.getScoreboard() == board) player.setScoreboard(previous);
		}
	}

	public void clearPlayers() {
		RuntimeException failure = null;
		for (UUID id : new HashSet<>(previousBoards.keySet())) {
			try {
				Player player = Bukkit.getPlayer(id);
				if (player != null) removePlayer(player);
			} catch (RuntimeException e) {
				if (failure == null) failure = new IllegalStateException("Could not restore all Paintball scoreboards.");
				failure.addSuppressed(e);
			}
		}
		previousBoards.clear();
		if (failure != null) throw failure;
	}

	public Team createTeam(String name, ChatColor chatColor) {
		Team team = board.registerNewTeam(name);
		// Vanilla TAB falls back to team formatting. Leave explicit list names to their owner.
		team.setColor(chatColor);
		return team;
	}
	
	public void setLine(int lineIdx, String text) {
		if (lineIdx < 1 || lineIdx > lines.size()) {
			throw new IllegalArgumentException("Line index must be between 0 and " + lines.size());
		}
		String oldText = lines.get(lineIdx);
		board.resetScores(oldText);
		Score line = objective.getScore(text);
		line.setScore(lineIdx);
		lines.put(lineIdx, text);
	}
}
