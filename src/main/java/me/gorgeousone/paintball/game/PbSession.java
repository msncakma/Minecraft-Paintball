package me.gorgeousone.paintball.game;

import me.gorgeousone.paintball.arena.PbArena;
import me.gorgeousone.paintball.team.TeamType;
import me.gorgeousone.paintball.stats.StatsService;

import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** An explicit series with its own roster, rotation cursor and aggregate results. */
final class PbSession {
	final UUID id = UUID.randomUUID();
	final long started = System.currentTimeMillis();
	final Set<UUID> history = new LinkedHashSet<>();
	final Set<UUID> departed = new LinkedHashSet<>();
	StatsService.Ticket ticket;
	final RoundRules rules;
	final SessionSettings settings;
	final List<PbArena> rotation;
	final Set<UUID> roster = new LinkedHashSet<>();
	final GameStats totals = new GameStats();
	final Map<TeamType, Integer> teamWins = new EnumMap<>(TeamType.class);
	Map<UUID, TeamType> previousTeams = Map.of();
	int completed;
	int nextArena;
	int intermissionLeft;
	boolean paused;
	boolean waiting;

	PbSession(RoundRules rules, SessionSettings settings, List<PbArena> rotation, Set<UUID> members) {
		this.rules = rules;
		this.settings = settings;
		this.rotation = List.copyOf(rotation);
		roster.addAll(members);
		history.addAll(members);
	}

	void record(PbGame.RoundResult result) {
		completed++;
		totals.recordCompletedRound(result.stats());
		if (result.teamWinner() != null) teamWins.merge(result.teamWinner(), 1, Integer::sum);
	}

	String progress() {
		return "Tur " + Math.min(completed + 1, settings.rounds()) + "/" + settings.rounds();
	}
}
