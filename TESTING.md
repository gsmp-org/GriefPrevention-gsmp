# TESTING

## Automated

```
export JAVA_HOME=/path/to/jdk-25
mvn -B clean verify
```

| Area | Test class |
|---|---|
| `Rect` geometry, edge distance (both metrics), CIRCLE/SQUARE zones incl. rectangle crossing a circle with all corners outside | `GeometryTest` |
| Founding / expansion / exclave validator, each rule pass and fail; pricing (flat, progressive, exclave, refunds, net move) | `TerritoryTest` |
| Transaction pipeline, ledger state machine, refund paths, crash recovery of `PENDING`, busy lock, rounding, no-economy, zero price, **two overlapping purchases → one success, one withdrawal** | `EconomyTest` |
| Balance cap OFF / SOFT / BUILTIN, overflow, clamp-on-join, tiers | `EconomyTest`, `BuiltinTest` |
| Recovery probe per ledger type | `RecoveryProbeTest` |
| SQLite: migrations from empty, CRUD round trips, ledger queries, write-behind coalescing and per-key order, shutdown flush, thread guard | `StorageTest` |
| Config defaults, invalid values, overrides; bundled `config.yml` = defaults with no warnings | `ConfigTest`, `ResourcesTest` |
| en/pl message keys identical; every key used in code exists | `ResourcesTest` |
| GP import plan (main/exclaves/over-limit, names) | `ImportPlanTest` |
| No `craftbukkit`/`net.minecraft` imports, JDBC only in `storage`, no world `getName()` identifiers | `StaticChecksTest` |

MockBukkit is not used (no release for Paper 26.3 was available), so Bukkit-facing code is covered by the manual list.

## Smoke test (not run here)

The build environment could not reach `fill.papermc.io` / `api.papermc.io` / Mojang, so the server smoke test was
not run. To run it yourself: Paper 26.3 (latest stable build), Java 25, this jar, plus Vault/VaultUnlocked and any
economy plugin (or `balance-cap.mode: BUILTIN`). Start, check the console has no errors or warnings from
GriefPrevention/Countries apart from expected config notes, run `/stop`, check "Countries disabled, data flushed".

## Manual checklist (Paper 26.3)

Setup: two players A and B (not op), one op. Economy with A and B at 10 000. Default config.

### Founding (§5.1)
- [ ] A: `/country create Alpha` at x=1000,z=1000 shows price 500 and area 441, then `/country confirm` → country created, boundary shown, broadcast sent, balance 9 500.
- [ ] Claim spans world min to max height: dig to bedrock / build to the limit inside → protected for B.
- [ ] A: `/country create Beta` → "already own the maximum".
- [ ] Bad names: `ab`, `bad name!`, an existing name (any case) → each its own message.
- [ ] B at 1 150,1 000: `/country create Bravo` → "Too close to Alpha (… / 200 blocks)". B at 1 300,1 000 → OK.
- [ ] `founding.distance-metric: CHEBYSHEV` + reload: diagonal case changes as expected.
- [ ] Admin claim near B: counts for distance; with `ignore-admin-claims: true` it does not.
- [ ] Two shovel clicks 30 blocks apart then `/country create` → selection used; > `max-initial-size` → rejected.
- [ ] Not enough money → "Not enough money (x / 500.00)". No economy installed → "No economy plugin…"; `founding.cost: 0` works without economy.
- [ ] `/country confirm` after 30 s → expired. `/country cancel` → cancelled.
- [ ] World in `worlds.disabled` → refused.

### Protected zones (§5.2)
- [ ] Found at 150,150 (overworld) → "Would enter the spawn zone (radius 200)". Same in nether and end.
- [ ] Rectangle crossing the circle with all corners outside (e.g. x −250..250, z 180..190) → refused.
- [ ] `shape: SQUARE` per world override → square test applies.
- [ ] `/country zones` shows the zone; shovel within 32 blocks of the edge shows particles.
- [ ] Op with `countries.bypass.zones` can found inside.

