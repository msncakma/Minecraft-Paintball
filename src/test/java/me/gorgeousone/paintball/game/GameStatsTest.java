package me.gorgeousone.paintball.game;

import me.gorgeousone.paintball.kit.KitType;

import org.junit.Test;
import java.util.List;
import java.util.UUID;
import static org.junit.Assert.assertEquals;

public class GameStatsTest {
    @Test
    public void leaderboardSortsByKillsThenDeathsAndLimitsResults() {
        UUID first = new UUID(0, 1), second = new UUID(0, 2), third = new UUID(0, 3), fourth = new UUID(0, 4);
        GameStats stats = new GameStats();
        for (UUID id : List.of(first, second, third, fourth)) stats.addPlayer(id, null);
        stats.addKill(first, third);
        stats.addKill(first, third);
        stats.addKill(second, first);
        stats.addKill(second, first);
        stats.addKill(third, fourth);
        assertEquals(List.of(second, first, third), stats.rankedPlayers(3));
        assertEquals(2, stats.getKills(first));
        assertEquals(2, stats.getDeaths(first));
    }

	@Test
	public void tiesUseCompetitionRanksAndAggregationKeepsRoundSeparate() {
		GameStats round = new GameStats();
		GameStats session = new GameStats();
		UUID first = UUID.randomUUID();
		UUID second = UUID.randomUUID();
		UUID third = UUID.randomUUID();
		for (UUID id : java.util.List.of(first, second, third)) round.addPlayer(id, KitType.RIFLE);
		round.addKill(first, third);
		round.addKill(second, third);
		assertEquals(1, round.rank(first));
		assertEquals(1, round.rank(second));
		assertEquals(3, round.rank(third));
		session.accumulate(round);
		session.accumulate(round);
		assertEquals(2, session.getKills(first));
		assertEquals(1, round.getKills(first));
	}
}
