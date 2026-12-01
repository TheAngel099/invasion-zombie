package com.appfel.zombieinvasion.modifier;

import com.appfel.zombieinvasion.ZombieInvasionPlugin;
import com.appfel.zombieinvasion.utils.ColorUtil;
import net.kyori.adventure.bossbar.BossBar;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Orquesta las sesiones del Draft de Modificadores entre rondas y los efectos activos del tramo.
 */
public class RoundModifierManager {

    private final ZombieInvasionPlugin plugin;
    private final ModifierDraftGui gui;
    private ModifierConfig config;

    private final Map<UUID, ModifierType> activeModifiers = new ConcurrentHashMap<>();
    private final Set<UUID> pendingPlayers = ConcurrentHashMap.newKeySet();
    private final Map<UUID, List<ModifierType>> offeredCards = new ConcurrentHashMap<>();
    private final Map<UUID, BukkitTask> reopenTasks = new ConcurrentHashMap<>();

    private volatile boolean draftActive = false;
    private BossBar countdownBossBar;
    private BukkitTask countdownTask;
    private Runnable onCompleteCallback;
    private int secondsRemaining = 0;

    public RoundModifierManager(ZombieInvasionPlugin plugin) {
        this.plugin = plugin;
        this.gui = new ModifierDraftGui(plugin);
        reloadConfig();
    }

    public void reloadConfig() {
        this.config = ModifierConfig.fromYaml(plugin.getConfigManager().getModifiersConfig());
    }

    public ModifierConfig getConfig() {
        return config;
    }

    public boolean isDraftActive() {
        return draftActive;
    }

    public boolean isPending(UUID uuid) {
        return draftActive && pendingPlayers.contains(uuid);
    }

    public ModifierType getActiveModifier(UUID uuid) {
        return activeModifiers.getOrDefault(uuid, ModifierType.NONE);
    }

    public double getCardValue(ModifierType type) {
        ModifierConfig.CardSpec spec = config.cards().get(type);
        return spec != null ? spec.value() : 0.0;
    }

    public boolean shouldTriggerAfter(int completedRound) {
        return config.enabled()
            && !config.enabledPool().isEmpty()
            && config.triggerRounds().contains(completedRound);
    }

    /**
     * Inicia la pausa de Draft (10s por defecto) para todos los defensores vivos.
     */
    public void startDraft(int completedRound, Runnable onComplete) {
        cancelDraftInternal();

        // Limpiar modificadores temporales del tramo anterior (las vidas extra acumuladas se conservan)
        clearAllTemporaryModifiers();

        List<Player> eligible = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (plugin.getInvasionManager().isAliveParticipant(p) && !plugin.getInvasionManager().isSpectator(p)) {
                eligible.add(p);
            }
        }

        if (eligible.isEmpty()) {
            if (onComplete != null) onComplete.run();
            return;
        }

        this.draftActive = true;
        this.onCompleteCallback = onComplete;
        this.secondsRemaining = config.durationSeconds();

        this.countdownBossBar = BossBar.bossBar(
            ColorUtil.parse("<gradient:#f7971e:#ffd200><b>⚡ Elige tu Modificador (" + secondsRemaining + "s)</b></gradient>"),
            1.0f,
            BossBar.Color.YELLOW,
            BossBar.Overlay.PROGRESS
        );

