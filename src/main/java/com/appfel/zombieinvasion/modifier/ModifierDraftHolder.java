package com.appfel.zombieinvasion.modifier;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/**
 * InventoryHolder dedicado para el menú obligatorio de Draft de Modificadores.
 */
public class ModifierDraftHolder implements InventoryHolder {

    private final List<ModifierType> offeredOptions;
    private Inventory inventory;

    public ModifierDraftHolder(List<ModifierType> offeredOptions) {
        this.offeredOptions = List.copyOf(offeredOptions);
    }

    public List<ModifierType> getOfferedOptions() {
        return offeredOptions;
    }

    public void setInventory(Inventory inventory) {
        this.inventory = inventory;
    }

    @Override
    public @NotNull Inventory getInventory() {
        return inventory;
    }
}
