package com.appfel.zombieinvasion.leaderboard;

import com.appfel.zombieinvasion.ZombieInvasionPlugin;
import com.appfel.zombieinvasion.database.DatabaseManager;
import com.appfel.zombieinvasion.utils.ColorUtil;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Optional;

/**
 * Gestor de subcomandos de /invasion top [categoría|actual|refresh|status].
 */
public class TopCommandHandler {

    private final ZombieInvasionPlugin plugin;
    private final StatsCacheService statsCache;
    private final TopGlobalGui gui;
    private final LeaderboardHologramManager hologramManager;

    public TopCommandHandler(
        ZombieInvasionPlugin plugin,
        StatsCacheService statsCache,
        TopGlobalGui gui,
        LeaderboardHologramManager hologramManager
    ) {
        this.plugin = plugin;
        this.statsCache = statsCache;
        this.gui = gui;
        this.hologramManager = hologramManager;
    }

    public boolean handleTop(CommandSender sender, String[] args) {
        if (!sender.hasPermission("zombieinvasion.command.top")) {
            ColorUtil.sendMessage(sender, "<red>✘ No tienes permiso para ver el ranking.</red>");
            return true;
        }

        if (args.length <= 1) {
            openOrPrintCategory(sender, LeaderboardCategory.KILLS);
            return true;
        }

        String arg = args[1].toLowerCase();
        switch (arg) {
            case "actual", "partida", "current", "match" -> {
                plugin.getInvasionManager().showTopKills(sender);
                return true;
            }
            case "refresh", "reload" -> {
                if (!hasAdminPerm(sender)) {
                    ColorUtil.sendMessage(sender, "<red>✘ No tienes permiso para refrescar el Top Global.</red>");
                    return true;
                }
                ColorUtil.sendMessage(sender, "<gray>Refrescando snapshot global de SQLite...</gray>");
                statsCache.refreshSnapshotAsync(true).thenRun(() ->
                    ColorUtil.sendMessage(sender, "<green>✔ Snapshot Top Global actualizado correctamente.</green>")
                );
                return true;
            }
            case "status", "info" -> {
                if (!hasAdminPerm(sender)) {
                    ColorUtil.sendMessage(sender, "<red>✘ No tienes permiso para ver el estado del Top Global.</red>");
                    return true;
                }
                StatsCacheService.LeaderboardSnapshot snap = statsCache.getSnapshot();
                long ageSec = snap.initialized() ? Math.max(0L, (System.currentTimeMillis() - snap.updatedAtMillis()) / 1000L) : -1L;
                ColorUtil.sendMessage(sender, "<gradient:#f7971e:#ffd200><b>Estado Top Global:</b></gradient>");
                ColorUtil.sendMessage(sender, "<gray>• Snapshot inicializado: <white>" + snap.initialized() + "</white> (hace " + ageSec + "s)</gray>");
                ColorUtil.sendMessage(sender, "<gray>• Cambios pendientes (dirty): <white>" + statsCache.isDirty() + "</white></gray>");
                ColorUtil.sendMessage(sender, "<gray>• Holograma: <white>" + hologramManager.getStatusSummary() + "</white></gray>");
                return true;
            }
            default -> {
                Optional<LeaderboardCategory> cat = LeaderboardCategory.fromArg(arg);
                if (cat.isPresent()) {
                    openOrPrintCategory(sender, cat.get());
                } else {
                    ColorUtil.sendMessage(sender, "<red>✘ Subcomando o categoría desconocida: <yellow>" + args[1] + "</yellow></red>");
                    ColorUtil.sendMessage(sender, "<gray>Opciones: <white>kills, wins, wave, bosses, revives, actual</white></gray>");
                }
                return true;
            }
        }
    }

    private void openOrPrintCategory(CommandSender sender, LeaderboardCategory category) {
        if (sender instanceof Player player) {
            gui.open(player, category);
            return;
        }
        printConsoleTop(sender, category);
    }

    private void printConsoleTop(CommandSender sender, LeaderboardCategory category) {
        ColorUtil.sendMessage(sender, "<gradient:#f7971e:#ffd200><b>Top Global - " + category.displayName() + "</b></gradient>");
        List<DatabaseManager.LeaderboardEntry> entries = statsCache.getTop(category);
        if (entries.isEmpty()) {
            ColorUtil.sendMessage(sender, "<gray>No hay registros históricos en esta categoría.</gray>");
            return;
        }
        for (int i = 0; i < entries.size(); i++) {
            DatabaseManager.LeaderboardEntry e = entries.get(i);
            ColorUtil.sendMessage(sender, "<yellow>#" + (i + 1) + "</yellow> <white>" + e.displayName() + "</white> <gray>-</gray> <gold>" + e.value() + "</gold> <gray>" + category.unitLabel() + "</gray>");
        }
    }

    private boolean hasAdminPerm(CommandSender sender) {
        return sender.hasPermission("zombieinvasion.command.admin")
            || sender.hasPermission("zombieinvasion.command.setup")
            || sender.hasPermission("zombieinvasion.command.setarena");
    }
}
