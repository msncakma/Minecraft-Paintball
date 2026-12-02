package me.gorgeousone.paintball.game;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class LobbyAdmissionTest {
    @Test public void lobbyHasPlayableSlots() {
        assertEquals("PLAYER", PbLobby.admission(GameState.LOBBYING, 2, 0, 4).name());
    }
    @Test public void lockedRosterAllowsOnlySpectators() {
        for (GameState state : new GameState[]{GameState.COUNTING_DOWN, GameState.RUNNING, GameState.OVER}) {
            assertEquals("SPECTATOR", PbLobby.admission(state, 2, 1, 4).name());
        }
    }
    @Test public void spectatorsReserveNextRoundSlots() {
        assertEquals("FULL", PbLobby.admission(GameState.RUNNING, 2, 2, 4).name());
    }
}
