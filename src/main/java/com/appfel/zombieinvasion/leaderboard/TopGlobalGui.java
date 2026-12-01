package com.appfel.zombieinvasion.leaderboard;

import com.appfel.zombieinvasion.ZombieInvasionPlugin;
import com.appfel.zombieinvasion.database.DatabaseManager;
import com.appfel.zombieinvasion.utils.ColorUtil;
import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

import java.util.ArrayList;
import java.util.List;

/**
 * Interfaz gráfica interactiva de Top Global Histórico (5 categorías x Top #1-#10).
 */
public class TopGlobalGui {

    private static final int[] TAB_SLOTS = { 2, 3, 4, 5, 6 };
    private static final int[] ENTRY_SLOTS = { 20, 21, 22, 23, 24, 29, 30, 31, 32, 33 };
    private static final int SLOT_PLAYER_SUMMARY = 48;
    private static final int SLOT_CLOSE = 49;
    private static final int SLOT_REFRESH = 50;

    private final ZombieInvasionPlugin plugin;
    private final StatsCacheService statsCache;

    public TopGlobalGui(ZombieInvasionPlugin plugin, StatsCacheService statsCache) {
        this.plugin = plugin;
        this.statsCache = statsCache;
    }

    public void open(Player player, LeaderboardCategory category) {
        LeaderboardCategory selected = category != null ? category : LeaderboardCategory.KILLS;
        TopGlobalHolder holder = new TopGlobalHolder(selected);
        Component title = ColorUtil.parse("<dark_gray>☠</dark_gray> <gradient:#f7971e:#ffd200><b>Top Global</b></gradient> <dark_gray>|</dark_gray> " + selected.miniMessageTitle());
        Inventory inv = Bukkit.createInventory(holder, 54, title);
        holder.setInventory(inv);

        populate(inv, player, selected);
        player.openInventory(inv);
        player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.7f, 1.15f);
    }

    private void populate(Inventory inv, Player viewer, LeaderboardCategory active) {
        ItemStack border = buildSimpleItem(Material.BLACK_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 0; i < 54; i++) {
            if (i < 9 || i >= 45 || i % 9 == 0 || i % 9 == 8) {
                inv.setItem(i, border);
            }
        }

        // Pestañas de las 5 categorías
        LeaderboardCategory[] categories = LeaderboardCategory.values();
        for (int i = 0; i < categories.length && i < TAB_SLOTS.length; i++) {
            LeaderboardCategory cat = categories[i];
            boolean isActive = cat == active;
            ItemStack tab = new ItemStack(cat.icon());
            ItemMeta meta = tab.getItemMeta();
            if (meta != null) {
                meta.displayName(noItalic(ColorUtil.parse((isActive ? "<green>✔ </green>" : "<gray>• </gray>") + cat.miniMessageTitle())));
                List<Component> lore = new ArrayList<>();
                lore.add(noItalic(ColorUtil.parse(isActive ? "<yellow>Categoría seleccionada</yellow>" : "<gray>Haz clic para ver el Top 10</gray>")));
                meta.lore(lore);
                meta.addItemFlags(ItemFlag.HIDE_ENCHANTS, ItemFlag.HIDE_ATTRIBUTES);
                if (isActive) {
                    meta.addEnchant(Enchantment.UNBREAKING, 1, true);
                }
                tab.setItemMeta(meta);
            }
            inv.setItem(TAB_SLOTS[i], tab);
        }

        // Entradas Top #1-#10 de la categoría activa (cero consultas SQLite ni HTTP Mojang)
        List<DatabaseManager.LeaderboardEntry> entries = statsCache.getTop(active);
        for (int idx = 0; idx < ENTRY_SLOTS.length; idx++) {
            int slot = ENTRY_SLOTS[idx];
            if (idx < entries.size()) {
                inv.setItem(slot, buildLeaderboardHead(idx + 1, entries.get(idx), active));
            } else {
                inv.setItem(slot, buildSimpleItem(
                    Material.GRAY_STAINED_GLASS_PANE,
                    "<dark_gray>#" + (idx + 1) + " — Vacante</dark_gray>",
                    List.of("<gray>Nadie ha alcanzado esta posición aún.</gray>")
                ));
            }
        }

        // Resumen personal del jugador
        DatabaseManager.PlayerStats own = statsCache.getCachedStats(viewer.getUniqueId());
        inv.setItem(SLOT_PLAYER_SUMMARY, buildSimpleItem(
            Material.NETHER_STAR,
            "<gradient:#00f2fe:#4facfe><b>Tus Estadísticas</b></gradient>",
            List.of(
                "<gray>Rango: " + own.getRank(),
                "<gray>Bajas Totales: <white>" + own.totalKills() + "</white>",
                "<gray>Victorias: <gold>" + own.invasionsSurvived() + "</gold> <dark_gray>(</dark_gray><yellow>" + String.format("%.1f%%", own.getWinRate()) + "</yellow><dark_gray>)</dark_gray>",
                "<gray>Ronda Máxima: <aqua>" + own.highestWave() + "</aqua>",
                "<gray>Jefes Eliminados: <light_purple>" + own.bossesKilled() + "</light_purple>",
                "<gray>Reanimaciones: <green>" + own.revivesGiven() + "</green>"
            )
        ));

        inv.setItem(SLOT_CLOSE, buildSimpleItem(Material.BARRIER, "<red><b>Cerrar</b></red>", List.of("<gray>Clic para cerrar el menú.</gray>")));
        inv.setItem(SLOT_REFRESH, buildSimpleItem(
            Material.CLOCK,
            "<aqua><b>Actualizar Vista</b></aqua>",
            List.of(
                "<gray>Los rankings se actualizan automáticamente",
                "<gray>en segundo plano al registrar cambios."
            )
        ));
    }

    public void handleClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        if (event.getClickedInventory() == null || event.getClickedInventory() != event.getView().getTopInventory()) {
            return;
        }
        int slot = event.getRawSlot();
        if (slot == SLOT_CLOSE) {
            player.closeInventory();
            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.6f, 0.9f);
            return;
        }
        if (slot == SLOT_REFRESH) {
            if (event.getView().getTopInventory().getHolder() instanceof TopGlobalHolder holder) {
                statsCache.refreshSnapshotAsync(false).thenRun(() ->
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        if (player.isOnline() && player.getOpenInventory().getTopInventory().getHolder() instanceof TopGlobalHolder) {
                            open(player, holder.getActiveCategory());
                        }
                    })
                );
            }
            return;
        }

        LeaderboardCategory[] categories = LeaderboardCategory.values();
        for (int i = 0; i < TAB_SLOTS.length && i < categories.length; i++) {
            if (slot == TAB_SLOTS[i]) {
                open(player, categories[i]);
                return;
            }
        }
    }

    private ItemStack buildLeaderboardHead(int rank, DatabaseManager.LeaderboardEntry entry, LeaderboardCategory category) {
        ItemStack head = new ItemStack(Material.PLAYER_HEAD);
        SkullMeta meta = (SkullMeta) head.getItemMeta();
        if (meta != null) {
            PlayerProfile profile = Bukkit.createProfile(entry.uuid(), entry.displayName());
            if (entry.skinTexture() != null && !entry.skinTexture().isBlank()) {
                profile.setProperty(new ProfileProperty("textures", entry.skinTexture()));
            }
            meta.setPlayerProfile(profile);

            String rankColor = switch (rank) {
                case 1 -> "<gradient:#f7971e:#ffd200><b>#1</b></gradient>";
                case 2 -> "<gradient:#bdc3c7:#ecf0f1><b>#2</b></gradient>";
                case 3 -> "<gradient:#d1913c:#ffd194><b>#3</b></gradient>";
                default -> "<gray><b>#" + rank + "</b></gray>";
            };

            meta.displayName(noItalic(ColorUtil.parse(rankColor + " <white>" + entry.displayName() + "</white>")));
            List<Component> lore = new ArrayList<>();
            lore.add(noItalic(ColorUtil.parse("<gray>" + category.displayName() + ": <yellow><b>" + entry.value() + "</b></yellow> <gray>" + category.unitLabel() + "</gray>")));
            lore.add(noItalic(ColorUtil.parse("<dark_gray>────────────────────</dark_gray>")));
            lore.add(noItalic(ColorUtil.parse("<gray>Bajas: <white>" + entry.totalKills() + "</white> <dark_gray>|</dark_gray> Victorias: <gold>" + entry.invasionsSurvived() + "</gold>")));
            lore.add(noItalic(ColorUtil.parse("<gray>Ronda Máx: <aqua>" + entry.highestWave() + "</aqua>")));
            meta.lore(lore);
            head.setItemMeta(meta);
        }
        return head;
    }

    private ItemStack buildSimpleItem(Material mat, String mmName, List<String> mmLore) {
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(noItalic(ColorUtil.parse(mmName)));
            if (!mmLore.isEmpty()) {
                List<Component> lore = new ArrayList<>(mmLore.size());
                for (String line : mmLore) {
                    lore.add(noItalic(ColorUtil.parse(line)));
                }
                meta.lore(lore);
            }
            item.setItemMeta(meta);
        }
        return item;
    }

    private Component noItalic(Component c) {
        return c.decoration(TextDecoration.ITALIC, false);
    }
}
