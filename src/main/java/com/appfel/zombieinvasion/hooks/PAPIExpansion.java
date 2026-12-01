package com.appfel.zombieinvasion.hooks;

import com.appfel.zombieinvasion.ZombieInvasionPlugin;
import com.appfel.zombieinvasion.database.DatabaseManager;
import com.appfel.zombieinvasion.leaderboard.LeaderboardCategory;
import com.appfel.zombieinvasion.leaderboard.StatsCacheService;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Optional;

public class PAPIExpansion extends PlaceholderExpansion {

    private final ZombieInvasionPlugin plugin;

    public PAPIExpansion(ZombieInvasionPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public @NotNull String getIdentifier() {
        return "zombieinvasion";
    }

    @Override
    public @NotNull String getAuthor() {
        return "AppFel";
    }

    @Override
    public @NotNull String getVersion() {
        return plugin.getPluginMeta().getVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public String onRequest(OfflinePlayer player, @NotNull String params) {
        String key = params.toLowerCase();

        // Placeholders globales de estado de partida
        switch (key) {
            case "active":
                return plugin.getInvasionManager().isInvasionActive() ? "Sí" : "No";
            case "round":
                return String.valueOf(plugin.getInvasionManager().getCurrentRound());
            case "zombies_left":
                return String.valueOf(plugin.getInvasionManager().getActiveZombies().size());
            default:
                break;
        }

        StatsCacheService cache = plugin.getStatsCacheService();
        if (cache == null) {
            return null;
        }

        // Placeholders personales (lectura O(1) en caché sin consultas SQLite)
        if (key.startsWith("player_")) {
            if (player == null) {
                return switch (key) {
                    case "player_rank", "player_rank_legacy" -> "---";
                    case "player_winrate" -> "0.0%";
                    default -> "0";
                };
            }
            DatabaseManager.PlayerStats stats = cache.getCachedStats(player.getUniqueId());
            return switch (key) {
                case "player_kills" -> String.valueOf(stats.totalKills());
                case "player_wins" -> String.valueOf(stats.invasionsSurvived());
                case "player_played" -> String.valueOf(stats.invasionsPlayed());
                case "player_highest_wave" -> String.valueOf(stats.highestWave());
                case "player_bosses" -> String.valueOf(stats.bossesKilled());
                case "player_revives" -> String.valueOf(stats.revivesGiven());
                case "player_winrate" -> String.format("%.1f%%", stats.getWinRate());
                case "player_rank" -> stats.getRank();
                case "player_rank_legacy" -> stats.getLegacyRank();
                default -> null;
            };
        }

        // Placeholders Top Global: top_<cat>_<1..10>_<name|value|formatted>
        if (key.startsWith("top_")) {
            return resolveTopPlaceholder(cache, key);
        }

        return null;
    }

    private String resolveTopPlaceholder(StatsCacheService cache, String key) {
        String[] parts = key.split("_");
        if (parts.length != 4) {
            return null;
        }
        Optional<LeaderboardCategory> catOpt = LeaderboardCategory.fromArg(parts[1]);
        if (catOpt.isEmpty()) {
            return null;
        }
        int pos;
        try {
            pos = Integer.parseInt(parts[2]);
        } catch (NumberFormatException ignored) {
            return null;
        }
        if (pos < 1 || pos > StatsCacheService.TOP_LIMIT) {
            return null;
        }

        List<DatabaseManager.LeaderboardEntry> entries = cache.getTop(catOpt.get());
        DatabaseManager.LeaderboardEntry entry = (pos - 1 < entries.size()) ? entries.get(pos - 1) : null;

        return switch (parts[3]) {
            case "name" -> entry != null ? entry.displayName() : "---";
            case "value" -> entry != null ? String.valueOf(entry.value()) : "0";
            case "formatted" -> entry != null ? entry.displayName() + " - " + entry.value() : "--- - 0";
            default -> null;
        };
    }
}
