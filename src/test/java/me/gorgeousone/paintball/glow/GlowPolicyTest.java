package me.gorgeousone.paintball.glow;

import me.gorgeousone.paintball.game.PbGame;
import me.gorgeousone.paintball.game.PbLobby;
import me.gorgeousone.paintball.game.RoundRules;
import me.gorgeousone.paintball.team.PbTeam;
import me.gorgeousone.paintball.team.TeamType;
import org.junit.Before;
import org.junit.Test;

import java.util.UUID;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class GlowPolicyTest {
    private final UUID viewer = UUID.randomUUID();
    private final UUID target = UUID.randomUUID();
    private final PbLobby lobby = mock(PbLobby.class);
    private final PbGame game = mock(PbGame.class);
    private final PbTeam ember = mock(PbTeam.class);
    private final PbTeam ice = mock(PbTeam.class);

    @Before
    public void joinLiveTeam() {
        when(lobby.getGame()).thenReturn(game);
        when(game.getRules()).thenReturn(RoundRules.defaults());
        when(game.getRoundId()).thenReturn(3L);
        when(ember.getType()).thenReturn(TeamType.EMBER);
        when(ice.getType()).thenReturn(TeamType.ICE);
        for (UUID id : new UUID[]{viewer, target}) {
            when(lobby.getMembership(id)).thenReturn(new Object());
            when(game.canAttack(id)).thenReturn(true);
            when(game.getTeam(id)).thenReturn(ember);
        }
    }

    @Test
    public void roundAndTeamMustMatch() {
        GlowPolicy.Member from = member(viewer);
        assertTrue(GlowPolicy.teammates(from, member(target)));

        when(game.getTeam(target)).thenReturn(ice);
        assertFalse(GlowPolicy.teammates(from, member(target)));
        when(game.getTeam(target)).thenReturn(ember);
        when(game.getRoundId()).thenReturn(4L);
        assertFalse(GlowPolicy.teammates(from, member(target)));

        GlowPolicy.Member otherGame = new GlowPolicy.Member(new Object(), 3L, TeamType.EMBER, new Object());
        assertFalse(GlowPolicy.teammates(from, otherGame));
    }

    @Test
    public void observerDeadAndFreeForAllAreExcludedInBothDirections() {
        when(lobby.isSpectating(target)).thenReturn(true);
        assertFalse(GlowPolicy.teammates(member(viewer), member(target)));
        assertFalse(GlowPolicy.teammates(member(target), member(viewer)));
        when(lobby.isSpectating(target)).thenReturn(false);
        assertNull(GlowPolicy.member(lobby, target, true));

        when(game.getRules()).thenReturn(new RoundRules(RoundRules.Mode.DM, 0, 4, 10, 60, 2, 1));
        assertNull(member(viewer));
        assertNull(member(target));
    }

    @Test
    public void capturedOwnershipExpiresOnDeathTeamChangeRoundEndAndRejoin() {
        GlowPolicy.Member captured = member(target);
        assertTrue(captured.matches(member(target)));

        when(game.canAttack(target)).thenReturn(false);
        assertFalse(captured.matches(member(target)));
        when(game.canAttack(target)).thenReturn(true);
        assertTrue(captured.matches(member(target)));

        when(game.getTeam(target)).thenReturn(ice);
        assertFalse(captured.matches(member(target)));
        when(game.getTeam(target)).thenReturn(ember);
        when(game.getRoundId()).thenReturn(4L);
        assertFalse(captured.matches(member(target)));

        when(game.getRoundId()).thenReturn(3L);
        when(lobby.getMembership(target)).thenReturn(null);
        assertFalse(captured.matches(member(target)));
        when(lobby.getMembership(target)).thenReturn(new Object());
        assertFalse(captured.matches(member(target)));
    }

    private GlowPolicy.Member member(UUID id) {
        return GlowPolicy.member(lobby, id, false);
    }
}
