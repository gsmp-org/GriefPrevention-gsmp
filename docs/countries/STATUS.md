# Countries — work status / handoff

Read first: `docs/countries/SPEC.md` (full task spec, 7 phases), `AGENTS.md` (commit/PR rules), `AUDIT.md`.
Branch: `claude/focused-darwin-groz0m` (earlier: `claude/peaceful-dirac-qwjbs1`). New code package: `dev.gsmp.countries`. GP code stays `me.ryanhamshire.GriefPrevention`.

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
| 2 Platform | DONE |
| 3 Persistence | DONE, incl. GP import (`migration/GpImporter`) |
| 4 Territory | DONE, wired through `gp/CountryHooksImpl` |
| 5 Economy | DONE, wired in `CountriesModule` (`EconomyResolver`, `BuiltinRegistrar`, `DelegatingGateway`, `RecoveryProbe`) |
| 6 Members/flags/commands/messages | DONE: `command/`, `listener/`, `resources/countries/*.yml` |
| 7 Tests/docs | DONE: 145 tests; `README.md` → `docs/countries/README.md`, `DECISIONS.md`, `TESTING.md`, `CHANGELOG.md` |

Entry point: `dev.gsmp.countries.CountriesModule.enable(GriefPrevention)` (end of `GriefPrevention#onEnable`),
`disable()` before `dataStore.close()` in `onDisable`.

## Open items

- Live smoke test on a Paper 26.3 server (network blocked here). Checklist in `TESTING.md`.
- TODO(verify): VaultUnlocked bridge registrations of our BUILTIN provider are skipped by provider name "Countries".
- TODO(verify): `libraries:` download of HikariCP 7.1.0 / sqlite-jdbc 3.55.0.0 / mariadb-java-client 4.0.0 on a live server.

## Decisions

Moved to `DECISIONS.md`. Earlier notes:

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
