# Countries (GriefPrevention fork for Paper 26.3)

A fork of [GriefPrevention](https://github.com/GriefPrevention/GriefPrevention) that adds countries: players found a
country for a small fee, grow it with money, buy separate exclaves and share land with members. All land is still GP
claims, so GP's protection, shovel, visualization, subdivisions and trust commands keep working.

| | |
|---|---|
| Server | Paper 26.3 (Countries layer); on Spigot/other servers the jar runs as plain GriefPrevention |
| Java | 25 |
| Build | Maven, `mvn -B clean verify` → `target/GriefPrevention.jar` |
| Status | Feature-complete, **not yet tested on a live server** (see [TESTING.md](TESTING.md)) |

## Install

- Server: **Paper 26.3**, **Java 25**. On Spigot or another non-Paper server the Countries layer stays off and the jar
  behaves like plain GriefPrevention.
- Drop `target/GriefPrevention.jar` into `plugins/`. Paper downloads HikariCP, SQLite JDBC and the MariaDB driver
  from Maven Central on first start (`libraries:` in `plugin.yml`), so the server needs outbound access to Maven
  Central once.
- Economy (optional, soft dependencies):
  - **VaultUnlocked** (preferred; BigDecimal, multi-currency, async-capable) or
  - original **Vault** plus an economy plugin, or
  - `economy.balance-cap.mode: BUILTIN`: Countries is the economy (see below).
  Without any economy, paid features are disabled with a message; protection, members and flags keep working.
  Prices of `0` never touch the economy.
- Files: `plugins/GriefPrevention/countries/config.yml`, `messages_en.yml`, `messages_pl.yml`, `countries.db` (SQLite),
  `migration-report.txt`, `gp-backup-<time>/`.

## First start and GP data

On the first start Countries imports existing GP claims (once; `/countryadmin import-gp` runs it again for claims that
are not in a country yet):
- the GP data folder is copied to `countries/gp-backup-<time>/` first;
- each player's largest top-level claim becomes the main claim of a country named after the player (a numeric suffix
  is added when the name is taken);
- other claims become exclaves while the limits allow; the rest stay with the country flagged **over-limit**
  (protected, can shrink, cannot grow);
- claims are made full height; subdivisions stay; trust becomes roles (manager → officer, build → citizen,
  container/access → guest);
- `migration-report.txt` lists zone intersections, over-limit countries, distance conflicts and skipped trust.

## Rules in short

- Every player-owned top-level claim belongs to a country (`claim-blocks.mode: DISABLED`). Admin claims are unchanged.
  `COEXIST` keeps plain GP claims and claim blocks for servers that want both.
- Country claims are rectangles from the world's minimum to maximum height (read at runtime), never auto-extended
  downwards and never expired by GP's inactivity cleanup.
- Founding: square of `founding.initial-size` centred on the player, or the last two shovel clicks (within 5 minutes)
  up to `founding.max-initial-size`. It must keep `founding.min-distance` edge-to-edge from every other country
  (EUCLIDEAN or CHEBYSHEV), stay out of protected zones and fit the limits.
- Expansion and shrink: `/country expand|shrink <dir> <blocks>` or the shovel (corner drag). Growing keeps
  `expansion.border-buffer` from other countries (the founding distance applies only at founding). A move is priced as
  the net change.
- Exclaves: `/country exclave select`, click two corners with the shovel, `/country exclave info|buy`, then
  `/country confirm`. An exclave that touches your land and forms a rectangle with it is merged.
- Protected zones: one per dimension around (0,0), CIRCLE or SQUARE, tested against the whole rectangle (closest
  point), not just its corners. `countries.bypass.zones` ignores them.

## Commands

| Command | What |
|---|---|
| `/country create <name>` (`/kraj zaloz`) | found a country (shows price, then `/country confirm`) |
| `/country confirm` / `cancel` | confirm or cancel the pending action |
| `/country info [name]`, `list`, `map`, `zones` | information |
| `/country expand|shrink <north|south|east|west|all> <blocks>` | resize the claim you stand in (else the main claim) |
| `/country exclave select|info|buy|list|abandon` | exclaves |
| `/country invite|kick|promote|demote|transfer <player>`, `accept`, `leave`, `disband` | members |
| `/country flag <flag> <value>` | flags: `pvp`, `explosions`, `fire-spread`, `mob-griefing`, `public-interact`, `public-containers` (true/false), `entry-message`, `exit-message` (MiniMessage colours, `none` clears) |
| `/country overflow claim` | pay out money parked above your balance cap |
| `/balancecap [upgrade]` | show or buy the next cap tier |
| `/countryadmin reload` | reload config and messages (not data) |
| `/countryadmin ledger [player]` | latest ledger rows (REFUND_FAILED rows need action) |
| `/countryadmin resolve <id> [refund|accept]` | retry a failed refund, or mark it handled |
| `/countryadmin setlimit <country> <key> <value>` | per-country limit override |
| `/countryadmin delete <country>` | delete a country and its land (no refund) |
| `/countryadmin import-gp`, `zones` | import plain GP claims, show zones of all worlds |

