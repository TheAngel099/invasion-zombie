package com.appfel.zombieinvasion.leaderboard;

import com.appfel.zombieinvasion.ZombieInvasionPlugin;
import com.appfel.zombieinvasion.database.DatabaseManager;
import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Caché asíncrona en memoria sin bloqueos en el hilo principal para estadísticas personales y Top #1-#10 global.
 */
public class StatsCacheService {

    public static final int TOP_LIMIT = 10;
    private static final long MIN_REFRESH_INTERVAL_MS = 5_000L;

    public record LeaderboardSnapshot(
        Map<LeaderboardCategory, List<DatabaseManager.LeaderboardEntry>> rankings,
        long updatedAtMillis,
        boolean initialized
    ) {
        public static LeaderboardSnapshot empty() {
            EnumMap<LeaderboardCategory, List<DatabaseManager.LeaderboardEntry>> map = new EnumMap<>(LeaderboardCategory.class);
            for (LeaderboardCategory cat : LeaderboardCategory.values()) {
                map.put(cat, List.of());
            }
            return new LeaderboardSnapshot(Collections.unmodifiableMap(map), 0L, false);
        }

        public List<DatabaseManager.LeaderboardEntry> get(LeaderboardCategory category) {
            return rankings.getOrDefault(category, List.of());
        }
    }

    private final ZombieInvasionPlugin plugin;
    private final DatabaseManager databaseManager;
    private final ConcurrentHashMap<UUID, DatabaseManager.PlayerStats> onlineStatsCache = new ConcurrentHashMap<>();
    private final AtomicReference<LeaderboardSnapshot> snapshotRef = new AtomicReference<>(LeaderboardSnapshot.empty());
    private final AtomicBoolean leaderboardDirty = new AtomicBoolean(true);
    private final AtomicBoolean refreshInFlight = new AtomicBoolean(false);
    private volatile long lastRefreshMillis = 0L;
    private BukkitTask dirtyFlushTask;

    public StatsCacheService(ZombieInvasionPlugin plugin, DatabaseManager databaseManager) {
        this.plugin = plugin;
        this.databaseManager = databaseManager;
    }

