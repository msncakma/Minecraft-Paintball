package me.gorgeousone.paintball.glow;

import me.gorgeousone.paintball.game.PbGame;
import me.gorgeousone.paintball.game.PbLobby;
import me.gorgeousone.paintball.team.PbTeam;
import me.gorgeousone.paintball.team.TeamType;

import java.util.UUID;

final class GlowPolicy {
    static final class Member {
        final Object game;
        final long round;
        final TeamType team;
        final Object membership;

        Member(Object game, long round, TeamType team, Object membership) {
            this.game = game;
            this.round = round;
            this.team = team;
            this.membership = membership;
        }

        boolean matches(Member current) {
            return current != null && game == current.game && round == current.round
                    && team == current.team && membership == current.membership;
        }
    }

    static Member member(PbLobby lobby, UUID player, boolean dead) {
        if (lobby == null || dead || lobby.isSpectating(player)) return null;
        PbGame game = lobby.getGame();
        if (game.getRules().freeForAll() || !game.canAttack(player)) return null;
        PbTeam team = game.getTeam(player);
        Object membership = lobby.getMembership(player);
        return team == null || membership == null ? null
                : new Member(game, game.getRoundId(), team.getType(), membership);
    }

    static boolean teammates(Member viewer, Member target) {
        return viewer != null && target != null && viewer.game == target.game
                && viewer.round == target.round && viewer.team == target.team;
    }

    private GlowPolicy() {}
}
