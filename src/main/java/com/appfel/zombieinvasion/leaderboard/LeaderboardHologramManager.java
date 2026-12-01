package com.appfel.zombieinvasion.leaderboard;

import com.appfel.zombieinvasion.ZombieInvasionPlugin;
import com.appfel.zombieinvasion.database.DatabaseManager;
import com.appfel.zombieinvasion.invasion.InvasionKeys;
import com.appfel.zombieinvasion.utils.ColorUtil;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.UUID;

/**
 * Gestor de un único holograma nativo TextDisplay rotativo para Top Global.
 * Persiste coordenadas en leaderboards.yml, usa setPersistent(false) y solo opera cuando el chunk está cargado.
 */
public class LeaderboardHologramManager implements Listener {

    public static final String HOLOGRAM_TAG = "TOP_GLOBAL";

    private final ZombieInvasionPlugin plugin;
    private final StatsCacheService statsCache;
    private final File file;
    private YamlConfiguration config;

    private String worldName;
    private double x;
    private double y;
    private double z;
    private boolean configured;
    private int rotationSeconds = 15;

    private LeaderboardCategory currentCategory = LeaderboardCategory.KILLS;
    private UUID spawnedEntityId;
    private BukkitTask rotationTask;

    public LeaderboardHologramManager(ZombieInvasionPlugin plugin, StatsCacheService statsCache) {
        this.plugin = plugin;
        this.statsCache = statsCache;
        this.file = new File(plugin.getDataFolder(), "leaderboards.yml");
    }

    public void loadAndStart() {
        loadConfig();
        ensureSpawnedIfChunkLoaded();
        restartRotationTask();
    }

    public void cleanup() {
        if (rotationTask != null) {
            rotationTask.cancel();
            rotationTask = null;
        }
        despawnCurrentEntity();
    }

    public void setLocation(Location loc) {
        if (loc == null || loc.getWorld() == null) {
            return;
        }
        despawnCurrentEntity();
        this.worldName = loc.getWorld().getName();
        this.x = loc.getX();
        this.y = loc.getY();
        this.z = loc.getZ();
        this.configured = true;
        saveConfig();
        ensureSpawnedIfChunkLoaded();
    }

    public boolean removeLocation() {
        boolean existed = configured;
        this.configured = false;
        this.worldName = null;
        despawnCurrentEntity();
        saveConfig();
        return existed;
    }

    public void setRotationSeconds(int seconds) {
        this.rotationSeconds = Math.max(5, Math.min(300, seconds));
        saveConfig();
        restartRotationTask();
    }

    public boolean isConfigured() {
        return configured;
    }

    public String getStatusSummary() {
        if (!configured) {
            return "No configurado";
        }
        return String.format("%s (%.1f, %.1f, %.1f) | Rotación: %ds | Categoría actual: %s",
            worldName, x, y, z, rotationSeconds, currentCategory.displayName());
    }

    @EventHandler
    public void onChunkLoad(ChunkLoadEvent event) {
        if (!configured || worldName == null) {
            return;
        }
        if (!event.getWorld().getName().equals(worldName)) {
            return;
        }
        int targetChunkX = ((int) Math.floor(x)) >> 4;
        int targetChunkZ = ((int) Math.floor(z)) >> 4;
        if (event.getChunk().getX() == targetChunkX && event.getChunk().getZ() == targetChunkZ) {
            ensureSpawnedIfChunkLoaded();
        }
    }

    @EventHandler
    public void onWorldLoad(WorldLoadEvent event) {
        if (configured && event.getWorld().getName().equals(worldName)) {
            ensureSpawnedIfChunkLoaded();
        }
    }

