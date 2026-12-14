# Agent Task: Turn this GriefPrevention fork into a "Countries" land-claim plugin for Paper 26.3

You are working inside a fork of **GriefPrevention** (GP). Your job is to assess the existing codebase, then extend and refactor it into a country-founding / territory-expansion plugin for **Paper 26.3**, with Vault-compatible economy, async persistence (SQLite / MySQL via HikariCP) and safe money handling.

Finish the whole task in this run. Do not stop to ask questions. Whenever something is ambiguous, pick the default given in this prompt (or the most conservative reasonable option), write it down in `DECISIONS.md`, and keep going.

Working name: **Countries** (artifact id `countries`, base package `dev.<yourorg>.countries` for new code). Rename only if the repo already has a project name; keep GP's `me.ryanhamshire.GriefPrevention` package for code you keep from upstream, so future upstream merges stay possible.

---

## 0. How to work

1. Do the phases **in order**. Each phase ends with a green build (`mvn -B clean verify`) and a commit (if the repo is a git repo) with a clear message.
2. Before you write any feature code, finish **Phase 1 (Audit)** and write `AUDIT.md`. Every later decision must be traceable to the audit or to this prompt.
3. Prefer **extending GP's existing systems** (Claim, DataStore, PlayerData, trust levels, the shovel tool, visualization, protection listeners) over writing parallel systems. Replace a GP subsystem only when the audit shows it can't meet a requirement below, and record why in `DECISIONS.md`.
4. Check every external fact (Maven coordinates, API method names, repository URLs) against the real source: the Paper Javadocs and Maven repo, the VaultUnlockedAPI GitHub README, Maven Central. Do not invent coordinates. If network access is blocked, say so in the final report and leave a clearly marked `TODO(verify)`.
5. If you are one of several parallel agents, follow the work split in §12 and only touch the files your package owns.

---

## 1. Target platform (checked December 2026)

