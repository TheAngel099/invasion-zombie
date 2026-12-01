package com.appfel.zombieinvasion.modifier;

import com.appfel.zombieinvasion.ZombieInvasionPlugin;
import com.appfel.zombieinvasion.hooks.OraxenHook;
import com.appfel.zombieinvasion.utils.ColorUtil;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;

/**
 * Construye y abre la interfaz gráfica del Draft de Modificadores (Oraxen + fallback vanilla).
 */
public class ModifierDraftGui {

    private final ZombieInvasionPlugin plugin;

    public ModifierDraftGui(ZombieInvasionPlugin plugin) {
        this.plugin = plugin;
    }

    public void open(Player player, ModifierConfig config, List<ModifierType> offered, int secondsRemaining) {
        OraxenHook oraxen = plugin.getHookManager() != null ? plugin.getHookManager().getOraxen() : null;
        boolean hasOraxen = oraxen != null && oraxen.isEnabled();
        String rawTitle = hasOraxen ? config.title() : config.fallbackTitle();

        int size = config.guiRows() * 9;
        ModifierDraftHolder holder = new ModifierDraftHolder(offered);
        Inventory inv = Bukkit.createInventory(holder, size, ColorUtil.parse(rawTitle));
        holder.setInventory(inv);

        // Relleno de fondo
        ItemStack filler = buildCardItem(oraxen, config.fillerCard());
        for (int i = 0; i < size; i++) {
            inv.setItem(i, filler);
        }

        // Indicador de tiempo en vivo (actualizable in-place sin reabrir inventario)
        inv.setItem(config.timerSlot(), buildTimerItem(secondsRemaining));

        // 3 Cartas sorteadas
        List<Integer> slots = config.cardSlots();
        for (int i = 0; i < Math.min(offered.size(), slots.size()); i++) {
            ModifierType type = offered.get(i);
            ModifierConfig.CardSpec spec = config.cards().get(type);
            if (spec != null) {
                inv.setItem(slots.get(i), buildCardItem(oraxen, spec));
            }
        }

        // Botón explícito "No usar modificadores"
        inv.setItem(config.optOutSlot(), buildCardItem(oraxen, config.optOutCard()));

        player.openInventory(inv);
    }

    public void updateTimerInPlace(Inventory inv, ModifierConfig config, int secondsRemaining) {
        if (inv == null) return;
        int slot = config.timerSlot();
        if (slot >= 0 && slot < inv.getSize()) {
            inv.setItem(slot, buildTimerItem(secondsRemaining));
        }
    }

    private ItemStack buildTimerItem(int secondsRemaining) {
        ItemStack clock = new ItemStack(Material.CLOCK, Math.max(1, Math.min(64, secondsRemaining)));
        ItemMeta meta = clock.getItemMeta();
        if (meta != null) {
            meta.displayName(noItalic(ColorUtil.parse("<gradient:#f6d365:#fda085><b>⏱ Tiempo restante: " + secondsRemaining + "s</b></gradient>")));
            meta.lore(List.of(
                noItalic(ColorUtil.parse("<gray>Elige un modificador o selecciona")),
                noItalic(ColorUtil.parse("<red>\"No usar modificadores\"</red> <gray>antes de que termine.</gray>"))
            ));
            clock.setItemMeta(meta);
        }
        return clock;
    }

    private ItemStack buildCardItem(OraxenHook oraxen, ModifierConfig.CardSpec spec) {
        ItemStack stack = oraxen != null
            ? oraxen.resolveItem(spec.oraxenId(), spec.fallbackMaterial(), spec.customModelData())
            : new ItemStack(spec.fallbackMaterial());

        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(noItalic(ColorUtil.parse(spec.name())));
            if (!spec.lore().isEmpty()) {
                List<Component> lore = new ArrayList<>(spec.lore().size());
                for (String line : spec.lore()) {
                    lore.add(noItalic(ColorUtil.parse(line)));
                }
                meta.lore(lore);
            }
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ENCHANTS);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    private Component noItalic(Component component) {
        return component.decoration(TextDecoration.ITALIC, false);
    }
}
