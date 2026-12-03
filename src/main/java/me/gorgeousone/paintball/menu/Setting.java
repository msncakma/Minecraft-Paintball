package me.gorgeousone.paintball.menu;

import me.gorgeousone.paintball.ConfigSettings;

import java.math.BigDecimal;
import java.util.List;
import java.util.function.Supplier;

final class Setting {
    static final List<Setting> GAME = List.of(
            new Setting("countdown.seconds", "Geri sayım (sn)", 5, 600, 1, () -> ConfigSettings.COUNTDOWN_SECS),
            new Setting("game.min-players", "En az oyuncu", 2, 24, 1, () -> ConfigSettings.MIN_PLAYERS),
            new Setting("game.max-players", "Varsayılan kapasite", 2, 24, 1, () -> ConfigSettings.MAX_PLAYERS),
            new Setting("game.player-health-points", "Can", 2, 20, 1, () -> ConfigSettings.PLAYER_HEALTH_POINTS),
            new Setting("game.water-bombs", "Su bombası", 0, 100, 1, () -> ConfigSettings.WATER_BOMB_COUNT));
    static final List<Setting> WEAPONS = List.of(
            new Setting("kit-settings.rifle.bullet-dmg", "Tüfek · Hasar", 1, 100, 1, () -> ConfigSettings.RIFLE_BULLET_DMG),
            new Setting("kit-settings.rifle.bullet-speed", "Tüfek · Mermi hızı", 0, 5, .05, () -> ConfigSettings.RIFLE_BULLET_SPEED),
            new Setting("kit-settings.rifle.bullet-spread", "Tüfek · Saçılma", 0, 1, .01, () -> ConfigSettings.RIFLE_BULLET_SPREAD),
            new Setting("kit-settings.rifle.player-speed", "Tüfek · Oyuncu hızı", 0, 3, 1, () -> ConfigSettings.RIFLE_PLAYER_SPEED + 1),
            new Setting("kit-settings.shotgun.bullet-count", "Pompalı · Saçma adedi", 1, 100, 1, () -> ConfigSettings.SHOTGUN_BULLET_COUNT),
            new Setting("kit-settings.shotgun.bullet-dmg", "Pompalı · Hasar", 1, 100, 1, () -> ConfigSettings.SHOTGUN_BULLET_DMG),
            new Setting("kit-settings.shotgun.bullet-speed", "Pompalı · Mermi hızı", 0, 5, .05, () -> ConfigSettings.SHOTGUN_BULLET_SPEED),
            new Setting("kit-settings.shotgun.bullet-spread", "Pompalı · Saçılma", 0, 1, .01, () -> ConfigSettings.SHOTGUN_BULLET_SPREAD),
            new Setting("kit-settings.shotgun.player-speed", "Pompalı · Oyuncu hızı", 0, 3, 1, () -> ConfigSettings.SHOTGUN_PLAYER_SPEED + 1),
            new Setting("kit-settings.machine-gun.bullet-dmg", "Otomatik · Hasar", 1, 100, 1, () -> ConfigSettings.MACHINE_GUN_BULLET_DMG),
            new Setting("kit-settings.machine-gun.bullet-speed", "Otomatik · Mermi hızı", 0, 5, .05, () -> ConfigSettings.MACHINE_GUN_BULLET_SPEED),
            new Setting("kit-settings.machine-gun.max-bullet-spread", "Otomatik · Azami saçılma", 0, 1, .01, () -> ConfigSettings.MACHINE_GUN_MAX_BULLET_SPREAD),
            new Setting("kit-settings.machine-gun.player-speed", "Otomatik · Oyuncu hızı", 0, 3, 1, () -> ConfigSettings.MACHINE_GUN_PLAYER_SPEED + 1));

    final String path;
    final String label;
    final double min;
    final double max;
    final double step;
    private final Supplier<Number> effective;

    private Setting(String path, String label, double min, double max, double step, Supplier<Number> effective) {
        this.path = path;
        this.label = label;
        this.min = min;
        this.max = max;
        this.step = step;
        this.effective = effective;
    }

    static Setting byPath(String path) {
        return java.util.stream.Stream.concat(GAME.stream(), WEAPONS.stream())
                .filter(setting -> setting.path.equals(path)).findFirst().orElseThrow();
    }

    Number effectiveValue() {
        return effective.get();
    }

    double adjust(double value, boolean increase) {
        if (!Double.isFinite(value)) return min;
        double adjusted = BigDecimal.valueOf(value).add(BigDecimal.valueOf(increase ? step : -step)).doubleValue();
        return Math.max(min, Math.min(max, adjusted));
    }

    Number typed(double value) {
        if (step >= 1) return (int) value;
        return value;
    }
}
