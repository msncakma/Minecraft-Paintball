package me.gorgeousone.paintball.stats;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class StatsView {
    private static final String[] GUNS = {"rifle", "shotgun", "machine_gun"};
    private static final Set<String> BASIC = Set.of("stats_status", "games_played", "games_won", "games_lost",
            "kills", "deaths", "kd", "revives");
    private static final Set<String> GUN_KEYS = Set.of("times_used", "shots_fired", "bullet_hits", "accuracy");

    public final String status;
    private final Map<String, String> values;

    StatsView(String status, Map<String, String> values) {
        this.status = status;
        this.values = Map.copyOf(values);
    }

    public static boolean isKey(String key) {
        if (BASIC.contains(key)) return true;
        for (String gun : GUNS) {
            if (key.startsWith(gun + "_")) return GUN_KEYS.contains(key.substring(gun.length() + 1));
        }
        return false;
    }

    public String description() {
        switch (status) {
            case "local": return "Yalnız yerel istatistikler";
            case "synced": return "MariaDB istatistikleri";
            case "offline": return "MariaDB çevrimdışı, önbellekte veri yok";
            case "offline_cached": return "MariaDB çevrimdışı, son önbellek gösteriliyor";
            case "pending": return "MariaDB yazımı bekliyor";
            case "pending_cached": return "MariaDB yazımı bekliyor, son önbellek gösteriliyor";
            case "local_pending_cached": return "Yerel yazım bekliyor, son önbellek gösteriliyor";
            case "quarantine": return "İstatistikler yükleniyor, karantinada kayıt var";
            case "quarantine_cached": return "İstatistikler kısmi olabilir, karantinada kayıt var";
            case "error": return "İstatistik deposuna erişilemiyor";
            case "error_cached": return "Depoya erişilemiyor, son önbellek gösteriliyor";
            default: return "İstatistikler yükleniyor";
        }
    }

    public String value(String key) {
        return key.equals("stats_status") ? status : values.get(key);
    }

    public boolean hasValues() {
        return !values.isEmpty();
    }

    StatsView withStatus(String state) {
        return new StatsView(state, values);
    }

    static final class Totals {
        long games, wins, kills, deaths, revives;
        final Map<String, long[]> guns = new HashMap<>();

        void add(EventSnapshot.Participant p) {
            games += p.games;
            wins += p.wins;
            kills += p.kills;
            deaths += p.deaths;
            revives += p.revives;
            p.guns.forEach((name, gun) -> addGun(name, gun.uses, gun.shots, gun.hits));
        }

        void addGun(String name, long uses, long shots, long hits) {
            long[] counts = guns.computeIfAbsent(name, key -> new long[3]);
            counts[0] += uses;
            counts[1] += shots;
            counts[2] += hits;
        }

        StatsView view(String status) {
            Map<String, String> values = new HashMap<>();
            values.put("games_played", Long.toString(games));
            values.put("games_won", Long.toString(wins));
            values.put("games_lost", Long.toString(games - wins));
            values.put("kills", Long.toString(kills));
            values.put("deaths", Long.toString(deaths));
            values.put("revives", Long.toString(revives));
            values.put("kd", String.format(Locale.ROOT, "%.2f", deaths == 0 ? (double) kills : (double) kills / deaths));
            for (String gun : GUNS) {
                long[] counts = guns.getOrDefault(gun, new long[3]);
                values.put(gun + "_times_used", Long.toString(counts[0]));
                values.put(gun + "_shots_fired", Long.toString(counts[1]));
                values.put(gun + "_bullet_hits", Long.toString(counts[2]));
                values.put(gun + "_accuracy", String.format(Locale.ROOT, "%.1f%%",
                        counts[1] == 0 ? 0 : 100.0 * counts[2] / counts[1]));
            }
            return new StatsView(status, values);
        }
    }
}
