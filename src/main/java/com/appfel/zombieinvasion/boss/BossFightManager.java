package com.appfel.zombieinvasion.boss;

import com.appfel.zombieinvasion.ZombieInvasionPlugin;
import com.appfel.zombieinvasion.invasion.ArenaData;
import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.scheduler.BukkitTask;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Gestor central de Combates de Jefes Cinematográficos en Java 25.
 */
public class BossFightManager {

    private final ZombieInvasionPlugin plugin;
    private final Map<UUID, BossController> activeBosses = new ConcurrentHashMap<>();

    public BossFightManager(ZombieInvasionPlugin plugin) {
        this.plugin = plugin;
    }

    public void registerBoss(LivingEntity boss, int round, ArenaData arena) {
        if (boss == null) return;
        BossController prev = activeBosses.remove(boss.getUniqueId());
        if (prev != null) {
            prev.cleanup();
        }
        BossController controller = new BossController(boss, round, arena);
        activeBosses.put(boss.getUniqueId(), controller);
        controller.start(plugin, this);
    }

    public void unregisterBoss(UUID bossId) {
        if (bossId == null) return;
        BossController controller = activeBosses.remove(bossId);
        if (controller != null) {
            controller.cleanup();
        }
    }

    public boolean isBoss(UUID entityId) {
        return entityId != null && activeBosses.containsKey(entityId);
    }

    public BossController getController(UUID bossId) {
        return bossId != null ? activeBosses.get(bossId) : null;
    }

    public void registerActiveTask(UUID bossId, BukkitTask task) {
        if (bossId == null || task == null) return;
        BossController controller = activeBosses.get(bossId);
        if (controller != null) {
            controller.registerAttackTask(task);
        } else {
            task.cancel();
        }
    }

    /**
     * Evalúa el daño infligido a un Boss para transicionar de fase cuando llega al 50% de vida.
     * Retorna el daño permitido.
     */
    public double processBossDamage(LivingEntity boss, double attemptedDamage, Entity damager) {
        if (boss == null) return attemptedDamage;
        BossController controller = activeBosses.get(boss.getUniqueId());
        if (controller == null) return attemptedDamage;

        if (!controller.isPhase2Triggered()) {
            double currentHp = boss.getHealth();
            double halfHp = controller.getMaxHealth() * 0.5;

            if (currentHp - attemptedDamage <= halfHp) {
                double clampedDamage = Math.max(0.0, currentHp - halfHp);
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (boss.isValid() && !boss.isDead()) {
                        controller.triggerPhase2(plugin, this);
                    }
                });
                return clampedDamage;
            }
        }

        return attemptedDamage;
    }

    public void cleanup() {
        for (BossController controller : activeBosses.values()) {
            controller.cleanup();
        }
        activeBosses.clear();
    }
}
