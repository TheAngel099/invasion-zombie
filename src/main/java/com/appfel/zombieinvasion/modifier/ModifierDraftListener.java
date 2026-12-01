package com.appfel.zombieinvasion.modifier;

import com.appfel.zombieinvasion.ZombieInvasionPlugin;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;

import java.util.List;

/**
 * Listener exclusivo del menú obligatorio de Draft de Modificadores.
 */
public class ModifierDraftListener implements Listener {

    private final ZombieInvasionPlugin plugin;
    private final RoundModifierManager manager;

    public ModifierDraftListener(ZombieInvasionPlugin plugin, RoundModifierManager manager) {
        this.plugin = plugin;
        this.manager = manager;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof ModifierDraftHolder holder)) {
            return;
        }
        event.setCancelled(true);

        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        if (event.getClickedInventory() == null || event.getClickedInventory() != event.getView().getTopInventory()) {
            return;
        }

        ModifierConfig cfg = manager.getConfig();
        int slot = event.getRawSlot();

        if (slot == cfg.optOutSlot()) {
            manager.selectOption(player, ModifierType.NONE);
            return;
        }

        List<Integer> cardSlots = cfg.cardSlots();
        List<ModifierType> offered = holder.getOfferedOptions();
        for (int i = 0; i < Math.min(cardSlots.size(), offered.size()); i++) {
            if (slot == cardSlots.get(i)) {
                manager.selectOption(player, offered.get(i));
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof ModifierDraftHolder) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onInventoryClose(InventoryCloseEvent event) {
        if (!(event.getInventory().getHolder() instanceof ModifierDraftHolder)) {
            return;
        }
        if (event.getPlayer() instanceof Player player && manager.isPending(player.getUniqueId())) {
            manager.scheduleReopenIfPending(player);
        }
    }
}
