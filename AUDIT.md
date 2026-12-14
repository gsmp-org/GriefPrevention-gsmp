# AUDIT — GriefPrevention fork → Countries

Scope: repo at commit `6a991ff`. Refs are `Class#member` under `me.ryanhamshire.GriefPrevention` (GP) unless noted.

## 1. Build and platform
- Maven (`pom.xml`), `maven.compiler.release=25` already. No shading, no `libraries:`. `plugin.yml` (not `paper-plugin.yml`), `api-version: '26.2'` (fixed to `26.3` in phase 2).
- Deps: `spigot-api 26.2-R0.1-SNAPSHOT` (provided) + `paper-api` optional (was open range, now pinned `26.3.build.277-stable`). Spigot **kept** by decision (see DECISIONS D-01).
- Platform split via `com.griefprevention.platform.PlatformDetection` (Paper vs Spigot knockback handlers).
- Bundled `com.griefprevention.metrics.Metrics` (bStats copy). Kept (not needed to remove).
- Deleted already upstream: MySQL datastore, old migrators, Vault/economy (no economy code exists; `DataStore` is flat-file only).

## 2. NMS / reflection / `getName` / heights / deprecated
- NMS / craftbukkit imports: **none**. Reflection: `MonitoredCommands` (`commandMap`, `Command#aliases` fields; Bukkit internals, tolerated, Paper-safe), `PlatformDetection` (`Class.forName` feature probe).
- `World#getName` as identifier: `Claim#greaterThan` (sort tiebreak), `DataStore` l.454/486 (location string, world lookup by name — legacy claim file format), `GriefPrevention` config keys (`Claims.Mode.<world>`, `PvP...<world>`, `SeaLevelOverrides.<world>`, `MinimumYOverrides.<world>`). Legacy flat-file claims store world **name**. Decision: keep for upstream GP data; all **new** Countries code/storage keys by `World#getKey()` (D-03).
- Hard-coded heights: none for -64/320. `BoundingBox` l.185 uses `getMaxHeight()`; `DataStore#createClaim` uses `getMinHeight()` and `getMinY(world)` (config min Y override).
- Deprecated API: build prints no errors on Paper 26.3; no removed API in use (build green).

## 3. Claim model
- `Claim`: `lesserBoundaryCorner`/`greaterBoundaryCorner` (`Location`), `id`, `ownerID`, `parent`, `children`, per-level trust lists (`playerIDToClaimPermissionMap`), `inDataStore`, `modifiedDate`.
- Y: lesser corner Y = claim bottom (`createClaim` clamps to `max(world.minHeight, getMinY)`), greater corner Y = **top at creation** (`BoundingBox` forces max to `world.getMaxHeight()` for containment). Depth extends downwards with `DataStore#extendClaim` (called by `AutoExtendClaimTask`, `BlockEventHandler` l.327).
- **Full-height change**: for country claims set lesser Y = `world.getMinHeight()`, greater Y = `world.getMaxHeight()-1` at creation/resize; make `extendClaim` a no-op for claims whose id is in the countries index; lookups use `ignoreHeight=true` semantic (the claim already spans the whole height so `contains` is true for any Y). Hook points: `DataStore#createClaim` / `#resizeClaim` (single choke point), `AutoExtendClaimTask.scheduleAsync` callers (2).
- Subdivisions = `Claim#children` (not in chunk map). Admin claims = `ownerID == null`.
- ID: `Long` from `nextClaimID` (`FlatFileDataStore` file `_nextClaimID`).
- Spatial index: `DataStore#chunksToClaimsMap` (chunk-hash → list). `getClaimAt` = O(1) hash + linear scan of claims in chunk; cached-claim fast path. Cheap.

## 4. Flows / hook points for the country validator
- Create: `PlayerEventHandler` l.~2002 (auto claim from subclaim tool) and l.~2153 (shovel second click) → `DataStore#createClaim`; `ClaimCommand#createClaim` (`/claim` cmd); `BlockEventHandler` l.354/376 (automatic starter claim for new players).
- Resize: shovel resize path → `DataStore#resizeClaim`.
- Delete: `/abandonclaim`, `/abandonallclaims`, admin deletes → `DataStore#deleteClaim`.
- Overlap check: `DataStore#createClaim` loop over `claims`; size / claim-block checks are in `PlayerEventHandler` (before create), not in `DataStore`.
- Hook: new `CountryHooks` interface consulted from `DataStore#createClaim`/`resizeClaim`/`deleteClaim` and from the shovel/command callers (keeps the diff small; D-02).

## 5. Trust / permissions
- `ClaimPermission`: Edit(owner), Manage, Build, Inventory(container), Access. `Claim#checkPermission` → `ClaimPermissionCheckEvent` → `getDefaultDenial`. Also permission-node trust (`[permission]`), `public`, `all`.
- Role mapping (§5.5 of task): OWNER=owner, OFFICER=Manage, CITIZEN=Build, GUEST=Inventory|Access (config). Country membership writes `Claim#setPermission` on **every** country claim; no second engine.