Polish sub-command aliases (`/kraj zaloz|potwierdz|anuluj|lista|mapa|powieksz|zmniejsz|eksklawa|zapros|akceptuj|wyrzuc|opusc|awansuj|degraduj|przekaz|rozwiaz|flaga|strefy|nadwyzka`) map to the English ones.

## Permissions

| Node | Default | |
|---|---|---|
| `countries.use` | true | `/country`, `/balancecap` |
| `countries.create` | true | found a country |
| `countries.exclave` | true | buy exclaves |
| `countries.balancecap.upgrade` | true | buy cap tiers |
| `countries.admin` | op | `/countryadmin`, act as owner in any country |
| `countries.bypass.zones` | op | ignore protected zones |
| `countries.bypass.distance` | op | ignore min-distance and border buffer |
| `countries.bypass.limits` | op | ignore size and count limits |
| `countries.bypass.balancecap` | false | no balance cap |
| `countries.limit.<name>` | false | use `limits.permission-overrides.<name>` (highest value per key wins) |

## Roles

| Role | GP trust | Can |
|---|---|---|
| OWNER | owner | everything, transfer, disband |
| OFFICER | Manager | resize, buy exclaves (the owner pays unless `economy.officers-pay-self`), invite/kick/promote/demote lower ranks, flags |
| CITIZEN | Build | build, containers, interact |
| GUEST | Access or Container (`country.guest-trust`) | interact or containers |

## Money handling

Every payment and refund goes through one `TransactionService`: validate on the main thread → reserve the land (60 s)
→ ledger row `PENDING` (async) → withdraw (legacy Vault on the main thread; VaultUnlocked async when the provider
supports it) → apply → `COMMITTED`. A failure after the withdrawal refunds (`REFUNDED`); a failed refund is
`REFUND_FAILED`, logged at SEVERE and listed in `/countryadmin ledger`. On start, `PENDING` rows older than 5 minutes
are resolved against the data. Amounts are `BigDecimal`, rounded HALF_EVEN to the provider's digits. One operation per
player at a time.

## Balance cap modes (read this)

Vault and VaultUnlocked have no idea of a balance cap, and any plugin can deposit money without Countries knowing.

- **OFF** (default): no cap.
- **SOFT**: Countries never pays a player above their cap; the excess goes to an overflow ledger
  (`/country overflow claim` pays it out when there is room). `/balancecap upgrade` buys tiers. Optional
  `clamp-on-join` moves money above the cap into the overflow on join (logged). **SOFT mode cannot stop deposits made
  by other plugins** (jobs, shops, `/eco give`): it only limits what Countries pays and, with clamp-on-join, corrects
  balances when the player joins.
- **BUILTIN**: Countries registers its own economy provider (VaultUnlocked and legacy Vault, priority High), stores
  balances in its database (BigDecimal) and rejects any deposit above the cap, whoever makes it. Use it only when the
  server has no other economy plugin. Other plugins can see it only if Vault or VaultUnlocked is installed (they supply
  the API classes). If another provider is registered at High or above, Countries warns, falls back to SOFT and uses
  that provider.

## Storage

`storage.type: SQLITE` (one writer, WAL, busy_timeout) or `MYSQL`/`MARIADB` (HikariCP pool). Schema migrations are in
`src/main/resources/db/migrations`. Everything is loaded into memory on start; changes are written behind (coalesced
per entity, in order per key) every 5 seconds and flushed on shutdown within `storage.shutdown-flush-timeout-seconds`.
GP's own claim files stay where GP keeps them; the Countries database adds countries, members, flags, claim kinds,
ledger, caps, overflow and (BUILTIN) balances.

## Configuration

See the commented `config.yml` (`src/main/resources/countries/config.yml`); every key from the spec is there.
Invalid values log a warning and fall back to the default.

## Build and tests

```
export JAVA_HOME=/path/to/jdk-25
mvn -B clean verify
```

The jar is `target/GriefPrevention.jar`. Tests cover geometry, zones, the validator, pricing, cap modes, the
transaction pipeline and ledger recovery, SQLite repositories, write-behind, the GP import plan, config and message
files, and static platform checks. Manual in-game checks: `TESTING.md`.

## Project docs

- [AUDIT.md](AUDIT.md): audit of the GriefPrevention code base this fork builds on.
- [DECISIONS.md](DECISIONS.md): every choice and deviation from the spec.
- [TESTING.md](TESTING.md): automated test map and the manual in-game checklist.
- [CHANGELOG.md](CHANGELOG.md)
- [docs/countries/SPEC.md](docs/countries/SPEC.md): the original task spec; [docs/countries/STATUS.md](docs/countries/STATUS.md): work status.
- [AGENTS.md](AGENTS.md): rules for commits and pull requests.

## Based on GriefPrevention

GriefPrevention is the self-service anti-griefing plugin by Ryan Hamshire and contributors. Upstream code stays in
`me.ryanhamshire.GriefPrevention` / `com.griefprevention` so upstream changes can still be merged; Countries code is in
`dev.gsmp.countries`. For GP's own features (claims, trust, `/trapped`, chat moderation) see the
[GriefPrevention documentation](https://r.griefprevention.com/docs).

Licensed under the GNU GPL v3 or later, like upstream: see [LICENSE.txt](LICENSE.txt).
