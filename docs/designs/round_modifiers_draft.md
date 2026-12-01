# Draft de Modificadores entre Rondas (Oraxen + UI Moderna)

*   **Author:** Abril Sofia
*   **Status:** Proposed
*   **Date:** 2026-12-01

--------------------------------------------------------------------------------

## Overview

Este diseño define el sistema de **Draft de Modificadores entre Rondas** para `ZombieInvasion`: una pausa táctica de **10 segundos** al completar las rondas **4, 9, 14 y 19** (siempre que exista una ronda siguiente configurada), exclusiva para defensores vivos. Durante esta ventana se abre un menú obligatorio (sin cierre por `ESC`) estilizado para **Oraxen + Resource Pack propio** (con respaldo vanilla automático), donde cada jugador elige **1 de 3 cartas aleatorias** extraídas de un pool rotativo configurable (**Fuerza II**, **Resistencia II**, **+1 Vida Extra**, **Velocidad II**, **Regeneración**, **Vampirismo**, **Furia Crítica** y **Bono de Z-Coins**) o la opción explícita de **no usar modificadores**. `+1 Vida Extra` se acumula de forma permanente durante la partida; los demás efectos duran hasta la siguiente selección y se limpian al terminar la invasión.

## The Problem

Actualmente, todas las oleadas de `ZombieInvasion` dependen únicamente de la tienda fija (`/invasion shop`), las bebidas/power-ups aleatorios del suelo y el mutador de rondas (`MutatorManager`). Esto genera tres carencias en partidas largas:

1. **Poca progresión táctica entre tramos:** Los jugadores no tienen decisiones de build entre las rondas de transición (`4 -> 5`, `9 -> 10`, `14 -> 15`, `19 -> 20`) antes de los picos de dificultad y jefes.
2. **Riesgo de pérdida silenciosa de buffs:** Aplicar mejoras temporales como pociones vanilla sin estado propio provoca que se pierdan al morir con vidas restantes, al beber leche contra debuffs de zombies o al recibir Resistencia V temporal de `ReviveManager`.
3. **Acoplamiento con Resource Packs:** No existe una capa de abstracción para renderizar menús modernos con glifos de título e ítems de **Oraxen** sin romper servidores o pruebas locales donde Oraxen no esté instalado.

## Goals

*   **Disparo exacto y seguro:** Abrir una pausa de 10 segundos con BossBar al finalizar las rondas `4, 9, 14, 19` (solo si existe ronda siguiente), exclusivamente para defensores vivos (`isAliveParticipant`), iniciando la siguiente ronda de inmediato si todos eligen antes del tiempo límite.
*   **Menú obligatorio libre de bucles:** Impedir el cierre por `ESC` mediante máquina de estados (`DraftSession`), con opción explícita `"No usar modificadores"` y fallback automático a `"No usar modificadores"` al agotarse los 10 segundos, desconectarse, morir o detenerse la partida.
*   **Pool rotativo y efectos protegidos:** Sortear 3 cartas distintas por jugador desde un pool configurable de 8 modificadores; mantener `+1 Vida Extra` como único efecto acumulable (actualizando el HUD de vidas para soportar `> 3`) y proteger los buffs temporales frente a muerte/revive/leche hasta la siguiente ronda de selección o fin de partida.
*   **Soporte Oraxen + Pack propio desacoplado:** Cargar ítems y glifos configurables en `modifiers.yml` a través de un adaptador `OraxenHook` opcional (`softdepend`), con fallback automático a `Material` vanilla + `CustomModelData` + `fallback-title` MiniMessage.
*   **Cero impacto en Survival:** Limpiar el 100% de modificadores, tareas y sesiones activas en `stopInvasion()`, `handlePlayerLeave()` y `onDisable()`.

## Non-Goals

*   Árboles de habilidades multi-nivel, mejoras persistentes entre partidas distintas (SQLite) o sinergias elementales combinadas entre jugadores.
*   Modificación de precios o funcionamiento de las pociones actuales de `shop.yml`.
*   Dependencia obligatoria de Oraxen en tiempo de compilación o ejecución (el plugin debe arrancar y operar sin Oraxen instalado).

