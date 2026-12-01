package com.appfel.zombieinvasion.database;

import com.appfel.zombieinvasion.ZombieInvasionPlugin;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public class DatabaseManager {

    private static final Set<String> ALLOWED_RANK_COLUMNS = Set.of(
        "total_kills",
        "invasions_survived",
        "highest_wave",
        "bosses_killed",
        "revives_given"
    );

    /**
     * Registro inmutable que almacena el perfil estadístico de un jugador.
     */
    public record PlayerStats(
        UUID uuid,
        String lastName,
        String skinTexture,
        int totalKills,
        int invasionsPlayed,
        int invasionsSurvived,
        int highestWave,
        int bossesKilled,
        int revivesGiven
    ) {
        public PlayerStats(
            UUID uuid,
            int totalKills,
            int invasionsPlayed,
            int invasionsSurvived,
            int highestWave,
            int bossesKilled,
            int revivesGiven
        ) {
            this(uuid, null, null, totalKills, invasionsPlayed, invasionsSurvived, highestWave, bossesKilled, revivesGiven);
        }

        public double getWinRate() {
            if (invasionsPlayed == 0) return 0.0;
            return (invasionsSurvived * 100.0) / invasionsPlayed;
        }

        public String getRank() {
            if (totalKills >= 2500) return "<gradient:#ff0084:#33001b><b>Leyenda del Apocalipsis</b></gradient>";
            if (totalKills >= 1000) return "<gradient:#ff0844:#ffb199><b>Asesino de Titanes</b></gradient>";
            if (totalKills >= 500) return "<gradient:#f7971e:#ffd200><b>Veterano de Guerra</b></gradient>";
            if (totalKills >= 200) return "<gradient:#00c6ff:#0072ff><b>Cazador de Zombies</b></gradient>";
            if (totalKills >= 50) return "<gradient:#a8ff78:#78ffd6><b>Superviviente</b></gradient>";
            return "<gray>Recluta</gray>";
        }

        public String getLegacyRank() {
            if (totalKills >= 2500) return "&d&lLeyenda del Apocalipsis";
            if (totalKills >= 1000) return "&c&lAsesino de Titanes";
            if (totalKills >= 500) return "&6&lVeterano de Guerra";
            if (totalKills >= 200) return "&b&lCazador de Zombies";
            if (totalKills >= 50) return "&a&lSuperviviente";
            return "&7Recluta";
        }
    }

    /**
     * Entrada inmutable de ranking global Top #1-#10.
     */
    public record LeaderboardEntry(
        UUID uuid,
        String lastName,
        String skinTexture,
        int value,
        int totalKills,
        int invasionsSurvived,
        int highestWave
    ) {
        public String displayName() {
            return (lastName != null && !lastName.isBlank()) ? lastName : uuid.toString().substring(0, 8);
        }
    }

    private final ZombieInvasionPlugin plugin;
    private final String url;
    private Connection writeConnection;
    private final ExecutorService writeExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "ZombieInvasion-DB-Writer");
        t.setDaemon(true);
        return t;
    });
    private final ExecutorService readExecutor = Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "ZombieInvasion-DB-Reader");
        t.setDaemon(true);
        return t;
    });

    public DatabaseManager(ZombieInvasionPlugin plugin) {
        this.plugin = plugin;
        File dataFolder = plugin.getDataFolder();
        if (!dataFolder.exists()) {
            dataFolder.mkdir();
        }
        this.url = "jdbc:sqlite:" + new File(dataFolder, "database.db").getAbsolutePath();
        initializeDatabase();
    }

    private void initializeDatabase() {
        try (Connection conn = DriverManager.getConnection(url);
             Statement pragmaStmt = conn.createStatement()) {
            pragmaStmt.execute("PRAGMA journal_mode=WAL;");
            pragmaStmt.execute("PRAGMA synchronous=NORMAL;");
            pragmaStmt.execute("PRAGMA busy_timeout=5000;");
        } catch (SQLException e) {
            plugin.getLogger().warning("Aviso configurando PRAGMA SQLite: " + e.getMessage());
        }

        String createTableSql = "CREATE TABLE IF NOT EXISTS player_stats (" +
                     "uuid TEXT PRIMARY KEY," +
                     "last_name TEXT," +
                     "skin_texture TEXT," +
                     "total_kills INTEGER NOT NULL DEFAULT 0," +
                     "invasions_played INTEGER NOT NULL DEFAULT 0," +
                     "invasions_survived INTEGER NOT NULL DEFAULT 0," +
                     "highest_wave INTEGER NOT NULL DEFAULT 0," +
                     "bosses_killed INTEGER NOT NULL DEFAULT 0," +
                     "revives_given INTEGER NOT NULL DEFAULT 0);";

        try (Connection conn = DriverManager.getConnection(url);
             PreparedStatement stmt = conn.prepareStatement(createTableSql)) {
            stmt.execute();
            
            // Migración segura para bases de datos existentes de versiones previas
            addColumnIfNotExists(conn, "last_name", "TEXT");
            addColumnIfNotExists(conn, "skin_texture", "TEXT");
            addColumnIfNotExists(conn, "highest_wave", "INTEGER NOT NULL DEFAULT 0");
            addColumnIfNotExists(conn, "bosses_killed", "INTEGER NOT NULL DEFAULT 0");
            addColumnIfNotExists(conn, "revives_given", "INTEGER NOT NULL DEFAULT 0");

            createLeaderboardIndexes(conn);

            plugin.getLogger().info("Base de datos SQLite inicializada y migrada correctamente (WAL Mode).");
        } catch (SQLException e) {
            plugin.getLogger().severe("Error inicializando la base de datos: " + e.getMessage());
        }

        scheduleLegacyNameBackfill();
    }

    private void createLeaderboardIndexes(Connection conn) {
        String[] indexes = {
            "CREATE INDEX IF NOT EXISTS idx_player_stats_total_kills ON player_stats(total_kills DESC, invasions_survived DESC, highest_wave DESC, uuid ASC);",
            "CREATE INDEX IF NOT EXISTS idx_player_stats_invasions_survived ON player_stats(invasions_survived DESC, total_kills DESC, highest_wave DESC, uuid ASC);",
            "CREATE INDEX IF NOT EXISTS idx_player_stats_highest_wave ON player_stats(highest_wave DESC, total_kills DESC, invasions_survived DESC, uuid ASC);",
            "CREATE INDEX IF NOT EXISTS idx_player_stats_bosses_killed ON player_stats(bosses_killed DESC, total_kills DESC, invasions_survived DESC, highest_wave DESC, uuid ASC);",
            "CREATE INDEX IF NOT EXISTS idx_player_stats_revives_given ON player_stats(revives_given DESC, total_kills DESC, invasions_survived DESC, highest_wave DESC, uuid ASC);"
        };
        try (Statement stmt = conn.createStatement()) {
            for (String idxSql : indexes) {
                stmt.execute(idxSql);
            }
        } catch (SQLException e) {
            plugin.getLogger().warning("Aviso creando índices de ranking SQLite: " + e.getMessage());
        }
    }

    /**
     * Backfill único no bloqueante para filas existentes con last_name = NULL usando solo la caché local de OfflinePlayer.
     */
    private void scheduleLegacyNameBackfill() {
        readExecutor.submit(() -> {
            List<UUID> missingUuids = new ArrayList<>();
            String query = "SELECT uuid FROM player_stats WHERE last_name IS NULL OR last_name = '';";
            try (Connection conn = openReadConnection();
                 PreparedStatement stmt = conn.prepareStatement(query);
                 ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    try {
                        missingUuids.add(UUID.fromString(rs.getString("uuid")));
                    } catch (IllegalArgumentException ignored) {}
                }
            } catch (SQLException e) {
                plugin.getLogger().warning("No se pudo consultar UUIDs sin nombre para backfill: " + e.getMessage());
                return;
            }

            if (missingUuids.isEmpty() || !plugin.isEnabled()) {
                return;
            }

            Bukkit.getScheduler().runTask(plugin, () -> {
                Map<UUID, String> resolved = new HashMap<>();
                for (UUID uuid : missingUuids) {
                    OfflinePlayer off = Bukkit.getOfflinePlayer(uuid);
                    String name = off.getName();
                    if (name != null && !name.isBlank()) {
                        resolved.put(uuid, name);
                    }
                }
                if (resolved.isEmpty()) {
                    return;
                }
                writeExecutor.submit(() -> {
                    String updateSql = "UPDATE player_stats SET last_name = ? WHERE uuid = ? AND (last_name IS NULL OR last_name = '');";
                    try {
                        Connection conn = getOrOpenWriteConnection();
                        boolean prevAutoCommit = conn.getAutoCommit();
                        conn.setAutoCommit(false);
                        try (PreparedStatement ps = conn.prepareStatement(updateSql)) {
                            for (Map.Entry<UUID, String> entry : resolved.entrySet()) {
                                ps.setString(1, entry.getValue());
                                ps.setString(2, entry.getKey().toString());
                                ps.addBatch();
                            }
                            ps.executeBatch();
                            conn.commit();
                        } catch (SQLException ex) {
                            conn.rollback();
                            throw ex;
                        } finally {
                            conn.setAutoCommit(prevAutoCommit);
                        }
                        plugin.getLogger().info("Backfill de nombres SQLite completado para " + resolved.size() + " jugadores históricos.");
                    } catch (SQLException e) {
                        plugin.getLogger().warning("Error en backfill de nombres SQLite: " + e.getMessage());
                    }
                });
            });
        });
    }

    private void addColumnIfNotExists(Connection conn, String column, String definition) {
        try (PreparedStatement stmt = conn.prepareStatement("ALTER TABLE player_stats ADD COLUMN " + column + " " + definition + ";")) {
            stmt.execute();
        } catch (SQLException ignored) {
            // La columna ya existía en la tabla
        }
    }

    public void addGlobalKillAsync(UUID uuid) {
        addGlobalKillAsync(uuid, null, null);
    }

    public void addGlobalKillAsync(UUID uuid, String lastName, String skinTexture) {
        writeExecutor.submit(() -> {
            String sql = "INSERT INTO player_stats(uuid, last_name, skin_texture, total_kills) VALUES(?, ?, ?, 1) " +
                         "ON CONFLICT(uuid) DO UPDATE SET total_kills = total_kills + 1, " +
                         "last_name = COALESCE(excluded.last_name, player_stats.last_name), " +
                         "skin_texture = COALESCE(excluded.skin_texture, player_stats.skin_texture);";
            executeIdentityUpdate(sql, uuid.toString(), lastName, skinTexture);
        });
    }

    public void addBossKillAsync(UUID uuid) {
        addBossKillAsync(uuid, null, null);
    }

    public void addBossKillAsync(UUID uuid, String lastName, String skinTexture) {
        writeExecutor.submit(() -> {
            String sql = "INSERT INTO player_stats(uuid, last_name, skin_texture, bosses_killed) VALUES(?, ?, ?, 1) " +
                         "ON CONFLICT(uuid) DO UPDATE SET bosses_killed = bosses_killed + 1, " +
                         "last_name = COALESCE(excluded.last_name, player_stats.last_name), " +
                         "skin_texture = COALESCE(excluded.skin_texture, player_stats.skin_texture);";
            executeIdentityUpdate(sql, uuid.toString(), lastName, skinTexture);
        });
    }

    public void addInvasionPlayedAsync(UUID uuid) {
        addInvasionPlayedAsync(uuid, null, null);
    }

    public void addInvasionPlayedAsync(UUID uuid, String lastName, String skinTexture) {
        writeExecutor.submit(() -> {
            String sql = "INSERT INTO player_stats(uuid, last_name, skin_texture, invasions_played) VALUES(?, ?, ?, 1) " +
                         "ON CONFLICT(uuid) DO UPDATE SET invasions_played = invasions_played + 1, " +
                         "last_name = COALESCE(excluded.last_name, player_stats.last_name), " +
                         "skin_texture = COALESCE(excluded.skin_texture, player_stats.skin_texture);";
            executeIdentityUpdate(sql, uuid.toString(), lastName, skinTexture);
        });
    }

    public void addInvasionSurvivedAsync(UUID uuid) {
        addInvasionSurvivedAsync(uuid, null, null);
    }

    public void addInvasionSurvivedAsync(UUID uuid, String lastName, String skinTexture) {
        writeExecutor.submit(() -> {
            String sql = "INSERT INTO player_stats(uuid, last_name, skin_texture, invasions_survived) VALUES(?, ?, ?, 1) " +
                         "ON CONFLICT(uuid) DO UPDATE SET invasions_survived = invasions_survived + 1, " +
                         "last_name = COALESCE(excluded.last_name, player_stats.last_name), " +
                         "skin_texture = COALESCE(excluded.skin_texture, player_stats.skin_texture);";
            executeIdentityUpdate(sql, uuid.toString(), lastName, skinTexture);
        });
    }

    private Connection getOrOpenWriteConnection() throws SQLException {
        if (writeConnection == null || writeConnection.isClosed() || !writeConnection.isValid(1)) {
            if (writeConnection != null) {
                try { writeConnection.close(); } catch (SQLException ignored) {}
            }
            writeConnection = DriverManager.getConnection(url);
            try (Statement pragmaStmt = writeConnection.createStatement()) {
                pragmaStmt.execute("PRAGMA busy_timeout=5000;");
            }
        }
        return writeConnection;
    }

    private Connection openReadConnection() throws SQLException {
        Connection conn = DriverManager.getConnection(url);
        try (Statement pragmaStmt = conn.createStatement()) {
            pragmaStmt.execute("PRAGMA busy_timeout=5000;");
        }
        return conn;
    }

    public void updateHighestWaveAsync(UUID uuid, int wave) {
        updateHighestWaveAsync(uuid, null, null, wave);
    }

    public void updateHighestWaveAsync(UUID uuid, String lastName, String skinTexture, int wave) {
        writeExecutor.submit(() -> {
            String sql = "INSERT INTO player_stats(uuid, last_name, skin_texture, highest_wave) VALUES(?, ?, ?, ?) " +
                         "ON CONFLICT(uuid) DO UPDATE SET highest_wave = MAX(highest_wave, ?), " +
                         "last_name = COALESCE(excluded.last_name, player_stats.last_name), " +
                         "skin_texture = COALESCE(excluded.skin_texture, player_stats.skin_texture);";
            try (PreparedStatement stmt = getOrOpenWriteConnection().prepareStatement(sql)) {
                stmt.setString(1, uuid.toString());
                stmt.setString(2, lastName);
                stmt.setString(3, skinTexture);
                stmt.setInt(4, wave);
                stmt.setInt(5, wave);
                stmt.executeUpdate();
            } catch (SQLException e) {
                plugin.getLogger().severe("Error actualizando ronda máxima para " + uuid + ": " + e.getMessage());
            }
        });
    }

    public void addReviveGivenAsync(UUID uuid) {
        addReviveGivenAsync(uuid, null, null);
    }

    public void addReviveGivenAsync(UUID uuid, String lastName, String skinTexture) {
        writeExecutor.submit(() -> {
            String sql = "INSERT INTO player_stats(uuid, last_name, skin_texture, revives_given) VALUES(?, ?, ?, 1) " +
                         "ON CONFLICT(uuid) DO UPDATE SET revives_given = revives_given + 1, " +
                         "last_name = COALESCE(excluded.last_name, player_stats.last_name), " +
                         "skin_texture = COALESCE(excluded.skin_texture, player_stats.skin_texture);";
            executeIdentityUpdate(sql, uuid.toString(), lastName, skinTexture);
        });
    }

    /**
     * Actualiza nombre y textura solo si el jugador ya tiene fila en player_stats (evita filas con estadísticas en 0).
     */
    public void updatePlayerIdentityIfExistsAsync(UUID uuid, String lastName, String skinTexture) {
        if ((lastName == null || lastName.isBlank()) && (skinTexture == null || skinTexture.isBlank())) {
            return;
        }
        writeExecutor.submit(() -> {
            String sql = "UPDATE player_stats SET last_name = COALESCE(?, last_name), skin_texture = COALESCE(?, skin_texture) WHERE uuid = ?;";
            try (PreparedStatement stmt = getOrOpenWriteConnection().prepareStatement(sql)) {
                stmt.setString(1, lastName);
                stmt.setString(2, skinTexture);
                stmt.setString(3, uuid.toString());
                stmt.executeUpdate();
            } catch (SQLException e) {
                plugin.getLogger().warning("Error actualizando identidad SQLite para " + uuid + ": " + e.getMessage());
            }
        });
    }

    public CompletableFuture<PlayerStats> getPlayerStatsAsync(UUID uuid) {
        return CompletableFuture.supplyAsync(() -> {
            String sql = "SELECT last_name, skin_texture, total_kills, invasions_played, invasions_survived, highest_wave, bosses_killed, revives_given " +
                         "FROM player_stats WHERE uuid = ?";
            try (Connection conn = openReadConnection();
                 PreparedStatement stmt = conn.prepareStatement(sql)) {
                stmt.setString(1, uuid.toString());
                try (ResultSet rs = stmt.executeQuery()) {
                    if (rs.next()) {
                        return new PlayerStats(
                            uuid,
                            rs.getString("last_name"),
                            rs.getString("skin_texture"),
                            rs.getInt("total_kills"),
                            rs.getInt("invasions_played"),
                            rs.getInt("invasions_survived"),
                            rs.getInt("highest_wave"),
                            rs.getInt("bosses_killed"),
                            rs.getInt("revives_given")
                        );
                    }
                    return new PlayerStats(uuid, 0, 0, 0, 0, 0, 0);
                }
            } catch (SQLException e) {
                throw new RuntimeException(e);
            }
        }, readExecutor);
    }

    public CompletableFuture<Integer> getTotalKillsAsync(UUID uuid) {
        return CompletableFuture.supplyAsync(() -> {
            String sql = "SELECT total_kills FROM player_stats WHERE uuid = ?";
            try (Connection conn = openReadConnection();
                 PreparedStatement stmt = conn.prepareStatement(sql)) {
                stmt.setString(1, uuid.toString());
                try (ResultSet rs = stmt.executeQuery()) {
                    if (rs.next()) {
                        return rs.getInt("total_kills");
                    }
                    return 0;
                }
            } catch (SQLException e) {
                throw new RuntimeException(e);
            }
        }, readExecutor);
    }

    public CompletableFuture<Map<String, List<LeaderboardEntry>>> fetchAllTopLeaderboardsAsync(int limit) {
        return CompletableFuture.supplyAsync(() -> {
            Map<String, List<LeaderboardEntry>> result = new HashMap<>();
            try (Connection conn = openReadConnection()) {
                for (String column : ALLOWED_RANK_COLUMNS) {
                    result.put(column, queryTopSync(conn, column, limit));
                }
            } catch (SQLException e) {
                throw new RuntimeException("Error leyendo snapshots globales de SQLite", e);
            }
            return result;
        }, readExecutor);
    }

    private List<LeaderboardEntry> queryTopSync(Connection conn, String column, int limit) throws SQLException {
        if (!ALLOWED_RANK_COLUMNS.contains(column)) {
            throw new IllegalArgumentException("Columna de ranking no permitida: " + column);
        }
        String sql = "SELECT uuid, last_name, skin_texture, " + column + " AS metric_val, total_kills, invasions_survived, highest_wave " +
                     "FROM player_stats " +
                     "WHERE " + column + " > 0 " +
                     "ORDER BY " + column + " DESC, total_kills DESC, invasions_survived DESC, highest_wave DESC, uuid ASC " +
                     "LIMIT ?";
        List<LeaderboardEntry> entries = new ArrayList<>();
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, limit);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    UUID uuid;
                    try {
                        uuid = UUID.fromString(rs.getString("uuid"));
                    } catch (IllegalArgumentException ignored) {
                        continue;
                    }
                    entries.add(new LeaderboardEntry(
                        uuid,
                        rs.getString("last_name"),
                        rs.getString("skin_texture"),
                        rs.getInt("metric_val"),
                        rs.getInt("total_kills"),
                        rs.getInt("invasions_survived"),
                        rs.getInt("highest_wave")
                    ));
                }
            }
        }
        return List.copyOf(entries);
    }

    private void executeIdentityUpdate(String sql, String uuidStr, String lastName, String skinTexture) {
        try (PreparedStatement stmt = getOrOpenWriteConnection().prepareStatement(sql)) {
            stmt.setString(1, uuidStr);
            stmt.setString(2, lastName);
            stmt.setString(3, skinTexture);
            stmt.executeUpdate();
        } catch (SQLException e) {
            plugin.getLogger().severe("Error ejecutando update SQL en player_stats: " + e.getMessage());
        }
    }

    public void shutdown() {
        writeExecutor.shutdown();
        readExecutor.shutdown();
        try {
            if (!writeExecutor.awaitTermination(5, TimeUnit.SECONDS)) {
                writeExecutor.shutdownNow();
            }
            if (!readExecutor.awaitTermination(2, TimeUnit.SECONDS)) {
                readExecutor.shutdownNow();
            }
        } catch (InterruptedException e) {
            writeExecutor.shutdownNow();
            readExecutor.shutdownNow();
            Thread.currentThread().interrupt();
        } finally {
            if (writeConnection != null) {
                try { writeConnection.close(); } catch (SQLException ignored) {}
                writeConnection = null;
            }
        }
    }
}
