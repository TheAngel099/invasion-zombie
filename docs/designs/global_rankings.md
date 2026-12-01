# Rankings Históricos y Top Global Conectado (SQLite + GUI + Holograma + PAPI)

* **Author:** Abril Sofia
* **Date:** 2026-11-30

## Overview

Esta propuesta conecta la persistencia SQLite existente (`DatabaseManager`) con una caché asíncrona en memoria sin bloqueos en el hilo principal para alimentar un sistema de rankings globales históricos en tres superficies: una interfaz gráfica interactiva en `/invasion top` con 5 categorías (`total_kills`, `invasions_survived`, `highest_wave`, `bosses_killed`, `revives_given`), un único holograma nativo `TextDisplay` rotativo colocable en el mundo y una expansión `PlaceholderAPI` ampliada para estadísticas personales y Top #1–#10. Al mismo tiempo, conserva el ranking de la partida en curso mediante un subcomando dedicado (`/invasion top actual` / `partida`) y añade persistencia de nombres (`last_name`) para jugadores desconectados. El código nuevo se mantiene en el nivel de compilación Java 21 configurado en `build.gradle` para ejecutar de forma compatible tanto en Java 21 como en Java 25. La revisión del power-up `MAX_AMMO` queda fuera de este alcance por decisión del autor (se mantiene su comportamiento actual enfocado solo en armadura).

## Analysis

La revisión paralela de los 7 lentes Goldfish (`egm-design`, `egm-codebase-details`, `egm-zoom-out`, `egm-comprehension`, `egm-implementation-readiness`, `egm-structural` y `egm-inventive-catalyst`) reveló riesgos de acoplamiento, fallos de ciclo de vida y contradicciones técnicas que deben resolverse antes de redactar el diseño formal:

1. **Destrucción accidental de hologramas y carga forzada de chunks (`InvasionManager.purgeArenaHolograms`)**:
   - Actualmente `InvasionManager.purgeArenaHolograms(boolean)` barre `arena.radius() + 15.0` en `onEnable()`, `onDisable()`, `startLobby()`, `startInvasion()`, `jumpToRound()`, `stopInvasion()` y `/invasion purge`, eliminando cualquier `TextDisplay` que no tenga `HOLOGRAM_TYPE = "CRYSTAL_SETUP"` (e incluso esos cuando `keepSetupMarkers == false`) o cuyo texto contenga `"INVASIÓN"` o `"TOP KILLS"`. Cualquier holograma de Top Global colocado cerca de la arena sería destruido en cada partida.
   - Si los hologramas globales se guardan con `setPersistent(true)`, un cierre abrupto deja entidades duplicadas en disco; si se actualizan cuando su chunk está descargado o el mundo aún no cargó (`Multiverse-Core`), provocan cargas síncronas de chunks o NPE.
   - **Resolución aprobada (Patrón *Cheap Dispensables* + *Self-Service*):** Persistir únicamente la definición en un archivo dedicado (`leaderboards.yml`, evitando destruir comentarios de `config.yml` con `saveConfig()`), usar **un único holograma nativo `TextDisplay` que rota** entre las 5 categorías para minimizar entidades y actualizaciones, spawnearlo con `setPersistent(false)` y etiqueta PDC `HOLOGRAM_TYPE = "TOP_GLOBAL"` (exenta de `purgeArenaHolograms`), y gestionar su aparición/actualización solo en `ChunkLoadEvent` / `WorldLoadEvent` o cuando `world.isChunkLoaded(bx >> 4, bz >> 4)` sea `true`.

2. **Contradicción entre frescura en tiempo real, contención SQLite (`SQLITE_BUSY`) y polución de `last_name`**:
   - En `DatabaseManager`, `getPlayerStatsAsync` y `getTotalKillsAsync` abren conexiones nuevas sin `PRAGMA busy_timeout=5000`, `player_stats` no tiene índices en las 5 columnas de ranking, y `addGlobalKillAsync` lanza una transacción individual por cada baja (con picos de contención al activar `NUKE`).
   - Hacer `INSERT ... ON CONFLICT` en `PlayerJoinEvent` crearía filas con `0` estadísticas para todos los jugadores de Survival que nunca juegan invasión, inflando la tabla y colándose en Tops con pocos registros. Además, las filas ya existentes en `database.db` tendrán `last_name = NULL` tras la migración.
   - **Resolución aprobada (Patrón *Inversion* + *Write-Through Cache*):** Usar un servicio dedicado (`StatsCacheService`) con caché por jugador conectado (cargada en join, actualizada en memoria al registrar bajas/rondas/victorias y volcada por `writeExecutor` sin sobrescribir `last_name` con nulos mediante `COALESCE`; `PlayerJoinEvent` solo ejecuta `UPDATE ... WHERE uuid = ?` si la fila ya existe), ejecutar un **backfill único asíncrono** para filas existentes con `last_name IS NULL` usando únicamente la caché local de `OfflinePlayer` (cero peticiones HTTP a Mojang), y mantener un snapshot inmutable (`volatile` / `AtomicReference`) de Top #1–#10 por categoría refrescado asíncronamente cuando haya cambios (`leaderboardDirty`) respetando un intervalo mínimo. Añadir índices `DESC`, filtro `WHERE <col> > 0`, desempates deterministas (`<primary> DESC, total_kills DESC, invasions_survived DESC, highest_wave DESC, uuid ASC`) y `PRAGMA busy_timeout=5000` en lecturas.