--------------------------------------------------------------------------------

## Technical Plan (Architecture)

### 1. Nuevo paquete `com.appfel.zombieinvasion.modifier`

Para evitar que `InvasionManager` siga creciendo, toda la lógica del draft se encapsula en un paquete dedicado:

*   **`ModifierType` (enum):** Define los 8 modificadores soportados (`STRENGTH_II`, `RESISTANCE_II`, `EXTRA_LIFE`, `SPEED_II`, `REGENERATION_I`, `VAMPIRISM`, `CRITICAL_FURY`, `ZCOIN_SURGE`) más `NONE`. Cada constante declara si es acumulable (`EXTRA_LIFE` = `true`, resto = `false`) y qué categoría de efecto aplica.
*   **`ModifierConfig` (record DTOs inmutables):** Parseado desde `modifiers.yml` en `ConfigManager.loadAll()`. Contiene `boolean enabled`, `Set<Integer> triggerRounds` (`4, 9, 14, 19`), `int durationSeconds` (`10`), `String title`, `String fallbackTitle`, `int maxExtraLives` (ej. `0` = sin límite fijo o configurable), `CardConfig optOutCard` y `Map<ModifierType, CardConfig> cards` (con `oraxenId`, `Material fallbackMaterial`, `int customModelData`, `String name`, `List<String> lore`, `double value`).
*   **`RoundModifierManager`:**
    *   Mantiene `Map<UUID, ModifierType> activeModifiers` (solo el modificador temporal activo del tramo actual) y `DraftSession` para la pausa en curso (`Set<UUID> pendingPlayers`, `Map<UUID, List<ModifierType>> offeredCards`, `BossBar countdownBar`, `BukkitTask countdownTask`, `Runnable onComplete`).
    *   **Inicio del draft (`startDraftIfEligible(int completedRound, Runnable onComplete)`):** Verifica que `enabled` sea `true`, `triggerRounds.contains(completedRound)` y exista la ronda `completedRound + 1` en `mobs.yml`. Antes de abrir el menú, **limpia los modificadores temporales previos** de todos los defensores (`clearTemporaryModifiers()`) sin retirar las vidas extra acumuladas. Luego selecciona 3 cartas aleatorias distintas por cada jugador vivo (`isAliveParticipant`), abre `ModifierDraftGui` (cerrando antes cualquier tienda/menú abierto) y arranca la BossBar de 10 segundos.
    *   **Elección y cierre anticipado:** Al elegir una carta o `"No usar modificadores"`, remueve al jugador de `pendingPlayers` **antes** de llamar a `player.closeInventory()`, aplica el modificador (o `+1` vida vía `InvasionManager.grantExtraLife(uuid, 1)`), reproduce sonido + ActionBar de confirmación y, si `pendingPlayers.isEmpty()`, cancela el timer y ejecuta `onComplete` de inmediato.
    *   **Timeout / Limpieza:** Si expiran los 10s, remueve a todos los restantes de `pendingPlayers`, cierra sus inventarios, registra `NONE` y ejecuta `onComplete`. En `onPlayerRemoved(UUID)` (muerte sin vidas, `/invasion leave`, `PlayerQuitEvent`) y `onMatchEnd()` (`stopInvasion()` / `onDisable()`), cancela tareas pendientes, elimina la BossBar y limpia `activeModifiers` y efectos aplicados.
*   **`ModifierDraftHolder` & `ModifierDraftGui`:** Inventario de 27 o 54 slots (configurable en `modifiers.yml`, por defecto 54 para layouts *Ultimate UI*). Resuelve el título con `OraxenHook` (o `fallbackTitle` si Oraxen no está activo) y las cartas mediante `OraxenHook.resolveItem(oraxenId, fallbackMaterial, customModelData)`.
*   **`ModifierDraftListener`:** Escucha `InventoryClickEvent` (cancela todo y bloquea shift-click, `NUMBER_KEY`, `SWAP_OFFHAND`, `DOUBLE_CLICK`), `InventoryDragEvent` (cancela todo si el top inventory es `ModifierDraftHolder`), e `InventoryCloseEvent` (si el jugador sigue en `pendingPlayers`, está online, vivo y en draft activo, programa reapertura en 1 tick con `Bukkit.getScheduler().runTask` + aviso en ActionBar).

