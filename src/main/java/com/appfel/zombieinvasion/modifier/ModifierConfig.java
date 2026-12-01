package com.appfel.zombieinvasion.modifier;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Configuración inmutable del Draft de Modificadores parseada desde modifiers.yml.
 */
public record ModifierConfig(
    boolean enabled,
    Set<Integer> triggerRounds,
    int durationSeconds,
    int maxTotalLives,
    int guiRows,
    String title,
    String fallbackTitle,
    List<Integer> cardSlots,
    int optOutSlot,
    int timerSlot,
    CardSpec fillerCard,
    CardSpec optOutCard,
    Map<ModifierType, CardSpec> cards,
    List<ModifierType> enabledPool
) {
    public record CardSpec(
        boolean enabled,
        String oraxenId,
        Material fallbackMaterial,
        int customModelData,
        double value,
        String name,
        List<String> lore
    ) {}

    public static ModifierConfig fromYaml(FileConfiguration cfg) {
        if (cfg == null) {
            return defaults();
        }
        boolean enabled = cfg.getBoolean("enabled", true);
        List<Integer> rawRounds = cfg.getIntegerList("trigger-rounds");
        Set<Integer> triggerRounds = rawRounds.isEmpty()
            ? Set.of(4, 9, 14, 19)
            : Set.copyOf(new HashSet<>(rawRounds));

        int durationSeconds = Math.max(3, Math.min(60, cfg.getInt("duration-seconds", 10)));
        int maxTotalLives = Math.max(0, cfg.getInt("max-total-lives", 6));

        int rows = Math.max(3, Math.min(6, cfg.getInt("gui.rows", 6)));
        String title = cfg.getString("gui.title", "<gradient:#f7971e:#ffd200><b>⚡ ELIGE TU MODIFICADOR ⚡</b></gradient>");
        String fallbackTitle = cfg.getString("gui.fallback-title", "<gradient:#f7971e:#ffd200><b>⚡ ELIGE TU MODIFICADOR ⚡</b></gradient>");

        List<Integer> cardSlots = cfg.getIntegerList("gui.card-slots");
        if (cardSlots.size() < 3) {
            cardSlots = List.of(20, 22, 24);
        } else {
            cardSlots = List.copyOf(cardSlots.subList(0, 3));
        }

        int maxSlot = rows * 9 - 1;
        int optOutSlot = Math.max(0, Math.min(maxSlot, cfg.getInt("gui.opt-out-slot", 49)));
        int timerSlot = Math.max(0, Math.min(maxSlot, cfg.getInt("gui.timer-slot", 4)));

        CardSpec filler = parseCard(cfg.getConfigurationSection("gui.filler"), Material.BLACK_STAINED_GLASS_PANE, " ", List.of(), 0.0);
        CardSpec optOut = parseCard(
            cfg.getConfigurationSection("opt-out"),
            Material.BARRIER,
            "<red><b>No usar modificadores</b></red>",
            List.of("<gray>Salta esta selección.</gray>"),
            0.0
        );

        EnumMap<ModifierType, CardSpec> cards = new EnumMap<>(ModifierType.class);
        List<ModifierType> pool = new ArrayList<>();
        ConfigurationSection cardsSec = cfg.getConfigurationSection("cards");
        for (ModifierType type : ModifierType.values()) {
            if (type == ModifierType.NONE) continue;
            ConfigurationSection sub = cardsSec != null ? cardsSec.getConfigurationSection(type.configKey()) : null;
            CardSpec spec = parseCard(
                sub,
                defaultMaterial(type),
                defaultName(type),
                List.of("<gray>Mejora táctica de ronda.</gray>"),
                defaultValue(type)
            );
            cards.put(type, spec);
            if (spec.enabled()) {
                pool.add(type);
            }
        }

        return new ModifierConfig(
            enabled,
            triggerRounds,
            durationSeconds,
            maxTotalLives,
            rows,
            title,
            fallbackTitle,
            cardSlots,
            optOutSlot,
            timerSlot,
            filler,
            optOut,
            Collections.unmodifiableMap(cards),
            List.copyOf(pool)
        );
    }

    private static CardSpec parseCard(
        ConfigurationSection sec,
        Material defMat,
        String defName,
        List<String> defLore,
        double defVal
    ) {
        if (sec == null) {
            return new CardSpec(true, "", defMat, 0, defVal, defName, defLore);
        }
        boolean enabled = sec.getBoolean("enabled", true);
        String oraxenId = sec.getString("oraxen-id", "");
        String matName = sec.getString("material", defMat.name());
        Material mat = Material.matchMaterial(matName != null ? matName.toUpperCase() : defMat.name());
        if (mat == null) {
            mat = defMat;
        }
        int cmd = Math.max(0, sec.getInt("custom-model-data", 0));
        double val = sec.getDouble("value", defVal);
        String name = sec.getString("name", defName);
        List<String> lore = sec.getStringList("lore");
        if (lore.isEmpty()) {
            lore = defLore;
        }
        return new CardSpec(enabled, oraxenId, mat, cmd, val, name, List.copyOf(lore));
    }

    private static Material defaultMaterial(ModifierType type) {
        return switch (type) {
            case STRENGTH_II -> Material.BLAZE_POWDER;
            case RESISTANCE_II -> Material.SHIELD;
            case EXTRA_LIFE -> Material.TOTEM_OF_UNDYING;
            case SPEED_II -> Material.FEATHER;
            case REGENERATION_I -> Material.GOLDEN_APPLE;
            case VAMPIRISM -> Material.REDSTONE;
            case CRITICAL_FURY -> Material.NETHERITE_AXE;
            case ZCOIN_SURGE -> Material.SUNFLOWER;
            case NONE -> Material.BARRIER;
        };
    }

    private static String defaultName(ModifierType type) {
        return switch (type) {
            case STRENGTH_II -> "<red><b>Fuerza II</b></red>";
            case RESISTANCE_II -> "<aqua><b>Resistencia II</b></aqua>";
            case EXTRA_LIFE -> "<gold><b>+1 Vida Extra</b></gold>";
            case SPEED_II -> "<green><b>Velocidad II</b></green>";
            case REGENERATION_I -> "<light_purple><b>Regeneración I</b></light_purple>";
            case VAMPIRISM -> "<dark_red><b>Vampirismo</b></dark_red>";
            case CRITICAL_FURY -> "<light_purple><b>Furia Crítica</b></light_purple>";
            case ZCOIN_SURGE -> "<yellow><b>Fiebre de Z-Coins</b></yellow>";
            case NONE -> "<gray>Sin modificador</gray>";
        };
    }

    private static double defaultValue(ModifierType type) {
        return switch (type) {
            case STRENGTH_II -> 0.40;
            case RESISTANCE_II -> 0.30;
            case EXTRA_LIFE -> 1.0;
            case VAMPIRISM -> 1.5;
            case CRITICAL_FURY -> 0.25;
            case ZCOIN_SURGE -> 0.50;
            default -> 0.0;
        };
    }

    public static ModifierConfig defaults() {
        return fromYaml(null);
    }
}
