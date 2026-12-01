package com.appfel.zombieinvasion.hooks;

import com.appfel.zombieinvasion.ZombieInvasionPlugin;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.lang.reflect.Method;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Adaptador opcional para Oraxen mediante reflexión segura.
 * Permite usar ítems de Oraxen y títulos con glifos sin requerir Oraxen en compilación ni en ejecución.
 */
public class OraxenHook {

    private final ZombieInvasionPlugin plugin;
    private final Set<String> warnedMissingIds = ConcurrentHashMap.newKeySet();
    private Method getItemByIdMethod;
    private Method itemBuilderBuildMethod;
    private boolean reflectionFailed = false;

    public OraxenHook(ZombieInvasionPlugin plugin) {
        this.plugin = plugin;
    }

    public boolean isEnabled() {
        return Bukkit.getPluginManager().isPluginEnabled("Oraxen");
    }

    /**
     * Resuelve un ítem de Oraxen por ID de forma perezosa y segura.
     * Si Oraxen no está activo o el ID no existe, retorna un ítem fallback vanilla.
     */
    public ItemStack resolveItem(String oraxenId, Material fallbackMaterial, int customModelData) {
        if (oraxenId != null && !oraxenId.isBlank() && isEnabled() && !reflectionFailed) {
            try {
                if (getItemByIdMethod == null) {
                    Class<?> oraxenItemsClass = Class.forName("io.th0rgal.oraxen.api.OraxenItems");
                    getItemByIdMethod = oraxenItemsClass.getMethod("getItemById", String.class);
                }
                Object itemBuilder = getItemByIdMethod.invoke(null, oraxenId);
                if (itemBuilder != null) {
                    if (itemBuilderBuildMethod == null) {
                        itemBuilderBuildMethod = itemBuilder.getClass().getMethod("build");
                    }
                    Object built = itemBuilderBuildMethod.invoke(itemBuilder);
                    if (built instanceof ItemStack stack) {
                        return stack.clone();
                    }
                } else if (warnedMissingIds.add(oraxenId)) {
                    plugin.getLogger().warning("[OraxenHook] El ítem de Oraxen '" + oraxenId + "' no existe. Usando fallback vanilla (" + fallbackMaterial + ").");
                }
            } catch (ClassNotFoundException e) {
                reflectionFailed = true;
                plugin.getLogger().warning("[OraxenHook] API de Oraxen no encontrada en classpath; usando fallback vanilla.");
            } catch (Exception e) {
                if (warnedMissingIds.add(oraxenId)) {
                    plugin.getLogger().warning("[OraxenHook] Error resolviendo ítem '" + oraxenId + "': " + e.getMessage());
                }
            }
        }

        ItemStack fallback = new ItemStack(fallbackMaterial != null ? fallbackMaterial : Material.PAPER);
        if (customModelData > 0) {
            ItemMeta meta = fallback.getItemMeta();
            if (meta != null) {
                meta.setCustomModelData(customModelData);
                fallback.setItemMeta(meta);
            }
        }
        return fallback;
    }
}