### 2. Protección de Efectos en Combate y Respawn

Para evitar que morir con vidas extra, beber leche o el escudo de 4s de `ReviveManager` borren los modificadores del tramo:
*   **Efectos de daño/mitigación/robo/crítico/Z-Coins (`STRENGTH_II`, `RESISTANCE_II`, `VAMPIRISM`, `CRITICAL_FURY`, `ZCOIN_SURGE`):** Se aplican directamente en `ArenaCombatListener` leyendo `RoundModifierManager.getActiveModifier(uuid)`. Así son inmunes a leche, muerte o sobrescritura de pociones de `shop.yml`/`ReviveManager` y desaparecen al instante al limpiar `activeModifiers`.
*   **Efectos de movimiento/regeneración (`SPEED_II`, `REGENERATION_I`):** Se aplican como `PotionEffect` infinitos (`-1`, sin partículas invasivas) rastreados por `RoundModifierManager` y se **reaplican automáticamente** en `ArenaPlayerListener.onPlayerRespawn` (tras 2 ticks) y `ReviveManager.revivePlayer`, limpiándose de forma explícita al rotar de tramo o terminar la partida.

### 3. Adaptador `OraxenHook` (`com.appfel.zombieinvasion.hooks`)

*   Se añade `Oraxen` a `softdepend` en `plugin.yml`.
*   `OraxenHook` usa reflexión segura (cero dependencia `compileOnly` obligatoria en Gradle) activada solo si `Bukkit.getPluginManager().isPluginEnabled("Oraxen")`.
*   Invoca `OraxenItems.getItemById(id)` -> `build()` de forma perezosa al construir la GUI (respetando `OraxenItemsLoadedEvent`), devolviendo `null` con warning único en log si el ID no existe para caer automáticamente al `Material` + `CustomModelData` configurado en `modifiers.yml`.
*   Para títulos con glifos, intenta traducir tags mediante `Adventure` / `Glyphs` si están configurados o usa el texto MiniMessage directo (`<shift:...>` / Unicode PUA) con `fallback-title` si Oraxen está desactivado.

### 4. Flujo de Datos y Transición entre Rondas

```text
InvasionManager.handleRoundClear()
   │
   ├─► nextRound = currentRound + 1 (sin ronda siguiente en mobs.yml) ──► triggerVictory()
   │
   └─► existe rounds.<nextRound>
          │
          ├─► roundModifierManager.shouldTriggerAfter(completedRound) == false
          │      └─► nextRoundTask normal (countdown estándar -> startRound)
          │
          └─► true (rondas 4, 9, 14, 19)
                 └─► roundModifierManager.startDraft(completedRound, () -> startRound())
                        ├─► Limpia buffs temporales previos (mantiene vidas extra acumuladas)
                        ├─► Sortea 3 cartas/jugador + botón "No usar modificadores"
                        ├─► Abre GUI a defensores vivos + BossBar 10s
                        ├─► Todos eligen antes de 10s ──► Cierra GUI + startRound() inmediato
                        └─► Expiran 10s ──► Asigna NONE + cierra GUIs + startRound()
```

### 5. Archivos Modificados y Nuevos

