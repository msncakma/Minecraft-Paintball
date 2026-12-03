package me.gorgeousone.paintball.game;

import org.bukkit.configuration.ConfigurationSection;

public final class LobbyProfile {
    public final RoundRules round;
    public final SessionSettings session;

    LobbyProfile(RoundRules round, SessionSettings session) {
        this.round = round;
        this.session = session;
    }

    static LobbyProfile read(ConfigurationSection section) {
        if (section == null) throw new IllegalArgumentException("Yuva bir YAML bölümü olmalı.");
        for (String key : java.util.List.of("team-size", "capacity", "score-limit", "seconds", "respawn-seconds",
                "protection-seconds", "rounds", "intermission-seconds")) {
            if (section.contains(key) && !section.isInt(key)) {
                throw new IllegalArgumentException(key + " tam sayı olmalı.");
            }
        }
        for (String key : java.util.List.of("mode", "team-policy")) {
            if (section.contains(key) && !section.isString(key)) {
                throw new IllegalArgumentException(key + " metin olmalı.");
            }
        }
        return new LobbyProfile(RoundRules.read(section), new SessionSettings(section.getInt("rounds", 3),
                section.getInt("intermission-seconds", 10),
                TeamQueue.Policy.valueOf(section.getString("team-policy", "PRESERVE"))));
    }

    void write(ConfigurationSection section) {
        round.write(section);
        section.set("rounds", session.rounds());
        section.set("intermission-seconds", session.intermissionSeconds());
        section.set("team-policy", session.teamPolicy().name());
    }
}