### Full height and limits (§5.3)
- [ ] Building below the claim does not extend it (GP auto-extend off for country claims).
- [ ] `/country expand north 300` → "Side too long"; shrink below 5 → "Side too short"; area over 40 000 → "Exceeds area limit".
- [ ] `countries.limit.vip` with `permission-overrides.vip.max-total-area: 80000` raises the limit.
- [ ] Shovel corner drag on own claim: shows price, `/country confirm` applies; B (citizen) cannot resize.

### Expansion, shrink, exclaves (§5.4)
- [ ] Expand toward B's country to 5 blocks away → refused by border buffer (10).
- [ ] Expand price = added area × 1.0 × progressive multiplier; shrink refunds 50 %.
- [ ] `/country exclave select`, two shovel corners, `info` shows price `100 + 2 × area × 1.5`, `buy` + `confirm` → exclave created, full height.
- [ ] Exclave touching the main claim and forming a rectangle → merged; L-shape → separate exclave.
- [ ] 6th exclave → "Too many exclaves (5 / 5)"; exclave over 2 500 → refused; other world → refused.
- [ ] `/country exclave abandon` inside an exclave → refund, claim gone. `/abandonclaim` on country land → refused with pointer.

### Protection (§5.4)
- [ ] B (non-member) cannot break/place, open chests, use doors/buttons/levers/trapdoors/gates, item frames, armor stands, animals, villagers, buckets, fire.
- [ ] Cushion entities: B cannot break (`EntityBreakByEntityEvent`) or place (`EntityPlaceEvent`) them inside A's land.
- [ ] Pistons pushing across the border, lava/water flowing in, TNT/creeper outside → land unchanged.

### Members, roles, flags (§5.5)
- [ ] `/country invite B`, B `/country accept` → B builds (CITIZEN). `promote` → OFFICER can expand (owner pays). `demote` twice → GUEST: interact only (or containers with `guest-trust: CONTAINER`).
- [ ] Officer cannot kick/promote another officer. Owner cannot `leave`. `transfer B` + confirm → B owner, A officer.
- [ ] Flags: `pvp false` blocks PvP inside, `pvp true` allows it; `explosions true` lets TNT break blocks; `fire-spread false` stops spread; `mob-griefing false` stops endermen; `public-interact true` lets strangers use buttons; `public-containers true` chests.
- [ ] `entry-message <green>Welcome` / `exit-message …` shown on crossing; `none` clears.
- [ ] `/country info`, `list`, `map`, tab completion for sub-commands, directions, flags, members, country names; `/kraj zaloz` works.
- [ ] `disband` + confirm → land released; with `disband.refund-ratio: 0.5` half of the spent money is refunded.

### Balance cap (§5.6)
- [ ] `mode: SOFT`, `default-cap: 1000`, A at 900, shrink refund of 300 → 100 paid, 200 in overflow; `/country overflow claim` after spending pays it out.
- [ ] `/balancecap` shows cap and next tier; `/balancecap upgrade` withdraws first, then the cap rises.
- [ ] `clamp-on-join: true`, give A money above the cap with another plugin, rejoin → excess moved to overflow, console logs it.
- [ ] `mode: BUILTIN` with Vault installed and no other economy: `/eco`-style deposits above the cap from another plugin are rejected; balances survive restart.
- [ ] `mode: BUILTIN` with another economy registered at High → console warning, SOFT fallback.

### Money safety (§6)
- [ ] Two players buy overlapping exclaves at the same moment → exactly one succeeds, one withdrawal in the ledger.
- [ ] Spam `/country confirm` during a purchase → "A transaction is already in progress".
- [ ] Kill the server (`kill -9`) right after a confirm → on restart `PENDING` rows older than 5 min are resolved; `/countryadmin ledger` shows the result.
- [ ] Force an apply failure (e.g. another plugin cancels claim creation) → money refunded, ledger `REFUNDED`.

### Persistence (§7)
- [ ] SQLite and MariaDB both start, migrate and reload data after restart.
- [ ] `/stop` right after a change → change present after restart ("data flushed" in console).
- [ ] Fresh server with existing GP claims → countries imported, `gp-backup-*` and `migration-report.txt` written; second start does not import again.
- [ ] `/countryadmin reload` with a broken value → warning, default used, plugin keeps running.
