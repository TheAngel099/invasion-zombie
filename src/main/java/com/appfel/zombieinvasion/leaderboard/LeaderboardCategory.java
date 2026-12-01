package com.appfel.zombieinvasion.leaderboard;

import org.bukkit.Material;

import java.util.Optional;

/**
 * Categorías oficiales del ranking histórico global de ZombieInvasion.
 */
public enum LeaderboardCategory {
    KILLS(
        "total_kills",
        "kills",
        "Bajas Totales",
        "<gradient:#ff416c:#ff4b2b><b>Bajas Totales</b></gradient>",
        Material.DIAMOND_SWORD,
        "bajas"
    ),
    WINS(
        "invasions_survived",
        "wins",
        "Victorias",
        "<gradient:#f7971e:#ffd200><b>Victorias</b></gradient>",
        Material.TOTEM_OF_UNDYING,
        "victorias"
    ),
    WAVE(
        "highest_wave",
        "wave",
        "Ronda Máxima",
        "<gradient:#00c6ff:#0072ff><b>Ronda Máxima</b></gradient>",
        Material.BELL,
        "ronda"
    ),
    BOSSES(
        "bosses_killed",
        "bosses",
        "Jefes Eliminados",
        "<gradient:#da22ff:#9733ee><b>Jefes Eliminados</b></gradient>",
        Material.WITHER_SKELETON_SKULL,
        "jefes"
    ),
    REVIVES(
        "revives_given",
        "revives",
        "Reanimaciones",
        "<gradient:#56ab2f:#a8e063><b>Reanimaciones</b></gradient>",
        Material.GOLDEN_APPLE,
        "reanimaciones"
    );

    private final String sqlColumn;
    private final String key;
    private final String displayName;
    private final String miniMessageTitle;
    private final Material icon;
    private final String unitLabel;

    LeaderboardCategory(
        String sqlColumn,
        String key,
        String displayName,
        String miniMessageTitle,
        Material icon,
        String unitLabel
    ) {
        this.sqlColumn = sqlColumn;
        this.key = key;
        this.displayName = displayName;
        this.miniMessageTitle = miniMessageTitle;
        this.icon = icon;
        this.unitLabel = unitLabel;
    }

    public String sqlColumn() {
        return sqlColumn;
    }

    public String key() {
        return key;
    }

    public String displayName() {
        return displayName;
    }

    public String miniMessageTitle() {
        return miniMessageTitle;
    }

    public Material icon() {
        return icon;
    }

    public String unitLabel() {
        return unitLabel;
    }

    public LeaderboardCategory next() {
        LeaderboardCategory[] values = values();
        return values[(ordinal() + 1) % values.length];
    }

    public static Optional<LeaderboardCategory> fromArg(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        return switch (raw.toLowerCase()) {
            case "kills", "bajas", "asesinatos", "total_kills" -> Optional.of(KILLS);
            case "wins", "victorias", "survived", "invasions_survived" -> Optional.of(WINS);
            case "wave", "ronda", "rondas", "oleada", "highest_wave" -> Optional.of(WAVE);
            case "boss", "bosses", "jefe", "jefes", "bosses_killed" -> Optional.of(BOSSES);
            case "revive", "revives", "reanimacion", "reanimaciones", "revives_given" -> Optional.of(REVIVES);
            default -> Optional.empty();
        };
    }
}