| Item | Value |
|---|---|
| Server | **Paper 26.3** (stable). Don't target 26.4 unless told to. |
| Java | **Java 25** (required by Minecraft 26.1+). Set `maven.compiler.release=25`. |
| Paper API | `io.papermc.paper:paper-api`, repo `https://repo.papermc.io/repository/maven-public/`, scope `provided`. Since 26.1 the version format is `<mcversion>.build.<build>-<status>`, e.g. `26.3.build.<N>-stable`. Look up the newest 26.3 stable build in the repo and pin it exactly. |
| Build | **Maven** (keep GP's `pom.xml`; if the fork uses Gradle, convert to Maven and record that). Use `maven-shade-plugin` with relocation for anything you shade. |
| Folia | **Out of scope.** Do not set `folia-supported: true`. Put all scheduling behind a small `Scheduling` interface (see §7) so Folia can be added later without touching feature code. |

Paper 26.x changes that matter here:
- Server jars are no longer obfuscated and Paper dropped its remapper. **No NMS / CraftBukkit internals or reflection.** Use only the Paper API.
- `World#getName` / `WorldInfo#getName` are marked obsolete → **identify worlds by `World#getKey()`** (NamespacedKey) in config, storage and logic. Keep UUID as a secondary key.
- 26.3 removed the experimental flag from much of the API and added `EntityBreakEvent` / `EntityBreakByEntityEvent` (for the new cushion entities). Protection must cover these too (see §5.4).
- Vertical bounds: always read `World#getMinHeight()` and `World#getMaxHeight()` at runtime, never hard-code -64/320. Datapacks can change them.

---

## 2. Dependencies to assess and wire

| Dependency | How | Notes |
|---|---|---|
| Paper API 26.3 | `provided` | See above. |
| **Economy: VaultUnlocked (preferred) + legacy Vault API (fallback)** | `provided`, `softdepend` | Build against **VaultUnlockedAPI** (`net.milkbowl.vault2.economy.Economy`, BigDecimal-based, multi-currency, version 2.20+). VaultUnlockedAPI 2.20 also adds `AsyncEconomy` and the `EconomyFutures` helper, which uses async when the provider supports it and falls back to sync otherwise. Also compile against the legacy **VaultAPI** (`net.milkbowl.vault.economy.Economy`, `com.github.MilkBowl:VaultAPI:1.7.1` via JitPack) for servers that still run original Vault plus an old economy plugin. Get the exact VaultUnlockedAPI coordinates and repo from its README. Detect providers through `ServicesManager` registrations, not plugin names. |
| HikariCP | Prefer `libraries:` in `plugin.yml` (Paper downloads it from Maven Central); otherwise shade and relocate to `<base>.libs.hikari`. | Check which approach GP already uses for JDBC. |
| SQLite JDBC (`org.xerial:sqlite-jdbc`) and MySQL/MariaDB driver | Check whether Paper 26.3 still bundles them at runtime. If it doesn't, add them via `libraries:`. | Record the result in `AUDIT.md`. |
| Adventure / MiniMessage | Bundled with Paper | Use for all new messages. |
| Brigadier commands | Paper `LifecycleEvents.COMMANDS` | New commands use Paper's Brigadier API. Existing GP commands may stay in `plugin.yml` if migrating them is risky. |
| PlaceholderAPI | optional `softdepend` | Only if cheap: `%countries_name%`, `%countries_area%`, `%countries_area_max%`, `%countries_balance_cap%`. |
| Tests | JUnit 5 (+ AssertJ) | Use MockBukkit only if a release that supports Paper 26.3 exists. Otherwise test only pure logic (geometry, pricing, validation, transaction state machine, DB repositories against a temp SQLite file). |

Delete dependencies the fork no longer needs (for example old Vault shims or unused metrics) and list them in `AUDIT.md`.

---

## 3. Phase 1: Audit the GriefPrevention fork (write `AUDIT.md`)

Read the code and answer every item below with file and class references. This is the most important phase; later phases rely on it.

**Build and platform**
1. Build tool, current Java target, current Bukkit/Paper API version, shaded libraries, `plugin.yml` vs `paper-plugin.yml`, `api-version`.
2. Uses of NMS, CraftBukkit, reflection, `World#getName`, hard-coded heights (`0`, `256`, `-64`, `320`), deprecated APIs, or APIs removed in 26.x. Produce a list and fix all of them in Phase 2.

**Claim model**
3. How a `Claim` stores bounds: lesser/greater corners, Y handling, how depth extends when players build below the claim. Write down exactly what has to change to get **full-height claims** (world min height to max height, always).
4. Subdivisions (children), admin claims, the claim ID scheme, how claims are indexed spatially (chunk hash map?), and the cost of a `getClaimAt` lookup.
5. Claim creation, resize and delete flows: the golden-shovel handlers, `/abandonclaim`, `/extendclaim`, and where overlap checks and size and claim-block checks happen. These are the **hook points** for the country validator (§5).

**Trust, permissions, protection**
6. The trust levels (Access, Container, Build, Manager), permission-node trust, and `/trust` commands. How they map onto country roles (§5.5).
7. The protection listeners: block, entity, player, inventory, explosion, fluid flow, pistons, raids. List the gaps for 26.x content (cushions / `EntityBreakEvent`, new blocks and entities).

**Economy and claim blocks**
8. How GP's claim-block accrual works (accrued + bonus blocks) and how `/buyclaimblocks` / `/sellclaimblocks` talk to Vault: sync or async, double or BigDecimal, how failures are handled.
9. Decide (and record): country area is governed by **money + hard limits** (§5), not by GP claim blocks. Default: claim-block accrual and buy/sell are **disabled for country claims** (`claim-blocks.mode: DISABLED`). Keep the code behind a config switch `COEXIST` for servers that want both.

**Persistence and threading**
10. Map `FlatFileDataStore` and `DatabaseDataStore`: which thread they write on, whether writes block the main thread, connection handling, and the schema.
11. Every `BukkitScheduler` / `runTask*` use: which run async while touching world, entity or player state (that is a bug), and which repeating tasks exist (claim cleanup, accrual, visualization).
12. Shutdown behaviour: are pending writes flushed?

**Output**: `AUDIT.md` with one section per item, plus a **"Required changes"** table (change, reason, risk, phase).

---

## 4. Domain model

Add these on top of GP's `Claim`:

- **Country**: `id`, `name` (unique, case-insensitive, 3–24 chars, validated by regex), `owner UUID`, `worldKey` of its capital, `createdAt`, `flags`, `members`, `mainClaimId`, `exclaveClaimIds`, `totalArea` (cached).
- **Main claim (capital territory)**: a top-level GP claim, rectangular in X/Z, **always full height** (`world.getMinHeight()` to `world.getMaxHeight() - 1`).
- **Exclave**: another top-level GP claim owned by the same country, also full height. It doesn't touch the main claim (touching or overlapping a claim of the same country should **merge** into the existing claim when the result is still a rectangle; otherwise it stays a separate exclave).
- **Subdivisions**: GP subdivisions inside a country's claims stay available for internal plots.
- Rule: **every player-owned top-level claim belongs to exactly one country.** Players can no longer make "plain" GP claims (admin claims are unaffected). Default `countries.max-per-player: 1`.

Geometry helpers (pure Java, unit-tested): `Rect(minX, minZ, maxX, maxZ)` inclusive, `area()`, `intersects()`, `edgeDistance(other, metric)`, `intersectsProtectedZone(zone)`, `expand(direction, n)`.

---

## 5. Features and acceptance criteria

### 5.1 Founding a country (small entry fee)

`/country create <name>` (alias `/kraj zaloz <name>`):
- The founding claim is a square of side `founding.initial-size` (default **21**, odd, centred on the player's block X/Z), or the player's current shovel selection if it is valid and within `founding.max-initial-size`.
- Validation (all must pass, each with its own message):
  1. The player has no country yet (or is under `max-per-player`).
  2. The name is valid and unique.
  3. The world is allowed (`worlds.enabled` / `worlds.disabled`, by world key).
  4. **Minimum distance**: the edge-to-edge horizontal distance from the new rectangle to **every claim of every other country** is ≥ `founding.min-distance` (default **200**). Metric is set by `founding.distance-metric: EUCLIDEAN | CHEBYSHEV`, default `EUCLIDEAN`. Admin claims count too unless `founding.ignore-admin-claims: true`.
  5. Doesn't intersect a **protected zone** (§5.2).
  6. Within the size limits (§5.3).
  7. The player can pay `founding.cost` (default **500.0**).
- Payment and creation go through the transaction pipeline (§6). On success: the country is created, the boundary is shown with GP's visualization, and a broadcast goes out if enabled.
- `/country create` with `confirm-required: true` (default) first shows the price and area, then needs `/country confirm` within `confirm-timeout-seconds` (default 30).

### 5.2 Protected spawn zones (common, neutral ground)

- One zone per dimension, centre **(0, 0)**, set **per environment** with optional **per-world-key overrides**:
  - `NORMAL` (Overworld): radius 200
  - `NETHER`: radius 200
  - `THE_END` (main island): radius 200
- `shape: CIRCLE | SQUARE` per zone. CIRCLE means the claim rectangle intersects the zone if the **closest point of the rectangle** to (0,0) has `sqrt(dx² + dz²) <= radius`. SQUARE means the rectangle intersects `[-r, r] × [-r, r]`. **Test the whole rectangle, not just its corners.** A rectangle can cross the zone with all four corners outside it.
- No founding, expansion, resize, exclave purchase, or merge may result in any claim of a country intersecting a zone. Admin claims and players with `countries.bypass.zones` are exempt.
- Existing claims that already intersect a zone (imported from GP) are **not deleted**. They are listed in the migration report and cannot grow into the zone.
- `/country zones` shows the zone for the current world, and the shovel visualization shows the zone edge when the player is within 32 blocks of it.

### 5.3 Square bounds, full height, hard size limits

- All country claims are full-height rectangles. GP's "extend claim downward" logic must become a no-op for country claims, and lookups ignore Y for them.
- Limits (config, with optional permission-based overrides `countries.limit.<name>` chosen by highest value):
  - `limits.max-total-area` (main + all exclaves, in blocks², default **40 000**)
  - `limits.max-side-length` for any single claim (default **250**)
  - `limits.min-side-length` (default **5**)
  - `limits.max-exclaves` (default **5**)
  - `limits.max-exclave-area` per exclave (default **2 500**)
- Owners and managers can **resize / move edges** with GP's shovel (corner drag) and with `/country expand <north|south|east|west|all> <blocks>` and `/country shrink <dir> <blocks>`. "Moving" a claim is an expand on one side plus a shrink on the other, priced as the net change.

### 5.4 Expansion, exclaves, and protection

**Expansion** (grow the main claim or an exclave):
- Must not overlap any other claim. It must keep `expansion.border-buffer` (default **10**) blocks of edge distance to **other countries' claims** (the 200-block founding distance only applies at founding; record this decision), must stay out of protected zones, and must fit within the limits.
- Price is `expansion.price-per-block × added area`, with optional progressive pricing: `expansion.progressive.enabled`, and a multiplier that grows with `totalArea / max-total-area` (`expansion.progressive.max-multiplier`, default 2.0).
- Shrinking refunds `shrink.refund-ratio` (default **0.5**) of the base price per removed block. Refunds go through §6 and are subject to the balance cap (§5.6).

**Exclaves** (a detached piece):
- Selection: `/country exclave select` turns on exclave mode for the shovel. Left-click / right-click set two corners (a 1×1 column is allowed when `exclaves.min-side-length: 1`). `/country exclave info` shows area and price. `/country exclave buy` asks for confirmation, then `/country confirm`.
- Exclaves are full height. Price is `exclaves.base-fee + exclaves.price-per-block × area × exclaves.price-multiplier` (defaults 100, 2.0, 1.5).
- Same validation as expansion (buffer, zones, limits, `max-exclaves`), plus:
  - `exclaves.allow-other-worlds` (default **false**)
  - `exclaves.max-distance-from-capital` (0 means unlimited; default 0)
- If a new exclave touches an existing claim of the same country and the union is a rectangle, merge them.

**Protection (keep GP's engine, make sure it covers this)**: non-members can't break or place blocks, open containers, use doors/buttons/levers/trapdoors/gates, interact with entities (item frames, armor stands, animals, villagers, cushions via `EntityBreakEvent`/`EntityPlaceEvent`), use buckets, set fire, push pistons across the border, let liquids flow across the border, or damage things with explosions. Fix any gaps the audit found.

### 5.5 Members, roles, flags

Map onto GP trust levels; do not build a second permission engine.

| Role | GP trust | Can |
|---|---|---|
| OWNER | (owner) | everything, transfer, disband |
| OFFICER | Manager | resize/expand, buy exclaves (owner pays unless `economy.officers-pay-self: true`), invite/kick members below them, set flags |
| CITIZEN | Build | build/break, containers, interact |
| GUEST | Container or Access (configurable) | containers or interaction only |

Commands: `/country invite|accept|kick|leave|promote|demote|transfer|disband|info [name]|list|map|flag <flag> <value>`.

Country flags (stored per country, enforced by the protection listeners): `pvp`, `explosions`, `fire-spread`, `mob-griefing`, `public-interact`, `public-containers`, `entry-message`, `exit-message`. Defaults are in config.

Disband: needs confirmation and refunds `disband.refund-ratio` (default 0) of what was spent, through §6.

### 5.6 Balance cap (limit on how much server currency a player may hold)

Vault and VaultUnlocked have **no notion of a balance cap**, and other plugins can deposit money without this plugin knowing. That's why the cap has explicit modes:

```
economy.balance-cap.mode: OFF | SOFT | BUILTIN
```

- **OFF**: unlimited (equivalent to `unlimited: true`).
- **SOFT** (default when the cap is enabled): this plugin
  - never deposits beyond a player's cap (refunds above the cap go to an **overflow ledger** in the plugin DB; `/country overflow claim` pays it out once there is room),
  - offers `/balancecap` (info) and `/balancecap upgrade` (buy the next tier),
  - optionally `clamp-on-join` (default **false**): moves any excess above the cap into the overflow ledger when the player joins, for servers that want soft enforcement against outside deposits. Log every clamp.
- **BUILTIN**: the plugin **registers its own economy provider** (VaultUnlocked `Economy` plus legacy `Economy` adapters, `ServicePriority.High`), stores balances in its own DB using `BigDecimal` (scale from config, default 2), and **rejects any deposit that would exceed the cap**, whoever calls it. Only use this when the server has no other economy plugin. On startup, warn and fall back to SOFT if another provider is registered with a higher priority.

Cap settings: `default-cap` (default **100 000**) and `tiers:` a list of `{cap, price}` bought in order with `/balancecap upgrade`. The upgrade price is withdrawn **before** the new cap is saved, through §6. `bypass` permission `countries.bypass.balancecap`.

---

## 6. Money handling: safe and atomic

Every paid operation (found, expand, exclave, cap upgrade) and every refund (shrink, disband, overflow payout) goes through one `TransactionService`. No other class may call the economy provider.

Pipeline for a purchase:
1. **Validate on the main thread** against the in-memory spatial index and limits.
2. **Reserve**: take a per-player lock and add a **pending reservation** of the target rectangle to the spatial index, so two concurrent purchases can't grab the same land or break the min-distance rule. Reservations expire after 60 s.
3. **Write a ledger row** `PENDING` (id, player, type, amount BigDecimal, payload JSON, created_at) **asynchronously**.
4. **Withdraw** with the economy gateway: check `has()` and the cap rules first, then withdraw and check the response (`transactionSuccess()` / the VaultUnlocked response type). Legacy Vault providers run on the **main thread**. A VaultUnlocked provider that reports `supportsAsync()` may use `EconomyFutures` / `AsyncEconomy`.
5. **Apply** the change in memory, then persist it async. On success, mark the ledger `COMMITTED`.
6. **On any failure after a successful withdrawal**: deposit the amount back (refund), mark `REFUNDED`, and tell the player. If the refund itself fails, mark `REFUND_FAILED`, log at SEVERE, and show it in `/countryadmin ledger`.
7. **On startup**, scan for `PENDING` rows older than 5 minutes and resolve them: if the claim change exists in the DB, mark `COMMITTED`; otherwise refund and mark `REFUNDED`.

Other rules:
- Use **`BigDecimal`** inside the plugin. Convert to `double` only at the legacy Vault boundary, rounding with `HALF_EVEN` to the provider's `fractionalDigits()`.
- Never call `.join()` / `.get()` on a future from the main thread.
- One operation per player at a time (per-player lock). A second command while one is pending gets a "transaction in progress" message.
- When no economy provider is present: paid features are disabled with a clear message, and free features (protection, members, flags) keep working. Prices of `0` skip the economy completely.

---

## 7. Threading and persistence

**Threading (Paper)**
- World, entity, player and inventory access, plus legacy Vault calls, happen **only on the main thread**.
- JDBC happens **only off the main thread**, on a dedicated executor: a single-thread executor for SQLite (one writer); a pool for MySQL that matches the Hikari pool size. Add a debug guard: repository methods throw `IllegalStateException` if called on the primary thread (`Bukkit.isPrimaryThread()`), behind `debug.thread-guards: true` (default true in tests and false in production).
- Hop back to the main thread with the `Scheduling` interface (`runSync`, `runAsync`, `runLater`, `runTimer`), implemented on Paper's scheduler. Replace any GP async task that touches world state.

**Persistence**
- Backend: `storage.type: SQLITE | MYSQL` (also accept `MARIADB`), with HikariCP (pool settings in config; SQLite uses WAL mode and `busy_timeout`).
- Schema, with versioned migrations (`schema_version` table, plain SQL files in `resources/db/migrations/V1__init.sql` and so on): `countries`, `country_members`, `country_flags`, `claims` (GP fields plus `country_id`, `kind MAIN|EXCLAVE`, `world_key`), `ledger`, `balance_caps`, `overflow`, and `balances` (BUILTIN mode only).
- Startup loads everything into memory (as GP does) and builds the spatial index (chunk-key → claims). Writes are **write-behind**: dirty flags, coalesced per entity, flushed by the async executor in order per country.
- Shutdown: stop accepting commands, flush all pending writes with a timeout (`storage.shutdown-flush-timeout-seconds`, default 15), then close Hikari.
- **Migration from GP**: on first start, if GP data exists (flat file or GP DB), import it. Each player's largest top-level claim becomes a country main claim (named `<player>` with a numeric suffix if taken); their other top-level claims become exclaves if limits allow, otherwise they stay as legacy claims owned by that country and flagged `over-limit` (protected, not expandable). Subdivisions and trust carry over. Back up the old data folder before import and write `migration-report.txt` (zone intersections, over-limit countries, distance conflicts).

---

## 8. Default `config.yml` (implement exactly these keys, with comments)

```yaml
config-version: 1
locale: en            # en | pl  (ship messages_en.yml and messages_pl.yml)

worlds:
  enabled: []         # empty = all; world keys like "minecraft:overworld"
  disabled: []

founding:
  cost: 500.0
  initial-size: 21
  max-initial-size: 51
  min-distance: 200
  distance-metric: EUCLIDEAN   # EUCLIDEAN | CHEBYSHEV
  ignore-admin-claims: false
  broadcast: true

protected-zones:
  defaults:
    NORMAL:   { enabled: true, center-x: 0, center-z: 0, radius: 200, shape: CIRCLE }
    NETHER:   { enabled: true, center-x: 0, center-z: 0, radius: 200, shape: CIRCLE }
    THE_END:  { enabled: true, center-x: 0, center-z: 0, radius: 200, shape: CIRCLE }
  per-world: {}       # "minecraft:overworld": { radius: 300, shape: SQUARE }

limits:
  max-total-area: 40000
  max-side-length: 250
  min-side-length: 5
  max-exclaves: 5
  max-exclave-area: 2500
  permission-overrides: {}   # vip: { max-total-area: 80000, max-exclaves: 10 }

expansion:
  price-per-block: 1.0
  border-buffer: 10
  progressive: { enabled: true, max-multiplier: 2.0 }

shrink:
  refund-ratio: 0.5

exclaves:
  base-fee: 100.0
  price-per-block: 2.0
  price-multiplier: 1.5
  min-side-length: 1
  allow-other-worlds: false
  max-distance-from-capital: 0

disband:
  refund-ratio: 0.0

claim-blocks:
  mode: DISABLED      # DISABLED | COEXIST

confirm-required: true
confirm-timeout-seconds: 30

economy:
  currency: ""        # VaultUnlocked currency id; empty = provider default
  officers-pay-self: false
  balance-cap:
    mode: OFF         # OFF | SOFT | BUILTIN
    default-cap: 100000
    clamp-on-join: false
    tiers:
      - { cap: 250000, price: 10000 }
      - { cap: 500000, price: 50000 }
      - { cap: 1000000, price: 150000 }
  builtin:
    starting-balance: 0
    fractional-digits: 2

country:
  max-per-player: 1
  name-regex: "^[A-Za-z0-9_\\-]{3,24}$"
  guest-trust: ACCESS   # ACCESS | CONTAINER
  default-flags:
    pvp: false
    explosions: false
    fire-spread: false
    mob-griefing: false
    public-interact: false
    public-containers: false

storage:
  type: SQLITE        # SQLITE | MYSQL | MARIADB
  sqlite-file: countries.db
  mysql: { host: localhost, port: 3306, database: countries, username: root, password: "", params: "useSSL=false" }
  pool: { maximum-pool-size: 8, minimum-idle: 2, connection-timeout-ms: 10000 }
  shutdown-flush-timeout-seconds: 15

debug:
  thread-guards: false
```

Validate the config on load (ranges, odd `initial-size`, tiers ascending). Invalid values log a clear warning and fall back to the default; they never crash the plugin. `/countryadmin reload` reloads config and messages without touching data.

---

## 9. Commands and permissions

Player: `/country` (alias `/kraj`) with `create, confirm, cancel, info, list, map, expand, shrink, exclave select|info|buy|list|abandon, invite, accept, kick, leave, promote, demote, transfer, disband, flag, zones, overflow claim`; `/balancecap [upgrade]`. Tab completion for all subcommands, directions, flags, member names and country names.

Admin: `/countryadmin reload | ledger [player] | resolve <ledgerId> | setlimit <country> <key> <value> | delete <country> | import-gp | zones`.

Permissions (with `plugin.yml` defaults): `countries.use` (true), `countries.create` (true), `countries.exclave` (true), `countries.balancecap.upgrade` (true), `countries.admin` (op), `countries.bypass.zones` (op), `countries.bypass.distance` (op), `countries.bypass.limits` (op), `countries.bypass.balancecap` (false), `countries.limit.<name>` (false).

---

## 10. Messages

- All new player-facing text lives in `messages_en.yml` and `messages_pl.yml` (MiniMessage format, with placeholders like `<price>`, `<area>`, `<limit>`, `<distance>`). No hard-coded strings in code.
- Every rejection says **why** and gives the numbers, for example "Too close to <country> (142 / 200 blocks)", "Would enter the spawn zone (radius 200)", "Exceeds area limit (41 200 / 40 000)", "Not enough money (320.00 / 500.00)".
- Prices are formatted with the provider's `format()` when one is available.

---

## 11. Testing and verification

1. **Unit tests** (required): `Rect` geometry, including the rectangle-crosses-circle-with-all-corners-outside case; edge distance for both metrics; zone checks for CIRCLE and SQUARE; the validator (each rule pass and fail); pricing (flat, progressive, exclave, refunds); the cap logic for every mode; the ledger state machine, including crash recovery of `PENDING` rows.
2. **Repository tests** against a temp SQLite file: migrations apply from empty, CRUD round-trips, write-behind ordering.
3. **Concurrency test**: two simulated purchases of overlapping land, where only one may succeed, with exactly one withdrawal.
4. **Smoke test** (if the environment allows a network download): fetch the Paper 26.3 server jar, start it with the plugin and a stub economy provider, check that it enables with no errors or warnings from this plugin, then stop it cleanly. If you can't, write `TESTING.md` with a manual test checklist covering every acceptance criterion in §5.
5. Static checks: no `org.bukkit.craftbukkit` / `net.minecraft` imports; no JDBC calls outside the repository package; no `getName()` used as a world identifier.

---

## 12. Optional split for parallel agents

If several agents work at once, agree on the interfaces in Phase 2 first (`Rect`, `CountryService`, `TerritoryValidator`, `PricingService`, `TransactionService`, `EconomyGateway`, `Repository<*>`, `Scheduling`). Then split:

- **A, Core/Audit**: Phases 1–2, the platform upgrade, `Scheduling`, the config loader, messages.
- **B, Territory**: the model, geometry, validator, zones, GP claim integration (full height, shovel, visualization), migration from GP.
- **C, Economy**: `EconomyGateway` (VaultUnlocked + legacy), `TransactionService`, the ledger, the balance cap, the BUILTIN provider.
- **D, Persistence**: HikariCP, migrations, repositories, write-behind, shutdown flush.
- **E, Commands/Protection/Tests**: Brigadier commands, roles and flags, protection gaps, the test suite, `TESTING.md`.

A single agent does all of this itself, in phase order.

---

## 13. Phases

1. **Audit**: write `AUDIT.md` (§3).
2. **Platform upgrade**: Java 25, Paper 26.3 API, remove internals and deprecated APIs, world keys, runtime heights, `Scheduling`, fix unsafe async tasks. The plugin must still behave like GP.
3. **Persistence**: the new storage layer, migrations, GP import.
4. **Territory**: the country model, full-height claims, the validator, zones, limits, founding, expansion and shrink, exclaves.
5. **Economy**: the gateway, the transaction pipeline, the ledger and recovery, pricing, the balance cap (OFF / SOFT / BUILTIN).
6. **Members, flags, protection gaps, commands, messages (en + pl).**
7. **Tests, smoke test, docs.**

---

## 14. Definition of done

- `mvn -B clean verify` passes; the shaded jar is in `target/`.
- The plugin enables on Paper 26.3 / Java 25 and disables cleanly, with all data flushed.
- Every acceptance criterion in §5 is implemented, and covered by a test or a `TESTING.md` step.
- No JDBC on the main thread, no world access off it, no NMS.
- Docs: `README.md` (install, dependencies, config reference, commands, permissions, balance cap modes explained honestly), `AUDIT.md`, `DECISIONS.md`, `TESTING.md`, `CHANGELOG.md`. Keep upstream GP's license file and notices.

**Final report** (your last message): what was built; every deviation from this prompt and why; open `TODO(verify)` items; known limitations, which must include "SOFT balance cap mode cannot stop deposits made by other plugins"; and how to run the tests.