3. **Bloqueos y límites HTTP de Mojang al renderizar `PLAYER_HEAD` offline en la GUI**:
   - `openStatsGUI` usa `SkullMeta.setOwningPlayer(OfflinePlayer)`, lo cual para 10 cabezas offline × 5 pestañas en `/invasion top` provoca cabezas Steve/Alex o solicitudes repetidas a Mojang si no están en `usercache.json`.
   - **Resolución propuesta (Patrón *Preliminary Action* + *Segmentation*):** Guardar también la propiedad de textura de skin (o perfil cacheado en `PlayerProfile` de Paper) cuando el jugador está conectado, pre-construir los `ItemStack` de cabeza al refrescar el snapshot Top-10 y renderizar solo la pestaña activa (10 cabezas) actualizando la textura en segundo plano si falta.

4. **Regresión de consola, espectadores en GUI y `PAPIExpansion`**:
   - Hoy `/invasion top` funciona desde consola y muestra bajas de la partida actual. Al convertirse en GUI de Top Global, debe ofrecer salida de texto para consola (`!(sender instanceof Player)`), conservar el top de partida en `/invasion top actual` (con alias `partida`), añadir tab-completion y evitar que `ArenaMenuListener` bloquee clics de espectadores antes de verificar el `InventoryHolder` del menú Top o permita robar ítems del inventario (protegiendo tanto `onInventoryClick` como `onInventoryDrag`).
   - `PAPIExpansion` debe sobrescribir `persist() -> true` (para sobrevivir a `/papi reload`), aceptar `OfflinePlayer == null` en placeholders globales `top_*`, devolver valores por defecto limpios (`"---"` / `"0"`) en posiciones vacías o durante el arranque inicial, y ofrecer formato compatible con plugins legacy además de MiniMessage en el rango.

5. **Separación de alcance (`MAX_AMMO` excluido de este diseño):**
   - Múltiples lentes (`egm-zoom-out`, `egm-structural`) señalaron que mezclar el ajuste de `MAX_AMMO` con la arquitectura de SQLite/Rankings/Hologramas/PAPI acopla dos dominios independientes.
   - **Decisión confirmada:** Se deja `MAX_AMMO` fuera de este RFC (conservando su comportamiento actual de reparar únicamente la armadura de los jugadores según configuración).

6. **Descomposición modular fuera de `InvasionManager`**:
   - `InvasionManager.java` ya supera las 2.900 líneas. Añadirle caché SQLite, GUI de 5 categorías y gestión de hologramas globales agravaría el monolito.
   - Se recomienda extraer un paquete dedicado (`com.appfel.zombieinvasion.leaderboard`) con `StatsCacheService`, `LeaderboardCategory`, `TopGlobalGui`/`TopGlobalHolder`, `LeaderboardHologramManager` y `TopCommandHandler`, manteniendo `InvasionManager` limitado al ciclo de partida.

### Ideal Final Result (IFR)

`PAPIExpansion`, `/invasion top` (GUI y consola) y el holograma rotativo `TextDisplay` leen instantáneamente desde snapshots inmutables en memoria con cero consultas SQLite o peticiones HTTP en el hilo principal, sin destruir el holograma global en limpiezas de arena ni forzar cargas de chunks; SQLite persiste nombres (`last_name`) y métricas con contención mínima y desempates deterministas.

## Goals vs. Non-Goals