    private void restartRotationTask() {
        if (rotationTask != null) {
            rotationTask.cancel();
        }
        long periodTicks = rotationSeconds * 20L;
        rotationTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!configured) {
                return;
            }
            currentCategory = currentCategory.next();
            updateTextIfLoaded();
        }, periodTicks, periodTicks);
    }

    private void ensureSpawnedIfChunkLoaded() {
        if (!configured || worldName == null) {
            return;
        }
        World world = Bukkit.getWorld(worldName);
        if (world == null) {
            return;
        }
        int chunkX = ((int) Math.floor(x)) >> 4;
        int chunkZ = ((int) Math.floor(z)) >> 4;
        if (!world.isChunkLoaded(chunkX, chunkZ)) {
            return;
        }

        TextDisplay existing = resolveValidEntity();
        if (existing != null) {
            existing.text(buildDisplayText(currentCategory));
            return;
        }

        Location loc = new Location(world, x, y, z);
        // Limpiar cualquier remanente cercano etiquetado como TOP_GLOBAL
        for (Entity nearby : world.getNearbyEntities(loc, 1.5, 2.0, 1.5)) {
            if (nearby instanceof TextDisplay td && HOLOGRAM_TAG.equals(td.getPersistentDataContainer().get(InvasionKeys.HOLOGRAM_TYPE, PersistentDataType.STRING))) {
                td.remove();
            }
        }

        TextDisplay spawned = world.spawn(loc, TextDisplay.class, td -> {
            td.setPersistent(false);
            td.setBillboard(Display.Billboard.CENTER);
            td.setShadowed(true);
            td.setDefaultBackground(false);
            td.setBackgroundColor(Color.fromARGB(165, 12, 14, 22));
            td.setViewRange(0.75f);
            td.getPersistentDataContainer().set(InvasionKeys.HOLOGRAM_TYPE, PersistentDataType.STRING, HOLOGRAM_TAG);
            td.text(buildDisplayText(currentCategory));
        });
        this.spawnedEntityId = spawned.getUniqueId();
    }

    private void updateTextIfLoaded() {
        if (!configured || worldName == null) {
            return;
        }
        World world = Bukkit.getWorld(worldName);
        if (world == null) {
            return;
        }
        int chunkX = ((int) Math.floor(x)) >> 4;
        int chunkZ = ((int) Math.floor(z)) >> 4;
        if (!world.isChunkLoaded(chunkX, chunkZ)) {
            return;
        }
        TextDisplay td = resolveValidEntity();
        if (td == null) {
            ensureSpawnedIfChunkLoaded();
            return;
        }
        td.text(buildDisplayText(currentCategory));
    }

    private TextDisplay resolveValidEntity() {
        if (spawnedEntityId == null) {
            return null;
        }
        Entity ent = Bukkit.getEntity(spawnedEntityId);
        if (ent instanceof TextDisplay td && td.isValid()) {
            return td;
        }
        spawnedEntityId = null;
        return null;
    }

    private void despawnCurrentEntity() {
        if (spawnedEntityId != null) {
            Entity ent = Bukkit.getEntity(spawnedEntityId);
            if (ent != null) {
                ent.remove();
            }
            spawnedEntityId = null;
        }
    }

    private Component buildDisplayText(LeaderboardCategory category) {
        StringBuilder sb = new StringBuilder();
        sb.append("<gradient:#f7971e:#ffd200><b>☠ TOP GLOBAL INVASIÓN ☠</b></gradient>\n");
        sb.append(category.miniMessageTitle()).append("\n");
        sb.append("<dark_gray>▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬</dark_gray>\n");

        List<DatabaseManager.LeaderboardEntry> entries = statsCache.getTop(category);
        if (entries.isEmpty()) {
            sb.append("<gray>Sin registros históricos todavía</gray>\n");
        } else {
            for (int i = 0; i < entries.size(); i++) {
                DatabaseManager.LeaderboardEntry e = entries.get(i);
                int pos = i + 1;
                String posTag = switch (pos) {
                    case 1 -> "<gold><b>#1</b></gold>";
                    case 2 -> "<gray><b>#2</b></gray>";
                    case 3 -> "<#cd7f32><b>#3</b></#cd7f32>";
                    default -> "<dark_gray>#" + pos + "</dark_gray>";
                };
                sb.append(posTag)
                  .append(" <white>").append(e.displayName()).append("</white> ")
                  .append("<dark_gray>-</dark_gray> <yellow><b>").append(e.value()).append("</b></yellow>\n");
            }
        }
        sb.append("<dark_gray>▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬</dark_gray>\n");
        sb.append("<gray>Usa <aqua>/invasion top</aqua> para ver todas las categorías</gray>");
        return ColorUtil.parse(sb.toString());
    }

    private void loadConfig() {
        if (!file.exists()) {
            this.config = new YamlConfiguration();
            this.configured = false;
            this.rotationSeconds = 15;
            saveConfig();
            return;
        }
        this.config = YamlConfiguration.loadConfiguration(file);
        this.rotationSeconds = Math.max(5, Math.min(300, config.getInt("rotation-seconds", 15)));
        this.configured = config.getBoolean("hologram.enabled", false);
        this.worldName = config.getString("hologram.world", null);
        this.x = config.getDouble("hologram.x", 0.0);
        this.y = config.getDouble("hologram.y", 0.0);
        this.z = config.getDouble("hologram.z", 0.0);
        if (this.worldName == null || this.worldName.isBlank()) {
            this.configured = false;
        }
    }

    private void saveConfig() {
        if (this.config == null) {
            this.config = new YamlConfiguration();
        }
        config.set("rotation-seconds", rotationSeconds);
        config.set("hologram.enabled", configured);
        config.set("hologram.world", worldName);
        config.set("hologram.x", x);
        config.set("hologram.y", y);
        config.set("hologram.z", z);
        try {
            config.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("No se pudo guardar leaderboards.yml: " + e.getMessage());
        }
    }
}
