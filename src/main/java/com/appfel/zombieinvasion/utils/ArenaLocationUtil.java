package com.appfel.zombieinvasion.utils;

import com.appfel.zombieinvasion.ZombieInvasionPlugin;
import com.appfel.zombieinvasion.invasion.ArenaData;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Utilidad especializada en resolver ubicaciones seguras de spawn y suelo dentro de la arena.
 * Protegido contra techos y techumbres para evitar que entidades o recompensas aparezcan fuera del campo de batalla.
 */
public final class ArenaLocationUtil {

    private ArenaLocationUtil() {}

    public static Location getSafeSpawnLocation(ZombieInvasionPlugin plugin, ArenaData arena, Location center, double radius) {
        List<String> spawns = plugin.getConfig().getStringList("settings.arena.zombie-spawns");
        if (spawns != null && !spawns.isEmpty()) {
            String spawnStr = spawns.get(ThreadLocalRandom.current().nextInt(spawns.size()));
            Location configured = parseSpawnLocation(spawnStr);
            if (configured != null) {
                Location jittered = applySafeJitter(configured, 0.7);
                if (isWalkable(jittered) && (arena == null || arena.isInside(jittered))) {
                    return jittered;
                }
                return configured;
            }
        }

        if (center == null || center.getWorld() == null) return null;
        World world = center.getWorld();

        ThreadLocalRandom rng = ThreadLocalRandom.current();
        double angle = rng.nextDouble() * 2 * Math.PI;
        double r = rng.nextDouble() * Math.max(2.0, radius * 0.75);
        double x = center.getX() + (r * Math.cos(angle));
        double z = center.getZ() + (r * Math.sin(angle));

        return findGroundUnderCeiling(world, x, z, center.getY(), arena);
    }

    public static Location parseSpawnLocation(String spawnStr) {
        if (spawnStr == null || spawnStr.isBlank()) return null;
        String[] parts = spawnStr.split(",");
        if (parts.length >= 4) {
            World w = Bukkit.getWorld(parts[0].trim());
            if (w != null) {
                try {
                    return new Location(
                        w,
                        Double.parseDouble(parts[1].trim()),
                        Double.parseDouble(parts[2].trim()),
                        Double.parseDouble(parts[3].trim())
                    );
                } catch (NumberFormatException ignored) {}
            }
        }
        return null;
    }

    public static Location findGroundUnderCeiling(World world, double x, double z, double refY, ArenaData arena) {
        if (world == null) return null;
        int blockX = (int) Math.floor(x);
        int blockZ = (int) Math.floor(z);
        int baseRefY = (int) Math.floor(refY);

        double maxUp = arena != null ? arena.heightUp() : 20.0;
        double maxDown = arena != null ? arena.heightDown() : 10.0;

        int ceilingY = -1;
        int maxCeilingScan = Math.min(world.getMaxHeight() - 1, baseRefY + (int) maxUp);
        for (int y = baseRefY + 2; y <= maxCeilingScan; y++) {
            Block b = world.getBlockAt(blockX, y, blockZ);
            if (isSolidCeiling(b)) {
                ceilingY = y;
                break;
            }
        }

        int startScanY = (ceilingY != -1) ? (ceilingY - 1) : (baseRefY + 1);
        int minScanY = Math.max(world.getMinHeight(), baseRefY - (int) maxDown);

        for (int y = startScanY; y >= minScanY; y--) {
            Block floorBlock = world.getBlockAt(blockX, y, blockZ);
            if (floorBlock.getType().isSolid()) {
                Block above1 = world.getBlockAt(blockX, y + 1, blockZ);
                Block above2 = world.getBlockAt(blockX, y + 2, blockZ);

                if (isPassable(above1) && isPassable(above2)) {
                    if (ceilingY != -1 && (y + 2) >= ceilingY) {
                        continue;
                    }
                    return new Location(world, x, y + 1.0, z);
                }
            }
        }

        return new Location(world, x, refY, z);
    }

    public static Location getSafeFloorAt(Location loc, ArenaData arena) {
        if (loc == null || loc.getWorld() == null) return loc;
        return findGroundUnderCeiling(loc.getWorld(), loc.getX(), loc.getZ(), loc.getY(), arena);
    }

    public static Location getSafeFloorAt(Location loc) {
        return getSafeFloorAt(loc, null);
    }

    private static boolean isSolidCeiling(Block block) {
        if (block == null) return false;
        Material type = block.getType();
        return type.isSolid() && !type.isAir() && type != Material.BARRIER && !type.name().contains("AIR");
    }

    public static boolean isPassable(Block block) {
        if (block == null) return true;
        Material mat = block.getType();
        return !mat.isSolid() || mat.isAir();
    }

    public static boolean isWalkable(Location loc) {
        if (loc == null || loc.getWorld() == null) return false;
        Block floor = loc.clone().subtract(0, 0.5, 0).getBlock();
        Block feet = loc.getBlock();
        Block head = loc.clone().add(0, 1.0, 0).getBlock();
        return floor.getType().isSolid() && isPassable(feet) && isPassable(head);
    }

    private static Location applySafeJitter(Location origin, double maxOffset) {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        double dx = (rng.nextDouble() - 0.5) * (maxOffset * 2.0);
        double dz = (rng.nextDouble() - 0.5) * (maxOffset * 2.0);
        return origin.clone().add(dx, 0, dz);
    }
}
