package me.gorgeousone.paintball.game;

/** Limits for an explicitly started session. */
public final class SessionSettings {
	private final int rounds;
	private final int intermissionSeconds;
	private final TeamQueue.Policy teamPolicy;

	public int rounds() { return rounds; }

	public int intermissionSeconds() { return intermissionSeconds; }

	public TeamQueue.Policy teamPolicy() { return teamPolicy; }

	public static final SessionSettings DEFAULT = new SessionSettings(3, 10, TeamQueue.Policy.PRESERVE);

	public SessionSettings(int rounds, int intermissionSeconds, TeamQueue.Policy teamPolicy) {
		if (rounds < 1 || rounds > 50 || intermissionSeconds < 0 || intermissionSeconds > 300
				|| teamPolicy == null) {
			throw new IllegalArgumentException("Oturum 1–50 tur ve 0–300 saniye ara kabul eder.");
		}
		this.rounds = rounds;
		this.intermissionSeconds = intermissionSeconds;
		this.teamPolicy = teamPolicy;
	}
}