## 6. Protection listeners
Existing: BlockBreak/Place/MultiPlace/Burn/Ignite/Spread/FromTo/Form/Piston extend+retract/Dispense/Explode, EntityExplode, HangingPlace/Break, EntityChangeBlock, EntityBreakDoor, PlayerBucket*, PlayerInteract(+Entity, AtEntity), PlayerDropItem, EntityDamage*(+ByEntity), VehicleDamage, PotionSplash, CreatureSpawn, ItemFrame via Hanging events, Raid trigger, Cauldron, SignChange, Fish, EggThrow.
**Gaps for 26.x**: no handler for `io.papermc.paper.event.entity.EntityBreakEvent` / `EntityBreakByEntityEvent` (Cushion), nor `org.bukkit.event.entity.EntityPlaceEvent` (verified present in paper-api 26.3.build.277: `io/papermc/paper/event/entity/EntityBreakEvent`, `org/bukkit/event/entity/EntityPlaceEvent`, `org/bukkit/entity/Cushion`). Added in phase 6 as a Paper-only listener registered via `PlatformDetection` (Spigot unaffected).
Country flags (pvp, explosions, fire-spread, mob-griefing, public-interact, public-containers) are not in GP: implemented as a thin listener layered on top (phase 6), not by editing the 5 big handlers.

## 7. Economy / claim blocks
- **There is no economy code** (no Vault, no `/buyclaimblocks`, `/sellclaimblocks`): removed upstream. Claim blocks live in `PlayerData` (accrued + bonus), accrued by `DeliverClaimBlocksTask`.
- Decision: `claim-blocks.mode: DISABLED` default; country claims never consult claim blocks. `COEXIST` leaves GP behaviour for non-country (admin) paths. (D-04)

## 8. Persistence / threading
- Only `FlatFileDataStore` exists. Layout: `plugins/GriefPreventionData/ClaimData/<id>.yml`, `PlayerData/<uuid>`, `_nextClaimID`, `_schemaVersion`.
- `writeClaimToStorage` is `synchronized` and does **blocking file IO on the calling (main) thread**. `savePlayerData` spawns a raw `Thread` (`SavePlayerDataThread`). `FlatFileDataStore#close()` is empty.
- No JDBC anywhere. New Countries layer uses SQLite/MySQL with async executor (phase 3).

## 9. Scheduler use
| Use | Thread | Verdict |
|---|---|---|
| `AutoExtendClaimTask` | async scan of `ChunkSnapshot`s, then `runTask` for the apply | **safe** (snapshots copied on main; claim fields read async: benign race, `claim.getLesserBoundaryCorner()` read in ctor on main) |
| `CleanupUnusedClaimPreTask` / `FindUnusedClaimsTask` | async start → sync | `FindUnusedClaimsTask` runs `runTaskAsynchronously` and constructs `CleanupUnusedClaimPreTask`, which reads `DataStore` collections and PlayerData off-thread → **unsafe read** (race on `claims` list). Fix: run pre-task sync (phase 2). |
| `CustomLogger` | async timers (file IO only) | safe |
| `SavePlayerDataThread` | raw thread; file IO only | safe-ish, replaced by executor |
| Repeating sync: `DeliverClaimBlocksTask` (10 min), `FindUnusedClaimsTask` (config rate), visualization delayed tasks, `CheckForPortalTrapTask` | main | fine |
- Shutdown (`GriefPrevention#onDisable`): saves online players synchronously, `dataStore.close()` is a no-op; claims are written on change so nothing pending. No flush needed for GP; Countries layer flushes its write-behind queue (phase 3).

## 10. Dependencies verified
- paper-api: newest 26.3 stable in `repo.papermc.io` = `26.3.build.277-stable` (pinned).
- VaultUnlockedAPI: `net.milkbowl.vault:VaultUnlockedAPI:2.21` on `https://repo.codemc.org/repository/maven-public/` (README names `repo.codemc.io/repository/creatorfromhell/`, README example version 2.16, latest is 2.21). Package `net.milkbowl.vault2.economy`. `javap` confirms `Economy#supportsAsync`, BigDecimal API with leading `pluginName` String, `EconomyResponse#transactionSuccess`, `AsyncEconomy`, `EconomyFutures`.
- Legacy VaultAPI `com.github.MilkBowl:VaultAPI:1.7.1` via JitPack (pom resolves).
- HikariCP `7.1.0`, `org.xerial:sqlite-jdbc:3.55.0.0`, `org.mariadb.jdbc:mariadb-java-client:4.0.0` (Central). Paper does not bundle JDBC drivers for plugins: added through `libraries:` in `plugin.yml`. (Spigot also supports `libraries:`.) TODO(verify) at runtime: not tested on a live server (see TESTING.md).

## Required changes
| # | Change | Reason | Risk | Phase |
|---|---|---|---|---|
| 1 | `api-version` → 26.3, pin Paper API | target | low | 2 |
| 2 | Fix unsafe async read in `FindUnusedClaimsTask` | thread safety | low | 2 |
| 3 | Add `Scheduling` interface; Countries code uses it only | Folia-ready | low | 2 |
| 4 | New `libraries:` + provided Vault APIs | persistence/economy | low | 2/3 |
| 5 | `CountryHooks` into `DataStore#createClaim/resizeClaim/deleteClaim` + `extendClaim` no-op for country claims | full-height, validation | med | 4 |
| 6 | Disable player "plain" claim creation (shovel / `/claim` / starter claims) when countries enabled | rule: claim ⇒ country | med | 4 |
| 7 | SQL storage + write-behind + GP import | persistence | med | 3 |
| 8 | `TransactionService` + ledger + gateway | safe money | high | 5 |
| 9 | Paper-only `EntityBreakEvent`/`EntityPlaceEvent` listener | 26.x gap | low | 6 |
| 10 | Flags listener, commands, messages en/pl | features | med | 6 |