*   **Nuevos:** `com.appfel.zombieinvasion.modifier.*` (`ModifierType`, `ModifierConfig`, `RoundModifierManager`, `ModifierDraftHolder`, `ModifierDraftGui`, `ModifierDraftListener`), `com.appfel.zombieinvasion.hooks.OraxenHook`, `src/main/resources/modifiers.yml`.
*   **Modificados:** `plugin.yml` (`softdepend` con `Oraxen`), `ConfigManager.java` (carga/recarga de `modifiers.yml`), `HookManager.java` (`OraxenHook`), `InvasionManager.java` (hooks de `handleRoundClear`, `stopInvasion`, `handlePlayerLeave`, `grantExtraLife` y HUD de vidas sin `"/3"` fijo), `ArenaCombatListener.java`, `ArenaPlayerListener.java`, `ReviveManager.java` y `ZombieInvasionPlugin.java`.

--------------------------------------------------------------------------------

## Alternatives Considered

### Alternativa A: Menú no bloqueante (cerrar con `ESC` equivale a saltar)
*   **Pros:** Evita lógica de reapertura en `InventoryCloseEvent`, parpadeo de cursor de 1 tick y riesgo de bucles en desconexión.
*   **Cons:** Un jugador puede cerrar el menú por accidente al abrir inventario o pulsar `ESC` rápido y perder su mejora del tramo sin querer.
*   **Reason for Rejection:** Rejected by author: se requiere que el jugador elija obligatoriamente una de las 3 cartas o pulse explícitamente `"No usar modificadores"`, mitigando los riesgos mediante `DraftSession`, reapertura condicionada en el siguiente tick y timeout de 10 segundos.

### Alternativa B: Dependencia dura (`compileOnly`) de Oraxen en `build.gradle`
*   **Pros:** Tipado estático directo contra la API de Oraxen sin usar reflexión.
*   **Cons:** Requiere añadir repositorios externos de Oraxen en `build.gradle` y aumenta la fragilidad entre versiones de Oraxen v1/v2 o en entornos sin Oraxen.
*   **Reason for Rejection:** Se optó por un adaptador aislado `OraxenHook` con reflexión segura y `softdepend: [..., Oraxen]` en `plugin.yml`, manteniendo el build limpio y 100% funcional con fallback vanilla.

### Alternativa C: Guardar configuración en `config.yml` y aplicar todos los buffs como pociones vanilla
*   **Pros:** Menos archivos de configuración y sin código extra en `ArenaCombatListener`.
*   **Cons:** Mezclar cartas/glifo/slots en `config.yml` rompe la modularidad de `ConfigManager` (`shop.yml`, `powerups.yml`), mientras que usar solo `PotionEffect` hace que Fuerza II y Resistencia II se pierdan al morir con vidas extra, al beber leche o al recibir Resistencia V de `ReviveManager`.
*   **Reason for Rejection:** Se aisló la configuración en `modifiers.yml` con `record` DTOs y se protegieron los modificadores en combate/respawn.

--------------------------------------------------------------------------------

## Detailed Implementation

Plan unificado de creación y modificación de archivos (sin ambigüedades técnicas):

