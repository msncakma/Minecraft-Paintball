package me.gorgeousone.paintball.game;

import org.bukkit.Bukkit;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.entity.Player;

import java.util.Locale;
import java.util.UUID;

/** Main-thread display for the active timer owned by a lobby and its game. */
final class TimerBossBar {
	private BossBar bar;
	private boolean active;

	void show(String phase, int seconds, int totalSeconds) {
		int remaining = Math.max(0, seconds);
		String title = String.format(Locale.ROOT, "%s · %02d:%02d", phase, remaining / 60, remaining % 60);
		if (bar == null) bar = Bukkit.createBossBar(title, BarColor.BLUE, BarStyle.SOLID);
		bar.setTitle(title);
		bar.setProgress(totalSeconds <= 0 ? 0 : Math.min(1.0, (double) remaining / totalSeconds));
		active = true;
	}

	void add(Player player) {
		if (active && !bar.getPlayers().contains(player)) bar.addPlayer(player);
	}

	void remove(UUID playerId) {
		if (!active) return;
		for (Player viewer : bar.getPlayers()) {
			if (viewer.getUniqueId().equals(playerId)) {
				bar.removePlayer(viewer);
				return;
			}
		}
	}

	void clear() {
		if (!active) return;
		active = false;
		bar.removeAll();
	}
}
