package me.gorgeousone.paintball.game;

import me.gorgeousone.paintball.ConfigSettings;
import org.bukkit.configuration.ConfigurationSection;

import java.util.Locale;

/** Immutable limits shared by automatic starts, manual starts and sessions. */
public final class RoundRules {
	private final Mode mode;
	private final int teamSize;
	private final int capacity;
	private final int scoreLimit;
	private final int seconds;
	private final int respawnSeconds;
	private final int protectionSeconds;

	public Mode mode() { return mode; }

	public int teamSize() { return teamSize; }

	public int capacity() { return capacity; }

	public int scoreLimit() { return scoreLimit; }

	public int seconds() { return seconds; }

	public int respawnSeconds() { return respawnSeconds; }

	public int protectionSeconds() { return protectionSeconds; }

	public enum Mode { ELIMINATION, TDM, DM }

	public RoundRules(Mode mode, int teamSize, int capacity, int scoreLimit, int seconds, int respawnSeconds, int protectionSeconds) {
		if (mode == null || capacity < 2 || capacity > 128 || teamSize < 0 || teamSize > capacity / 2
				|| (mode == Mode.DM && teamSize != 0) || scoreLimit < 1 || scoreLimit > 1000
				|| seconds < 1 || seconds > 3600 || respawnSeconds < 1 || respawnSeconds > 30
				|| protectionSeconds < 0 || protectionSeconds > 10) {
			throw new IllegalArgumentException("Geçersiz Paintball mod, kadro veya tur sınırı.");
		}
		this.mode = mode;
		this.teamSize = teamSize;
		this.capacity = capacity;
		this.scoreLimit = scoreLimit;
		this.seconds = seconds;
		this.respawnSeconds = respawnSeconds;
		this.protectionSeconds = protectionSeconds;
	}

	public static RoundRules defaults() {
		return new RoundRules(Mode.ELIMINATION, 0, Math.max(2, Math.min(128, ConfigSettings.MAX_PLAYERS)),
				25, 300, 3, 2);
	}

	public boolean freeForAll() {
		return mode == Mode.DM;
	}

	public boolean respawns() {
		return mode != Mode.ELIMINATION;
	}

	public int rosterLimit() {
		return teamSize == 0 ? capacity : teamSize * 2;
	}

	public boolean acceptsRoster(int count) {
		int minimum = teamSize > 0 ? rosterLimit() : Math.max(2, Math.min(ConfigSettings.MIN_PLAYERS, capacity));
		return count >= minimum && count <= rosterLimit();
	}

	static RoundRules read(ConfigurationSection section) {
		return new RoundRules(Mode.valueOf(section.getString("mode", "ELIMINATION").toUpperCase(Locale.ROOT)),
				section.getInt("team-size", 0), section.getInt("capacity", defaults().capacity()),
				section.getInt("score-limit", 25), section.getInt("seconds", 300),
				section.getInt("respawn-seconds", 3), section.getInt("protection-seconds", 2));
	}

	void write(ConfigurationSection section) {
		section.set("mode", mode.name());
		section.set("team-size", teamSize);
		section.set("capacity", capacity);
		section.set("score-limit", scoreLimit);
		section.set("seconds", seconds);
		section.set("respawn-seconds", respawnSeconds);
		section.set("protection-seconds", protectionSeconds);
	}
}
