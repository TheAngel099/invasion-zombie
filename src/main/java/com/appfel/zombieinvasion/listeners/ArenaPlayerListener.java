package com.appfel.zombieinvasion.listeners;

import com.appfel.zombieinvasion.ZombieInvasionPlugin;
import com.appfel.zombieinvasion.invasion.ArenaData;
import com.appfel.zombieinvasion.invasion.ReviveBeacon;
import com.appfel.zombieinvasion.invasion.ReviveManager;
import com.appfel.zombieinvasion.utils.ColorUtil;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.potion.PotionEffectType;

/**
 * Listener modular especializado en el ciclo de vida, reaparición, desconexión y límites espaciales del jugador.
 */
public class ArenaPlayerListener implements Listener {

    private final ZombieInvasionPlugin plugin;

    public ArenaPlayerListener(ZombieInvasionPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerDeath(PlayerDeathEvent event) {
        Player p = event.getEntity();
        p.setInvisible(false);
        p.removePotionEffect(PotionEffectType.INVISIBILITY);

        event.getDrops().removeIf(plugin.getInvasionManager()::isInvasionItem);

        if (!plugin.getInvasionManager().isInvasionActive()) return;

        if (plugin.getInvasionManager().isAliveParticipant(p)) {
            event.setKeepInventory(true);
            event.setKeepLevel(true);
            event.getDrops().clear();
            event.setDroppedExp(0);

            plugin.getInvasionManager().handlePlayerDeath(p);

            if (plugin.getInvasionManager().hasRemainingLives(p) || plugin.getInvasionManager().isSpectator(p)) {
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    if (p.isOnline() && p.isDead()) {
                        p.spigot().respawn();
                    }
                }, 2L);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlayerDeathSafety(PlayerDeathEvent event) {
        if (!plugin.getInvasionManager().isInvasionActive()) return;
        Player p = event.getEntity();
        if (plugin.getInvasionManager().isAliveParticipant(p) || plugin.getInvasionManager().isSpectator(p)) {
            event.setKeepInventory(true);
            event.setKeepLevel(true);
            event.getDrops().clear();
            event.setDroppedExp(0);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlayerRespawn(PlayerRespawnEvent event) {
        Player p = event.getPlayer();
        p.setInvisible(false);
        p.removePotionEffect(PotionEffectType.INVISIBILITY);

        if (plugin.getInvasionManager().isInvasionActive()) {
            if (plugin.getInvasionManager().hasRemainingLives(p)) {
                Location spawnLoc = plugin.getInvasionManager().getArenaSpawnLocation();
                if (spawnLoc != null) {
                    event.setRespawnLocation(spawnLoc);
                    Bukkit.getScheduler().runTaskLater(plugin, () -> {
                        if (p.isOnline() && plugin.getInvasionManager().isInvasionActive() && plugin.getInvasionManager().hasRemainingLives(p)) {
                            p.teleport(spawnLoc);
                            if (plugin.getRoundModifierManager() != null) {
                                plugin.getRoundModifierManager().reapplyTrackedPotionEffects(p);
                            }
                        }
                    }, 1L);
                }
            } else if (plugin.getInvasionManager().isSpectator(p)) {
                ReviveBeacon beacon = plugin.getInvasionManager().getReviveManager().getBeaconByPlayer(p.getUniqueId());
                Location specLoc = (beacon != null) ? beacon.getLocation().clone().add(0, 1.5, 0) : plugin.getInvasionManager().getArenaSpawnLocation();
                if (specLoc != null) {
                    event.setRespawnLocation(specLoc);
                    Bukkit.getScheduler().runTaskLater(plugin, () -> {
                        if (p.isOnline() && plugin.getInvasionManager().isSpectator(p)) {
                            p.setGameMode(GameMode.SPECTATOR);
                            p.teleport(specLoc);
                        }
                    }, 1L);
                }
            } else {
                plugin.getInvasionManager().clearPlayerInvasionItems(p);
            }
        } else {
            plugin.getInvasionManager().clearPlayerInvasionItems(p);
        }

        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline()) {
                p.setInvisible(false);
                p.removePotionEffect(PotionEffectType.INVISIBILITY);
                plugin.getInvasionManager().refreshPlayerVisibility(p);
            }
        }, 3L);
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        p.setInvisible(false);
        p.removePotionEffect(PotionEffectType.INVISIBILITY);

        if (p.getGameMode() == GameMode.SPECTATOR && !plugin.getInvasionManager().isSpectator(p)) {
            p.setGameMode(GameMode.SURVIVAL);
        }

        plugin.getInvasionManager().clearPlayerInvasionItems(p);
        plugin.getStatsCacheService().onPlayerJoin(p);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline()) {
                plugin.getInvasionManager().refreshPlayerVisibility(p);
            }
        }, 5L);
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        Player p = event.getPlayer();
        if (plugin.getInvasionManager().isSpectator(p)) {
            plugin.getInvasionManager().getReviveManager().removeSpectator(p);
        }
        if (p.getGameMode() == GameMode.SPECTATOR) {
            p.setGameMode(GameMode.SURVIVAL);
        }
        plugin.getInvasionManager().clearPlayerInvasionItems(p);
        plugin.getInvasionManager().handlePlayerLeave(p, false, "Has salido del servidor.");
        plugin.getStatsCacheService().onPlayerQuit(p.getUniqueId());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerMove(PlayerMoveEvent event) {
        Location to = event.getTo();
        Location from = event.getFrom();
        if (from.getBlockX() == to.getBlockX() &&
            from.getBlockY() == to.getBlockY() &&
            from.getBlockZ() == to.getBlockZ()) {
            return;
        }

        ArenaData arena = plugin.getInvasionManager().getArenaData();
        if (arena == null || arena.toLocation() == null) return;

        if (to.getWorld() == null || !to.getWorld().getName().equals(arena.worldName())) {
            return;
        }

        Player p = event.getPlayer();
        boolean wasInside = arena.isInside(from);
        boolean isInside = arena.isInside(to);

        if (plugin.getInvasionManager().isInvasionActive()) {
            if (plugin.getInvasionManager().isSpectator(p)) {
                if (!isInside) {
                    event.setTo(from.setDirection(to.getDirection()));
                    p.sendMessage(ColorUtil.colorize("&c[!] Como espectador no puedes salir del radio de la arena."));
                    return;
                }
            }

            if (!wasInside && isInside) {
                if (!plugin.getInvasionManager().isAliveParticipant(p) && !plugin.getInvasionManager().isSpectator(p) && !p.hasPermission("zombieinvasion.bypass")) {
                    event.setTo(from.setDirection(to.getDirection()));
                    if (plugin.getInvasionManager().isEliminated(p)) {
                        p.sendMessage(ColorUtil.colorize("&c[!] Fuiste eliminado de esta invasión. No puedes reingresar a la arena hasta que termine la partida actual."));
                    } else {
                        p.sendMessage(ColorUtil.colorize("&c[!] No puedes ingresar a la arena: hay una invasión zombie en combate (Ronda " + plugin.getInvasionManager().getCurrentRound() + ")."));
                    }
                    return;
                }
            }

            if (plugin.getInvasionManager().isAliveParticipant(p) && !isInside) {
                plugin.getInvasionManager().handlePlayerLeave(p, false, "¡Saliste de los límites de la arena (radio o altura/techo)! Has sido expulsado de la invasión.");
            }
        } else if (plugin.getInvasionManager().isLobbyActive()) {
            if (plugin.getInvasionManager().isParticipant(p) && !isInside) {
                plugin.getInvasionManager().handlePlayerLeave(p, false, "Saliste de la arena durante la cuenta regresiva del lobby.");
            }
        } else {
            if (!wasInside && isInside) {
                plugin.getInvasionManager().handlePlayerEnterArena(p);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerTeleport(PlayerTeleportEvent event) {
        Location to = event.getTo();
        Location from = event.getFrom();

        ArenaData arena = plugin.getInvasionManager().getArenaData();
        if (arena == null || arena.toLocation() == null) return;

        Player p = event.getPlayer();
        boolean wasInside = arena.isInside(from);
        boolean isInside = arena.isInside(to);

        if (plugin.getInvasionManager().isInvasionActive()) {
            if (plugin.getInvasionManager().isSpectator(p) && !isInside) {
                event.setCancelled(true);
                p.sendMessage(ColorUtil.colorize("&c[!] Como espectador no puedes teletransportarte fuera de la arena."));
                return;
            }

            if (isInside && !plugin.getInvasionManager().isAliveParticipant(p) && !plugin.getInvasionManager().isSpectator(p) && !p.hasPermission("zombieinvasion.bypass")) {
                event.setCancelled(true);
                if (plugin.getInvasionManager().isEliminated(p)) {
                    p.sendMessage(ColorUtil.colorize("&c[!] Fuiste eliminado de esta invasión. No puedes regresar (/back, /warp, etc.) hasta que termine la partida actual."));
                } else {
                    p.sendMessage(ColorUtil.colorize("&c[!] Teletransporte bloqueado: hay una invasión en curso en la arena (Ronda " + plugin.getInvasionManager().getCurrentRound() + "). Espera a que termine."));
                }
                return;
            }

            if (plugin.getInvasionManager().isAliveParticipant(p) && !isInside) {
                plugin.getInvasionManager().handlePlayerLeave(p, false, "¡Te teletransportaste fuera de los límites de la arena (radio o altura/techo)! Has sido expulsado de la invasión.");
            }
        } else if (plugin.getInvasionManager().isLobbyActive()) {
            if (plugin.getInvasionManager().isParticipant(p) && !isInside) {
                plugin.getInvasionManager().handlePlayerLeave(p, false, "Saliste de la arena durante el lobby.");
            }
        } else {
            if (!wasInside && isInside) {
                plugin.getInvasionManager().handlePlayerEnterArena(p);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerToggleSneak(PlayerToggleSneakEvent event) {
        Player p = event.getPlayer();
        if (!plugin.getInvasionManager().isInvasionActive()) return;
        if (!plugin.getInvasionManager().isAliveParticipant(p)) return;

        ReviveManager rm = plugin.getInvasionManager().getReviveManager();
        if (rm == null) return;

        if (event.isSneaking()) {
            rm.handleSneakStart(p);
        } else {
            rm.handleSneakStop(p);
        }
    }
}