        for (Player p : eligible) {
            UUID uuid = p.getUniqueId();
            List<ModifierType> rolled = rollThreeDistinctCards();
            offeredCards.put(uuid, rolled);
            pendingPlayers.add(uuid);

            if (p.getOpenInventory().getTopInventory().getHolder() != null) {
                p.closeInventory();
            }
            p.showBossBar(countdownBossBar);
            gui.open(p, config, rolled, secondsRemaining);
            p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.8f, 1.3f);
        }

        this.countdownTask = new BukkitRunnable() {
            @Override
            public void run() {
                if (!draftActive || !plugin.getInvasionManager().isInvasionActive()) {
                    cancelDraftInternal();
                    return;
                }
                secondsRemaining--;
                if (secondsRemaining <= 0) {
                    handleTimeout();
                    return;
                }

                float progress = Math.max(0.0f, Math.min(1.0f, (float) secondsRemaining / config.durationSeconds()));
                countdownBossBar.progress(progress);
                countdownBossBar.name(ColorUtil.parse("<gradient:#f7971e:#ffd200><b>⚡ Elige tu Modificador (" + secondsRemaining + "s)</b></gradient>"));

                for (UUID uuid : List.copyOf(pendingPlayers)) {
                    Player p = Bukkit.getPlayer(uuid);
                    if (p != null && p.isOnline()) {
                        if (p.getOpenInventory().getTopInventory().getHolder() instanceof ModifierDraftHolder) {
                            gui.updateTimerInPlace(p.getOpenInventory().getTopInventory(), config, secondsRemaining);
                        }
                        if (secondsRemaining <= 3) {
                            p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 0.8f, 1.6f);
                        }
                    }
                }
            }
        }.runTaskTimer(plugin, 20L, 20L);
    }

    public void scheduleReopenIfPending(Player player) {
        UUID uuid = player.getUniqueId();
        if (!isPending(uuid)) {
            return;
        }
        BukkitTask prev = reopenTasks.remove(uuid);
        if (prev != null) {
            prev.cancel();
        }
        BukkitTask task = Bukkit.getScheduler().runTask(plugin, () -> {
            reopenTasks.remove(uuid);
            if (!draftActive || !pendingPlayers.contains(uuid) || !player.isOnline()) {
                return;
            }
            if (!plugin.getInvasionManager().isInvasionActive()
                || !plugin.getInvasionManager().isAliveParticipant(player)
                || plugin.getInvasionManager().isSpectator(player)) {
                pendingPlayers.remove(uuid);
                checkEarlyCompletion();
                return;
            }
            List<ModifierType> cards = offeredCards.get(uuid);
            if (cards != null) {
                gui.open(player, config, cards, Math.max(1, secondsRemaining));
                player.sendActionBar(ColorUtil.parse("<yellow>Debes elegir una carta o pulsar <red>No usar modificadores</red>.</yellow>"));
                player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.7f, 1.1f);
            }
        });
        reopenTasks.put(uuid, task);
    }

    public void selectOption(Player player, ModifierType chosen) {
        UUID uuid = player.getUniqueId();
        if (!draftActive || !pendingPlayers.remove(uuid)) {
            return;
        }
        cancelReopenTask(uuid);
        offeredCards.remove(uuid);
        if (countdownBossBar != null) {
            player.hideBossBar(countdownBossBar);
        }

        // Cerrar inventario DESPUÉS de retirar de pendingPlayers para evitar bucle en InventoryCloseEvent
        player.closeInventory();

        applyModifierChoice(player, chosen);
        checkEarlyCompletion();
    }

    public void reapplyTrackedPotionEffects(Player player) {
        if (player == null || !player.isOnline()) return;
        ModifierType type = getActiveModifier(player.getUniqueId());
        if (type == ModifierType.SPEED_II) {
            player.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, PotionEffect.INFINITE_DURATION, 1, true, false, true));
        } else if (type == ModifierType.REGENERATION_I) {
            player.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, PotionEffect.INFINITE_DURATION, 0, true, false, true));
        }
    }

    public void onPlayerRemoved(UUID uuid) {
        pendingPlayers.remove(uuid);
        offeredCards.remove(uuid);
        cancelReopenTask(uuid);

        ModifierType prev = activeModifiers.remove(uuid);
        Player p = Bukkit.getPlayer(uuid);
        if (p != null && p.isOnline()) {
            if (countdownBossBar != null) {
                p.hideBossBar(countdownBossBar);
            }
            if (p.getOpenInventory().getTopInventory().getHolder() instanceof ModifierDraftHolder) {
                p.closeInventory();
            }
            clearPotionForType(p, prev);
        }
        if (draftActive) {
            checkEarlyCompletion();
        }
    }

    public void onMatchEnd() {
        cancelDraftInternal();
        clearAllTemporaryModifiers();
    }

    private void applyModifierChoice(Player player, ModifierType chosen) {
        UUID uuid = player.getUniqueId();
        if (chosen == null || chosen == ModifierType.NONE) {
            activeModifiers.put(uuid, ModifierType.NONE);
            player.sendActionBar(ColorUtil.parse("<gray>Has elegido jugar sin modificador temporal.</gray>"));
            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.8f, 0.9f);
            return;
        }

        if (chosen == ModifierType.EXTRA_LIFE) {
            int amount = Math.max(1, (int) Math.round(getCardValue(ModifierType.EXTRA_LIFE)));
            int newTotal = plugin.getInvasionManager().grantExtraLife(uuid, amount, config.maxTotalLives());
            activeModifiers.put(uuid, ModifierType.NONE);
            ColorUtil.sendMessage(player, "<gradient:#f7971e:#ffd200><b>❤ ¡Vida Extra acumulada!</b></gradient> <gray>Ahora tienes <gold><b>" + newTotal + " vidas</b></gold>.</gray>");
            player.sendActionBar(ColorUtil.parse("<gold>❤ +" + amount + " Vida Extra (Total: " + newTotal + ")</gold>"));
            player.playSound(player.getLocation(), Sound.ITEM_TOTEM_USE, 0.6f, 1.3f);
            return;
        }

        activeModifiers.put(uuid, chosen);
        reapplyTrackedPotionEffects(player);

        ModifierConfig.CardSpec spec = config.cards().get(chosen);
        String label = spec != null ? spec.name() : chosen.name();
        ColorUtil.sendMessage(player, "<gradient:#43e97b:#38f9d7><b>⚡ Modificador activo:</b></gradient> " + label + " <gray>(hasta la siguiente selección)</gray>");
        player.sendActionBar(ColorUtil.parse("<green>✔ Modificador activado: " + label));
        player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.8f, 1.3f);
    }

    private void handleTimeout() {
        List<UUID> timedOut = new ArrayList<>(pendingPlayers);
        pendingPlayers.clear();
        for (UUID uuid : timedOut) {
            cancelReopenTask(uuid);
            offeredCards.remove(uuid);
            activeModifiers.put(uuid, ModifierType.NONE);
            Player p = Bukkit.getPlayer(uuid);
            if (p != null && p.isOnline()) {
                if (countdownBossBar != null) {
                    p.hideBossBar(countdownBossBar);
                }
                if (p.getOpenInventory().getTopInventory().getHolder() instanceof ModifierDraftHolder) {
                    p.closeInventory();
                }
                p.sendActionBar(ColorUtil.parse("<gray>Tiempo agotado: <red>Sin modificador</red></gray>"));
                p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.7f, 0.8f);
            }
        }
        finishDraftAndProceed();
    }

    private void checkEarlyCompletion() {
        if (draftActive && pendingPlayers.isEmpty()) {
            finishDraftAndProceed();
        }
    }

    private void finishDraftAndProceed() {
        Runnable callback = this.onCompleteCallback;
        cancelDraftInternal();
        if (callback != null && plugin.getInvasionManager().isInvasionActive()) {
            callback.run();
        }
    }

    private void cancelDraftInternal() {
        this.draftActive = false;
        this.onCompleteCallback = null;
        if (countdownTask != null) {
            countdownTask.cancel();
            countdownTask = null;
        }
        for (UUID uuid : List.copyOf(reopenTasks.keySet())) {
            cancelReopenTask(uuid);
        }
        for (UUID uuid : List.copyOf(pendingPlayers)) {
            Player p = Bukkit.getPlayer(uuid);
            if (p != null && p.isOnline() && p.getOpenInventory().getTopInventory().getHolder() instanceof ModifierDraftHolder) {
                p.closeInventory();
            }
        }
        pendingPlayers.clear();
        offeredCards.clear();
        if (countdownBossBar != null) {
            for (Player online : Bukkit.getOnlinePlayers()) {
                online.hideBossBar(countdownBossBar);
            }
            countdownBossBar = null;
        }
    }

    private void clearAllTemporaryModifiers() {
        for (Map.Entry<UUID, ModifierType> entry : activeModifiers.entrySet()) {
            Player p = Bukkit.getPlayer(entry.getKey());
            if (p != null && p.isOnline()) {
                clearPotionForType(p, entry.getValue());
            }
        }
        activeModifiers.clear();
    }

    private void clearPotionForType(Player p, ModifierType type) {
        if (type == null) return;
        if (type == ModifierType.SPEED_II) {
            p.removePotionEffect(PotionEffectType.SPEED);
        } else if (type == ModifierType.REGENERATION_I) {
            p.removePotionEffect(PotionEffectType.REGENERATION);
        }
    }

    private void cancelReopenTask(UUID uuid) {
        BukkitTask task = reopenTasks.remove(uuid);
        if (task != null) {
            task.cancel();
        }
    }

    private List<ModifierType> rollThreeDistinctCards() {
        List<ModifierType> pool = new ArrayList<>(config.enabledPool());
        Collections.shuffle(pool);
        return pool.subList(0, Math.min(3, pool.size()));
    }
}
