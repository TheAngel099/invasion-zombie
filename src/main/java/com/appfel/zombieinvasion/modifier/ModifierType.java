package com.appfel.zombieinvasion.modifier;

import java.util.Optional;

/**
 * Modificadores tácticos disponibles en el Draft entre rondas.
 */
public enum ModifierType {
    STRENGTH_II("strength_ii", false),
    RESISTANCE_II("resistance_ii", false),
    EXTRA_LIFE("extra_life", true),
    SPEED_II("speed_ii", false),
    REGENERATION_I("regeneration_i", false),
    VAMPIRISM("vampirism", false),
    CRITICAL_FURY("critical_fury", false),
    ZCOIN_SURGE("zcoin_surge", false),
    NONE("none", false);

    private final String configKey;
    private final boolean stackable;

    ModifierType(String configKey, boolean stackable) {
        this.configKey = configKey;
        this.stackable = stackable;
    }

    public String configKey() {
        return configKey;
    }

    public boolean isStackable() {
        return stackable;
    }

    public static Optional<ModifierType> fromConfigKey(String key) {
        if (key == null || key.isBlank()) {
            return Optional.empty();
        }
        String normalized = key.trim().toLowerCase();
        for (ModifierType type : values()) {
            if (type != NONE && type.configKey.equals(normalized)) {
                return Optional.of(type);
            }
        }
        return Optional.empty();
    }
}
