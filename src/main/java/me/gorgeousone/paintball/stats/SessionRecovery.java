package me.gorgeousone.paintball.stats;

import java.util.*;
import java.util.stream.Collectors;

final class SessionRecovery {
    private SessionRecovery() {}

    static EventSnapshot reconcile(EventSnapshot start, Collection<EventSnapshot> children) {
        Map<UUID, Totals> totals = new TreeMap<>();
        for (EventSnapshot.Participant row : start.participants) {
            totals.computeIfAbsent(row.id, Totals::new).observe(row, false);
        }
        int completed = 0, ember = 0, ice = 0;
        long lastEnd = EventSnapshot.UNKNOWN_END;
        for (EventSnapshot child : children) {
            if (!Objects.equals(start.lobby, child.lobby) || !Objects.equals(start.mode, child.mode)) continue;
            boolean finished = "COMPLETED".equals(child.status);
            if (finished) {
                completed++;
                if ("EMBER".equals(child.winningTeam)) ember++;
                if ("ICE".equals(child.winningTeam)) ice++;
                lastEnd = Math.max(lastEnd, child.ended);
            }
            for (EventSnapshot.Participant row : child.participants) {
                totals.computeIfAbsent(row.id, Totals::new).observe(row, finished);
            }
        }

        boolean finished = start.targetRounds > 0 && completed == start.targetRounds
                && lastEnd != EventSnapshot.UNKNOWN_END;
        String team = null;
        UUID winner = null;
        if (finished && "DM".equals(start.mode)) {
            Comparator<Totals> order = Comparator.comparingInt((Totals row) -> row.kills).reversed()
                    .thenComparingInt(row -> row.deaths);
            List<Totals> leaders = totals.values().stream().filter(row -> row.games > 0)
                    .sorted(order).limit(2).collect(Collectors.toList());
            if (!leaders.isEmpty() && (leaders.size() == 1 || order.compare(leaders.get(0), leaders.get(1)) != 0)) {
                winner = leaders.get(0).id;
            }
        } else if (finished && ember != ice) {
            team = ember > ice ? "EMBER" : "ICE";
        }
        return new EventSnapshot(start.id, null, "SESSION", start.lobby, start.mode, null,
                finished ? "COMPLETED" : "ABORTED", team, winner, start.started,
                finished ? lastEnd : EventSnapshot.UNKNOWN_END, completed, ember, ice,
                totals.values().stream().map(Totals::snapshot).collect(Collectors.toList()));
    }

    private static final class Totals {
        final UUID id;
        final Map<String, EventSnapshot.Gun> guns = new HashMap<>();
        boolean departed;
        int games, wins, kills, deaths, revives;

        Totals(UUID id) { this.id = id; }

        void observe(EventSnapshot.Participant row, boolean finished) {
            departed |= row.departed;
            if (!finished) return;
            games = Math.addExact(games, row.games);
            wins = Math.addExact(wins, row.wins);
            kills = Math.addExact(kills, row.kills);
            deaths = Math.addExact(deaths, row.deaths);
            revives = Math.addExact(revives, row.revives);
            row.guns.forEach((name, gun) -> guns.merge(name, gun, (a, b) -> new EventSnapshot.Gun(
                    Math.addExact(a.uses, b.uses), Math.addExact(a.shots, b.shots), Math.addExact(a.hits, b.hits))));
        }

        EventSnapshot.Participant snapshot() {
            return new EventSnapshot.Participant(id, null, departed, games, wins, kills, deaths, revives, guns);
        }
    }
}
