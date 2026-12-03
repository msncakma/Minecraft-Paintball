package me.gorgeousone.paintball.stats;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Final result captured on the game thread. Millisecond timestamps are UTC epoch values. */
public final class EventSnapshot {
    public static final long UNKNOWN_END = Long.MIN_VALUE;
    public static final int MAX_PARTICIPANTS = 8192;

    public final UUID id;
    public final UUID session;
    public final String kind, lobby, mode, arena, status, winningTeam;
    public final UUID winner;
    public final long started, ended;
    public final int completedRounds, emberScore, iceScore;
    public final List<Participant> participants;
    public final int targetRounds;

    public EventSnapshot(UUID id, UUID session, String kind, String lobby, String mode, String arena,
                         String status, String winningTeam, UUID winner, long started, long ended,
                         int completedRounds, int emberScore, int iceScore, List<Participant> participants) {
        this(id, session, kind, lobby, mode, arena, status, winningTeam, winner, started, ended,
                completedRounds, emberScore, iceScore, participants, 0);
    }

    public EventSnapshot(UUID id, UUID session, String kind, String lobby, String mode, String arena,
                         String status, String winningTeam, UUID winner, long started, long ended,
                         int completedRounds, int emberScore, int iceScore, List<Participant> participants,
                         int targetRounds) {
        if (targetRounds < 0 || targetRounds > 50 || (targetRounds > 0
                && (!"SESSION".equals(kind) || ended != UNKNOWN_END || !"ABORTED".equals(status)))) {
            throw new IllegalArgumentException("Session checkpoint target");
        }
        this.targetRounds = targetRounds;
        this.id = id;
        this.session = session;
        this.kind = kind;
        this.lobby = lobby;
        this.mode = mode;
        this.arena = arena;
        this.status = status;
        this.winningTeam = winningTeam;
        this.winner = winner;
        this.started = started;
        this.ended = ended == UNKNOWN_END ? ended : Math.max(started, ended);
        this.completedRounds = completedRounds;
        this.emberScore = emberScore;
        this.iceScore = iceScore;
        if (participants.size() > MAX_PARTICIPANTS) throw new IllegalArgumentException("Participant limit");
        this.participants = List.copyOf(participants);
    }

    public static final class Participant {
        public final UUID id;
        public final String team;
        public final boolean departed;
        public final int games, wins, kills, deaths, revives;
        public final Map<String, Gun> guns;

        public Participant(UUID id, String team, boolean departed, int games, int wins,
                           int kills, int deaths, int revives, Map<String, Gun> guns) {
            this.id = id;
            this.team = team;
            this.departed = departed;
            this.games = games;
            this.wins = wins;
            this.kills = kills;
            this.deaths = deaths;
            this.revives = revives;
            this.guns = Map.copyOf(guns);
        }
    }

    public static final class Gun {
        public final int uses, shots, hits;

        public Gun(int uses, int shots, int hits) {
            this.uses = uses;
            this.shots = shots;
            this.hits = hits;
        }
    }
}
