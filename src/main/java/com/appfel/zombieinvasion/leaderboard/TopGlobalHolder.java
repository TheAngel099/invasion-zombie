package com.appfel.zombieinvasion.leaderboard;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.jetbrains.annotations.NotNull;

/**
 * InventoryHolder dedicado para la GUI de Top Global Histórico.
 */
public class TopGlobalHolder implements InventoryHolder {

    private final LeaderboardCategory activeCategory;
    private Inventory inventory;

    public TopGlobalHolder(LeaderboardCategory activeCategory) {
        this.activeCategory = activeCategory;
    }

    public LeaderboardCategory getActiveCategory() {
        return activeCategory;
    }

    public void setInventory(Inventory inventory) {
        this.inventory = inventory;
    }

    @Override
    public @NotNull Inventory getInventory() {
        return inventory;
    }
}