1. **Configuración modular ([src/main/resources/modifiers.yml](file:///c:/Users/Abril/OneDrive/Escritorio/APP%20FEL/PLUGINS%20CREADOS/ZombieInvasion/src/main/resources/modifiers.yml) — Nuevo)**
   - Definir `enabled: true`, `trigger-rounds: [4, 9, 14, 19]`, `duration-seconds: 10`, `gui.rows: 6` (54 slots), `gui.title` (con soporte de glifos Oraxen/Unicode) y `gui.fallback-title` (MiniMessage), `gui.card-slots: [20, 22, 24]`, `gui.opt-out-slot: 49`, y las definiciones de las 8 cartas (`strength_ii`, `resistance_ii`, `extra_life`, `speed_ii`, `regeneration_i`, `vampirism`, `critical_fury`, `zcoin_surge`) + `opt-out` (`oraxen-id`, `material`, `custom-model-data`, `name`, `lore`, `value`).

2. **Soporte `softdepend` y carga de config ([src/main/resources/plugin.yml](file:///c:/Users/Abril/OneDrive/Escritorio/APP%20FEL/PLUGINS%20CREADOS/ZombieInvasion/src/main/resources/plugin.yml) & [ConfigManager.java](file:///c:/Users/Abril/OneDrive/Escritorio/APP%20FEL/PLUGINS%20CREADOS/ZombieInvasion/src/main/java/com/appfel/zombieinvasion/config/ConfigManager.java))**
   - Añadir `Oraxen` a `softdepend` en `plugin.yml` para garantizar el orden de carga cuando esté presente.
   - Registrar `modifiers.yml` en `ConfigManager.loadAll()` y `reloadAll()` y exponer su `FileConfiguration` junto con la recarga de `ModifierConfig`.

3. **Adaptador Oraxen desacoplado ([OraxenHook.java](file:///c:/Users/Abril/OneDrive/Escritorio/APP%20FEL/PLUGINS%20CREADOS/ZombieInvasion/src/main/java/com/appfel/zombieinvasion/hooks/OraxenHook.java) — Nuevo & [HookManager.java](file:///c:/Users/Abril/OneDrive/Escritorio/APP%20FEL/PLUGINS%20CREADOS/ZombieInvasion/src/main/java/com/appfel/zombieinvasion/hooks/HookManager.java))**
   - Crear `OraxenHook` con verificación `Bukkit.getPluginManager().isPluginEnabled("Oraxen")` y resolución por reflexión (`io.th0rgal.oraxen.api.OraxenItems.getItemById(String)` -> `build()`), con registro único de advertencia en consola si un `oraxen-id` configurado no existe, cayendo automáticamente a `Material` + `CustomModelData`.
   - Exponer `getOraxenHook()` en `HookManager`.

4. **Paquete `com.appfel.zombieinvasion.modifier` (Nuevos archivos)**
   - [`ModifierType.java`](file:///c:/Users/Abril/OneDrive/Escritorio/APP%20FEL/PLUGINS%20CREADOS/ZombieInvasion/src/main/java/com/appfel/zombieinvasion/modifier/ModifierType.java): Enum con las 8 mejoras + `NONE`, clave YAML y bandera `stackable` (`true` solo para `EXTRA_LIFE`).
   - [`ModifierConfig.java`](file:///c:/Users/Abril/OneDrive/Escritorio/APP%20FEL/PLUGINS%20CREADOS/ZombieInvasion/src/main/java/com/appfel/zombieinvasion/modifier/ModifierConfig.java): `record` DTOs inmutables (`ModifierConfig`, `CardSpec`) con valores por defecto seguros si faltan claves en discos antiguos.
   - [`RoundModifierManager.java`](file:///c:/Users/Abril/OneDrive/Escritorio/APP%20FEL/PLUGINS%20CREADOS/ZombieInvasion/src/main/java/com/appfel/zombieinvasion/modifier/RoundModifierManager.java): Máquina de estados de `DraftSession` (`pendingPlayers`, `offeredCards`, `BossBar` de 10s, tarea por segundo con sonido), `Map<UUID, ModifierType>` de efectos activos del tramo, limpieza al rotar entre `4 -> 9 -> 14 -> 19` (manteniendo vidas extra), inicio anticipado al quedar `pendingPlayers` vacío, timeout a `NONE`, reaplicación de `SPEED_II`/`REGENERATION_I` en respawn/revive y limpieza total en `onPlayerRemoved` / `onMatchEnd`.
   - [`ModifierDraftHolder.java`](file:///c:/Users/Abril/OneDrive/Escritorio/APP%20FEL/PLUGINS%20CREADOS/ZombieInvasion/src/main/java/com/appfel/zombieinvasion/modifier/ModifierDraftHolder.java): `InventoryHolder` propio con las 3 cartas sorteadas del jugador.
   - [`ModifierDraftGui.java`](file:///c:/Users/Abril/OneDrive/Escritorio/APP%20FEL/PLUGINS%20CREADOS/ZombieInvasion/src/main/java/com/appfel/zombieinvasion/modifier/ModifierDraftGui.java): Construcción de inventario (título Oraxen/fallback, bordes, 3 cartas en `card-slots`, botón `"No usar modificadores"` en `opt-out-slot` y marcador visual del temporizador).
   - [`ModifierDraftListener.java`](file:///c:/Users/Abril/OneDrive/Escritorio/APP%20FEL/PLUGINS%20CREADOS/ZombieInvasion/src/main/java/com/appfel/zombieinvasion/modifier/ModifierDraftListener.java): Cancelación total de `InventoryClickEvent` y `InventoryDragEvent` para `ModifierDraftHolder`, enrutamiento de selección al manager, y reapertura segura en el siguiente tick (`runTask`) en `InventoryCloseEvent` únicamente si `isPending(uuid)` y el jugador sigue vivo en la pausa activa.

5. **Integración de ciclo de partida y vidas ([InvasionManager.java](file:///c:/Users/Abril/OneDrive/Escritorio/APP%20FEL/PLUGINS%20CREADOS/ZombieInvasion/src/main/java/com/appfel/zombieinvasion/invasion/InvasionManager.java))**
   - En `handleRoundClear()`: después de verificar que existe `rounds.<nextRound>`, si `roundModifierManager.shouldTriggerAfter(completedRound)` es `true`, iniciar el draft de 10s pasando `() -> startRound()` como callback en lugar del `nextRoundTask` estándar.
   - Exponer `grantExtraLife(UUID, int)` para sumar vidas acumuladas (permitiendo `> 3`) y actualizar el formato de vidas en `handlePlayerDeath()` / `updateScoreboard()` para no hardcodear `"/3 vidas restantes"`.
   - Llamar `roundModifierManager.onPlayerRemoved(uuid)` en `handlePlayerLeave()` / eliminación definitiva, y `roundModifierManager.onMatchEnd()` en `stopInvasion()`.

6. **Combate, respawn y resurrección ([ArenaCombatListener.java](file:///c:/Users/Abril/OneDrive/Escritorio/APP%20FEL/PLUGINS%20CREADOS/ZombieInvasion/src/main/java/com/appfel/zombieinvasion/listeners/ArenaCombatListener.java), [ArenaPlayerListener.java](file:///c:/Users/Abril/OneDrive/Escritorio/APP%20FEL/PLUGINS%20CREADOS/ZombieInvasion/src/main/java/com/appfel/zombieinvasion/listeners/ArenaPlayerListener.java), [ReviveManager.java](file:///c:/Users/Abril/OneDrive/Escritorio/APP%20FEL/PLUGINS%20CREADOS/ZombieInvasion/src/main/java/com/appfel/zombieinvasion/invasion/ReviveManager.java))**
   - `ArenaCombatListener`: Aplicar multiplicadores de `STRENGTH_II`, `CRITICAL_FURY`, `VAMPIRISM` y `ZCOIN_SURGE` al atacar/matar zombies de invasión, y reducción de daño de `RESISTANCE_II` al recibir daño de mobs de invasión.
   - `ArenaPlayerListener`: Reaplicar `SPEED_II` / `REGENERATION_I` tras `onPlayerRespawn` (si conserva vidas) y limpiar estado en `onPlayerQuit`.
   - `ReviveManager`: Reaplicar modificadores de poción rastreados al completar `revivePlayer()`.

7. **Ciclo del plugin y versión ([ZombieInvasionPlugin.java](file:///c:/Users/Abril/OneDrive/Escritorio/APP%20FEL/PLUGINS%20CREADOS/ZombieInvasion/src/main/java/com/appfel/zombieinvasion/ZombieInvasionPlugin.java) & [build.gradle](file:///c:/Users/Abril/OneDrive/Escritorio/APP%20FEL/PLUGINS%20CREADOS/ZombieInvasion/build.gradle))**
   - Instanciar y registrar `RoundModifierManager` y `ModifierDraftListener` en `onEnable()`, limpiar en `onDisable()`, recargar config en `reloadAllConfigs()`, incrementar versión de `1.2.0` a `1.3.0` y compilar con `.\gradlew.bat clean build --console=plain`.
