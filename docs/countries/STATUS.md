# Countries — work status / handoff

Read first: `docs/countries/SPEC.md` (full task spec, 7 phases), `AGENTS.md` (commit/PR rules), `AUDIT.md`.
Branch: `claude/peaceful-dirac-qwjbs1`. New code package: `dev.gsmp.countries`. GP code stays `me.ryanhamshire.GriefPrevention`.

## Build setup

- JDK 25: `apt-get install openjdk-25-jdk-headless`, then `export JAVA_HOME=/usr/lib/jvm/java-25-openjdk-amd64` before each `mvn`.
- Network hosts needed: repo.papermc.io, hub.spigotmc.org, jitpack.io, repo.codemc.org. In a cloud session, Maven may need a proxy entry in `~/.m2/settings.xml` (use the session's HTTPS proxy).
- `mvn -B -q compile` passes. Last full `mvn -B clean verify` ran before most new code. **Run it again.**

## User decisions

- "it can be not paper only but paper included": keep spigot-api first on the classpath, paper-api `26.3.build.277-stable` is optional/provided. GP core stays Spigot-compatible. The Countries module needs Paper (Adventure/MiniMessage) and disables itself on non-Paper servers.
- "do all 7 phases in one go": finish without asking questions. Record each choice in `DECISIONS.md`.

## Gotchas

- Paper-only methods on Bukkit classes do not compile, because spigot-api comes first on the classpath. Examples: `World#getKey`, `NamespacedKey#asString`. Use a `Keyed` cast plus `toString()`, and an `Audience` cast to send Components.
- `ClaimPermission` values: Edit, Manage, Build, **Container**, Access.
- `DataStore.deleteClaim(claim, bool, bool)` is package-private. Use `deleteClaim(claim)`.
- VaultUnlocked API: `net.milkbowl.vault2.economy.*`. Legacy Vault: `net.milkbowl.vault.economy.*`.

## Phase status

| Phase | Status |
|---|---|
| 1 Audit | DONE: `AUDIT.md` |
| 2 Platform | DONE: Java 25, api-version 26.3, world keys, `Scheduling`, unsafe async fixed in `CleanupUnusedClaimPreTask` |
| 3 Persistence | DONE: `storage/` (Hikari, SQLite/MariaDB, migrations `db/migrations`, `WriteBehind`, `SqlStorage`, `CachedCapStore`). GP import **TODO** |
| 4 Territory | Core DONE (`geometry/`, `config/`, `territory/`, `model/`, `gp/GpBridge`, `service/CountryService`). Wiring **TODO** |
| 5 Economy | Core DONE (`economy/`: ledger, `TransactionService`, recovery, gateways, `BalanceCapService`, Builtin*). Wiring **TODO** |
| 6 Members/flags/commands/messages | Member/flag logic is in `CountryService`. Commands, listeners and messages are **TODO** |
| 7 Tests/docs | 67 new unit tests pass (`src/test/java/dev/gsmp/countries`). Docs other than AUDIT are **TODO** |

## GP hook seam (done)

`me/ryanhamshire/GriefPrevention/CountryHooks.java` uses a static `instance` that is a no-op by default. GP calls it from:
- `DataStore.createClaim` (`denyPlainClaim` → `CreateClaimResult.deniedByHook`)
- `extendClaim` (country claims skipped)
- `resizeClaimWithChecks` (`interceptResize`)
- `PlayerEventHandler` shovel (`handleShovelClick`)
- `GriefPrevention` abandon handlers (`denyAbandon`)
- `CleanupUnusedClaimPreTask` (`isCountryClaim` → no expiry)

The module must install a subclass of `CountryHooks` that delegates to `CountryService`:
- `isCountryClaim`
- `denyPlainClaim`: return false while `bridge.isBridgeActive()`; otherwise tell the player to use /country create
- `interceptResize` → `interceptShovelResize`
- `handleShovelClick` → `onShovelClick`, plus `showZoneEdge`
- `denyAbandon`: true for country claims

## Next steps (in order)

1. `dev.gsmp.countries.CountriesModule`:
   - Paper check: is `net.kyori.adventure.text.minimessage.MiniMessage` present?
   - Save resource `countries/config.yml` to `<data>/countries/config.yml`. Load it with `YamlConfiguration.getValues(true)`, skipping section values, then `CountriesConfig.load`.
   - Create `Lang`. Create `Database` and run `migrate`. Create `StripedExecutor(db.stripeCount(...))`, `SqlStorage`, `WriteBehind`, `CachedCapStore` (load `loadCaps`).
   - Economy resolver, run 1 tick after enable: VaultUnlocked first, then legacy Vault, then `NoEconomyGateway`. Use a delegating gateway so `TransactionService` can be built early.
   - BUILTIN: `BuiltinCore`, registered at ServicePriority.High as both Economy types. Fall back to SOFT with a warning if another provider is at ≥ High.
   - Construct `BalanceCapService` and `TransactionService` (the clock is `System::currentTimeMillis`), then `CountryService`.
   - Load countries asynchronously, then call `service.load` on the main thread.
   - Startup recovery via `ChangeProbe`, keyed by ledger type, using the payload JSON (`Json.read`):
     - FOUNDING: name exists
     - EXPANSION/SHRINK: claim rect == `to`
     - EXCLAVE: a claim covers `rect`
     - DISBAND: country gone
     - CAP_UPGRADE: cap == `cap`
   - Periodic `writeBehind.flush()`.
   - Shutdown `closeAndFlush(storage.shutdownFlushSeconds)`.
   - Hook into `GriefPrevention.onEnable` (end) and `onDisable` (before `dataStore.close()`).
2. Commands (classic `CommandExecutor` + `TabCompleter`, already declared in `plugin.yml`):
   - `/country` (alias `/kraj`): create, info, list, map, expand/shrink `<dir> <n>`, exclave select|info|buy|list|abandon, disband, transfer, invite/accept/leave/kick, promote/demote, flag, confirm, cancel, zones, overflow claim
   - `/countryadmin`: reload|ledger|resolve|setlimit|delete|import-gp|zones
   - `/balancecap [upgrade]`
3. Listeners:
   - Flags: pvp, fire-spread, mob-griefing, and `ClaimPermissionCheckEvent` grants for public-interact/public-containers.
   - Entry/exit messages.
   - Join: clamp-on-join, plus `service.forget` on quit.
   - Paper-only protection listener (`EntityBreakEvent`, `EntityBreakByEntityEvent`, `EntityPlaceEvent`), registered only when those classes exist.
4. Resources:
   - `countries/config.yml`: default keys from SPEC.md.
   - `countries/messages_en.yml` and `messages_pl.yml`. Their key sets must match. They need every key used in `CountryService` / `TerritoryValidator` (grep `lang.send` and `Failure.of`).
5. GP import (`migration/`): see SPEC.md. Back up the data folder, make the largest claim the main claim, turn trust into roles, sanitise names, make claims full-height, write `migration-report.txt`, set meta `gp_imported`.
6. Tests:
   - Static checks: no craftbukkit/nms imports, JDBC only in `storage`, no `getName()` used as a world id.
   - en/pl message-key parity.
7. Docs: `README.md`, `DECISIONS.md`, `TESTING.md`, `CHANGELOG.md`. The README must say "SOFT balance cap mode cannot stop deposits made by other plugins".
8. Run `mvn -B clean verify`, commit (AGENTS.md format), push, then write the final report (deviations, `TODO(verify)`, limitations, how to run tests).

## Decisions so far (move into DECISIONS.md)

- The module lives inside the GP plugin. The countries config is a separate file.
- GP's chunk index is reused.
- Reservations expire after 60s. Block distance is measured with adjacent = 1. Founding distance applies only at founding; expansion uses `border-buffer`.
- SQL uses `REPLACE INTO`, no foreign keys, and money is stored as TEXT. SQLite pool = 1.
- One country per player.
- Legacy Vault name lookups work for online players only.
- No Brigadier, no PlaceholderAPI. Zone edges are drawn with particles.
- Payouts are never paid twice in recovery (they go to REFUND_FAILED for admin review).
- Known gap: a crash between the withdraw and the `WITHDRAWN` note write can lose money.
- Shutdown uses `.join()`.