* **In-Scope Goals:**
  - Migración segura de `player_stats` en SQLite añadiendo `last_name` (y propiedad de skin cacheada cuando el jugador está conectado), índices `DESC` en las 5 columnas de ranking, `PRAGMA busy_timeout=5000` en lecturas y backfill único asíncrono desde caché local de `OfflinePlayer` para filas con `last_name IS NULL`.
  - Servicio de caché asíncrono en memoria con snapshot inmutable Top #1–#10 para las 5 categorías (`total_kills`, `invasions_survived`, `highest_wave`, `bosses_killed`, `revives_given`) con filtro `> 0`, desempate determinista (`<primary> DESC, total_kills DESC, invasions_survived DESC, highest_wave DESC, uuid ASC`) y caché por jugador conectado.
  - `/invasion top` (GUI interactiva de 5 pestañas para jugadores + resumen en texto para consola) y `/invasion top actual` (`partida`) para el ranking de la partida en curso, con tab-completion y ayuda actualizados.
  - Un único holograma nativo `TextDisplay` rotativo optimizado por chunk cargado, persistido en `leaderboards.yml`, inmune a `purgeArenaHolograms` (`HOLOGRAM_TYPE = "TOP_GLOBAL"`), con comandos de administración (`/invasion setup ...`) y telemetría/refresco manual (`/invasion top status|refresh`).
  - Expansión de `PAPIExpansion` con `persist() = true`, estadísticas personales y Top #1–#10 sin consultas síncronas.
  - Compatibilidad estricta con compilación Java 21 (`build.gradle`) y ejecución en JVM 25.

* **Out-of-Scope Non-Goals:**
  - Sincronización multi-servidor (MySQL/MariaDB, Redis, BungeeCord/Velocity).
  - Migración completa de `build.gradle` y API de Paper 1.20.6 a Java 25 / Purpur 26.2+.
  - Cambios al power-up `MAX_AMMO` (`powerups.yml` / `PowerUpManager` / `PowerUpType`).
  - Soporte de plugins externos de hologramas más allá de exponer los placeholders en PlaceholderAPI.
  - Refactorización de la tienda o estadísticas de partida actuales dentro de `InvasionManager` más allá de delegar el nuevo módulo de rankings.

## Alternatives Weighed

- **Solo chat/comandos vs GUI de 5 categorías (`egm-zoom-out`):** Se evaluó mantener `/invasion top` únicamente en chat (`showTopKills` extendido) para evitar nuevo `InventoryHolder` y cabezas de jugadores offline; se mantuvo la GUI de 5 categorías por requerimiento explícito del autor, mitigando la fricción con respaldo en texto para consola, atajos por argumento y caché de perfiles.
- **Múltiples hologramas fijos vs Único holograma `TextDisplay` rotativo (`egm-zoom-out` + decisión de autor):** Para maximizar el rendimiento y evitar múltiples entidades persistentes cerca del spawn o arena, se descartó crear un holograma por categoría y se optó por un único `TextDisplay` no persistente (`setPersistent(false)`) gestionado por `ChunkLoadEvent`, rotando periódicamente entre las 5 categorías.
- **Polling TTL ciego vs Caché write-through + snapshot por suciedad (`egm-inventive-catalyst`):** Se descartó consultar SQLite cada pocos segundos aunque no haya cambios; se recalcularán los snapshots asíncronamente cuando haya escrituras (`leaderboardDirty`) respetando un intervalo mínimo de refresco.
- **Guardar holograma en `config.yml` vs archivo separado `leaderboards.yml` (`egm-structural`):** Guardar ubicaciones dinámicas en `config.yml` con `plugin.saveConfig()` destruye los comentarios YAML existentes; se aísla la persistencia en `leaderboards.yml`.

## Key Decisions & Staging for Next Steps

Decisiones cerradas listas para el diseño formal (`/egm-draft`):

1. **Alcance (`MAX_AMMO` fuera de alcance):** `MAX_AMMO` se mantiene tal como está (reparando únicamente armadura de jugadores según configuración) y no se modifica dentro de este diseño.
2. **Holograma único rotativo en `leaderboards.yml`:** Se implementará un único `TextDisplay` rotativo entre las 5 categorías, guardado en `leaderboards.yml`, con `setPersistent(false)`, tag PDC `HOLOGRAM_TYPE = "TOP_GLOBAL"` exento de `purgeArenaHolograms`, y carga/actualización condicionada a chunks cargados.
3. **Backfill de `last_name` sin red:** Al migrar `player_stats`, se ejecutará un backfill único asíncrono usando solo la caché local de `OfflinePlayer` para filas con `last_name IS NULL`, complementado con `UPDATE ... WHERE uuid = ?` en `PlayerJoinEvent` y `COALESCE` en escrituras.
4. **Criterios de ranking y desempate:** Se filtrarán registros con `WHERE <col> > 0` y se ordenará con desempate determinista: `<primary> DESC, total_kills DESC, invasions_survived DESC, highest_wave DESC, uuid ASC`.
