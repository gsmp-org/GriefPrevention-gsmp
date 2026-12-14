# CHANGELOG

## Unreleased: Countries

### Added
- Countries layer (`dev.gsmp.countries`) for Paper 26.3 / Java 25: founding with entry fee and confirmation,
  full-height rectangular claims, protected spawn zones (CIRCLE/SQUARE, whole-rectangle test), size and count limits
  with permission overrides, expansion/shrink (commands and shovel), exclaves with merge, roles mapped onto GP trust,
  country flags, entry/exit messages, chat map.
- Economy: VaultUnlocked (preferred) and legacy Vault gateways found through `ServicesManager`; one
  `TransactionService` with ledger, reservations, refunds and startup recovery; BigDecimal money.
- Balance cap modes OFF / SOFT (overflow ledger, tiers, clamp-on-join) / BUILTIN (own economy provider).
- Storage: SQLite or MySQL/MariaDB through HikariCP (`libraries:`), versioned migrations, write-behind with shutdown
  flush, thread guard.
- One-time import of GP claims into countries with backup and `migration-report.txt`.
- Paper-only protection for `EntityBreakEvent` / `EntityBreakByEntityEvent` / `EntityPlaceEvent`.
- Commands `/country` (`/kraj`, Polish aliases), `/countryadmin`, `/balancecap`; messages in English and Polish.
- `CountryHooks` seam in GP (`DataStore`, shovel, abandon commands, claim cleanup).

### Changed
- `api-version: 26.3`; Paper API pinned to `26.3.build.277-stable`.
- GP's unused-claim cleanup reads claim data on the main thread (was async).
- Plain player claims are refused while `claim-blocks.mode: DISABLED` (default).

### Fixed
- Founding from shovel corners never used the selection (click time was truncated to an int).
- Unquoted `OFF` in YAML (parsed as boolean) broke `economy.balance-cap.mode`.