    public void start() {
        // Carga inicial de jugadores ya conectados (ej. /reload) y primer snapshot global
        for (Player online : Bukkit.getOnlinePlayers()) {
            onPlayerJoin(online);
        }
        refreshSnapshotAsync(true);

        // Solo consulta SQLite cuando existen escrituras pendientes y respetando intervalo mínimo
        dirtyFlushTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!leaderboardDirty.get()) {
                return;
            }
            long elapsed = System.currentTimeMillis() - lastRefreshMillis;
            if (elapsed >= MIN_REFRESH_INTERVAL_MS) {
                refreshSnapshotAsync(false);
            }
        }, 100L, 100L);
    }

    public void cleanup() {
        if (dirtyFlushTask != null) {
            dirtyFlushTask.cancel();
            dirtyFlushTask = null;
        }
        onlineStatsCache.clear();
    }

    public void onPlayerJoin(Player player) {
        UUID uuid = player.getUniqueId();
        String name = player.getName();
        String texture = extractSkinTexture(player);

        databaseManager.updatePlayerIdentityIfExistsAsync(uuid, name, texture);
        databaseManager.getPlayerStatsAsync(uuid).thenAccept(stats -> {
            if (stats != null) {
                DatabaseManager.PlayerStats enriched = new DatabaseManager.PlayerStats(
                    uuid,
                    name,
                    texture != null ? texture : stats.skinTexture(),
                    stats.totalKills(),
                    stats.invasionsPlayed(),
                    stats.invasionsSurvived(),
                    stats.highestWave(),
                    stats.bossesKilled(),
                    stats.revivesGiven()
                );
                onlineStatsCache.put(uuid, enriched);
            }
        }).exceptionally(ex -> {
            plugin.getLogger().warning("Error cargando caché de stats para " + name + ": " + ex.getMessage());
            return null;
        });
    }

    public void onPlayerQuit(UUID uuid) {
        onlineStatsCache.remove(uuid);
    }

    public DatabaseManager.PlayerStats getCachedStats(UUID uuid) {
        return onlineStatsCache.getOrDefault(uuid, new DatabaseManager.PlayerStats(uuid, 0, 0, 0, 0, 0, 0));
    }

    public LeaderboardSnapshot getSnapshot() {
        return snapshotRef.get();
    }

    public List<DatabaseManager.LeaderboardEntry> getTop(LeaderboardCategory category) {
        return snapshotRef.get().get(category);
    }

    public boolean isDirty() {
        return leaderboardDirty.get();
    }

    public boolean isRefreshInFlight() {
        return refreshInFlight.get();
    }

    public CompletableFuture<LeaderboardSnapshot> refreshSnapshotAsync(boolean force) {
        if (!force && !leaderboardDirty.get()) {
            return CompletableFuture.completedFuture(snapshotRef.get());
        }
        if (!refreshInFlight.compareAndSet(false, true)) {
            return CompletableFuture.completedFuture(snapshotRef.get());
        }

        leaderboardDirty.set(false);
        return databaseManager.fetchAllTopLeaderboardsAsync(TOP_LIMIT).thenApply(rawMap -> {
            EnumMap<LeaderboardCategory, List<DatabaseManager.LeaderboardEntry>> built = new EnumMap<>(LeaderboardCategory.class);
            for (LeaderboardCategory cat : LeaderboardCategory.values()) {
                List<DatabaseManager.LeaderboardEntry> entries = rawMap.getOrDefault(cat.sqlColumn(), List.of());
                built.put(cat, List.copyOf(entries));
            }
            LeaderboardSnapshot next = new LeaderboardSnapshot(
                Collections.unmodifiableMap(built),
                System.currentTimeMillis(),
                true
            );
            snapshotRef.set(next);
            lastRefreshMillis = next.updatedAtMillis();
            refreshInFlight.set(false);
            return next;
        }).exceptionally(ex -> {
            refreshInFlight.set(false);
            leaderboardDirty.set(true);
            plugin.getLogger().warning("Error refrescando snapshot de Top Global: " + ex.getMessage());
            return snapshotRef.get();
        });
    }

    public void recordGlobalKill(UUID uuid) {
        Player online = Bukkit.getPlayer(uuid);
        String name = online != null ? online.getName() : null;
        String texture = online != null ? extractSkinTexture(online) : null;
        onlineStatsCache.compute(uuid, (k, existing) -> {
            DatabaseManager.PlayerStats base = existing != null ? existing : new DatabaseManager.PlayerStats(uuid, name, texture, 0, 0, 0, 0, 0, 0);
            return new DatabaseManager.PlayerStats(
                uuid,
                name != null ? name : base.lastName(),
                texture != null ? texture : base.skinTexture(),
                base.totalKills() + 1,
                base.invasionsPlayed(),
                base.invasionsSurvived(),
                base.highestWave(),
                base.bossesKilled(),
                base.revivesGiven()
            );
        });
        databaseManager.addGlobalKillAsync(uuid, name, texture);
        leaderboardDirty.set(true);
    }

    public void recordBossKill(UUID uuid) {
        Player online = Bukkit.getPlayer(uuid);
        String name = online != null ? online.getName() : null;
        String texture = online != null ? extractSkinTexture(online) : null;
        onlineStatsCache.compute(uuid, (k, existing) -> {
            DatabaseManager.PlayerStats base = existing != null ? existing : new DatabaseManager.PlayerStats(uuid, name, texture, 0, 0, 0, 0, 0, 0);
            return new DatabaseManager.PlayerStats(
                uuid,
                name != null ? name : base.lastName(),
                texture != null ? texture : base.skinTexture(),
                base.totalKills(),
                base.invasionsPlayed(),
                base.invasionsSurvived(),
                base.highestWave(),
                base.bossesKilled() + 1,
                base.revivesGiven()
            );
        });
        databaseManager.addBossKillAsync(uuid, name, texture);
        leaderboardDirty.set(true);
    }

    public void recordInvasionPlayed(UUID uuid) {
        Player online = Bukkit.getPlayer(uuid);
        String name = online != null ? online.getName() : null;
        String texture = online != null ? extractSkinTexture(online) : null;
        onlineStatsCache.compute(uuid, (k, existing) -> {
            DatabaseManager.PlayerStats base = existing != null ? existing : new DatabaseManager.PlayerStats(uuid, name, texture, 0, 0, 0, 0, 0, 0);
            return new DatabaseManager.PlayerStats(
                uuid,
                name != null ? name : base.lastName(),
                texture != null ? texture : base.skinTexture(),
                base.totalKills(),
                base.invasionsPlayed() + 1,
                base.invasionsSurvived(),
                base.highestWave(),
                base.bossesKilled(),
                base.revivesGiven()
            );
        });
        databaseManager.addInvasionPlayedAsync(uuid, name, texture);
    }

    public void recordInvasionSurvived(UUID uuid) {
        Player online = Bukkit.getPlayer(uuid);
        String name = online != null ? online.getName() : null;
        String texture = online != null ? extractSkinTexture(online) : null;
        onlineStatsCache.compute(uuid, (k, existing) -> {
            DatabaseManager.PlayerStats base = existing != null ? existing : new DatabaseManager.PlayerStats(uuid, name, texture, 0, 0, 0, 0, 0, 0);
            return new DatabaseManager.PlayerStats(
                uuid,
                name != null ? name : base.lastName(),
                texture != null ? texture : base.skinTexture(),
                base.totalKills(),
                base.invasionsPlayed(),
                base.invasionsSurvived() + 1,
                base.highestWave(),
                base.bossesKilled(),
                base.revivesGiven()
            );
        });
        databaseManager.addInvasionSurvivedAsync(uuid, name, texture);
        leaderboardDirty.set(true);
    }

    public void recordHighestWave(UUID uuid, int wave) {
        Player online = Bukkit.getPlayer(uuid);
        String name = online != null ? online.getName() : null;
        String texture = online != null ? extractSkinTexture(online) : null;
        onlineStatsCache.compute(uuid, (k, existing) -> {
            DatabaseManager.PlayerStats base = existing != null ? existing : new DatabaseManager.PlayerStats(uuid, name, texture, 0, 0, 0, 0, 0, 0);
            return new DatabaseManager.PlayerStats(
                uuid,
                name != null ? name : base.lastName(),
                texture != null ? texture : base.skinTexture(),
                base.totalKills(),
                base.invasionsPlayed(),
                base.invasionsSurvived(),
                Math.max(base.highestWave(), wave),
                base.bossesKilled(),
                base.revivesGiven()
            );
        });
        databaseManager.updateHighestWaveAsync(uuid, name, texture, wave);
        leaderboardDirty.set(true);
    }

    public void recordReviveGiven(UUID uuid) {
        Player online = Bukkit.getPlayer(uuid);
        String name = online != null ? online.getName() : null;
        String texture = online != null ? extractSkinTexture(online) : null;
        onlineStatsCache.compute(uuid, (k, existing) -> {
            DatabaseManager.PlayerStats base = existing != null ? existing : new DatabaseManager.PlayerStats(uuid, name, texture, 0, 0, 0, 0, 0, 0);
            return new DatabaseManager.PlayerStats(
                uuid,
                name != null ? name : base.lastName(),
                texture != null ? texture : base.skinTexture(),
                base.totalKills(),
                base.invasionsPlayed(),
                base.invasionsSurvived(),
                base.highestWave(),
                base.bossesKilled(),
                base.revivesGiven() + 1
            );
        });
        databaseManager.addReviveGivenAsync(uuid, name, texture);
        leaderboardDirty.set(true);
    }

    public static String extractSkinTexture(Player player) {
        if (player == null) {
            return null;
        }
        try {
            PlayerProfile profile = player.getPlayerProfile();
            for (ProfileProperty prop : profile.getProperties()) {
                if ("textures".equals(prop.getName()) && prop.getValue() != null && !prop.getValue().isBlank()) {
                    return prop.getValue();
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }
}
