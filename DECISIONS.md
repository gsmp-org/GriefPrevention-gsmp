# DECISIONS

Choices made where the spec left room or could not be followed literally. Each links to the audit item or spec section.

| ID | Decision | Why |
|---|---|---|
| D-01 | Keep `spigot-api` first on the classpath, `paper-api 26.3.build.277-stable` provided/optional. GP core stays Spigot-compatible; Countries runs only on Paper and switches itself off elsewhere. | Owner: "it can be not paper only but paper included". Spec §1 targets Paper. |
| D-02 | Countries lives inside the GP plugin (`dev.gsmp.countries`), plugged in through one small seam `me.ryanhamshire.GriefPrevention.CountryHooks` (no-op default). | Spec §0.3 (extend GP), AGENTS.md (minimal diff, upstream merges). AUDIT §4. |
| D-03 | World identity is `World#getKey()` everywhere in new code and storage. GP's own flat files keep world names (upstream format). On Spigot the key falls back to `minecraft:<name>`. | Spec §1. AUDIT §2. |
| D-04 | `claim-blocks.mode: DISABLED` denies plain player claims (shovel, `/claim`, chest auto-claims) with a pointer to `/country create`. `COEXIST` leaves GP claiming and claim blocks on. Country claims never use claim blocks. | Spec §3.9. GP has no economy code to disable (AUDIT §7). |
| D-05 | Artifact stays `GriefPrevention` (jar `GriefPrevention.jar`, plugin name `GriefPrevention`), config in `plugins/GriefPrevention/countries/`. | Spec: rename only if the repo has a project name; keeping the GP name keeps upstream merges and existing data paths. |
| D-06 | No shading. HikariCP, sqlite-jdbc and the MariaDB driver come through `libraries:`; Vault APIs are `provided`. Paper does not bundle JDBC drivers for plugins. | Spec §2. AUDIT §10. |
| D-07 | Commands use classic `plugin.yml` + `TabExecutor`, not Brigadier. | GP commands are classic; Brigadier would need `paper-plugin.yml` or lifecycle wiring that conflicts with Spigot compatibility (D-01). Spec allows keeping `plugin.yml` where migrating is risky. |
| D-08 | No PlaceholderAPI expansion. | Spec: "only if cheap"; it adds a compile dependency and a repo. |
| D-09 | GP's chunk index is reused as the spatial index; reservations live in a separate `ReservationBook` merged into the validator's view. | Spec §0.3; GP's index already gives O(1) lookups (AUDIT §3). |
| D-10 | Founding `min-distance` applies only at founding; growth uses `expansion.border-buffer`. Distances count adjacent blocks as 1. | Spec §5.4 asks to record this. |
| D-11 | Reservations expire after 60 s; one country per player (`max-per-player: 1`). | Spec §6.2, §4. |
| D-12 | SQL: `REPLACE INTO` upserts, no foreign keys, money stored as TEXT (exact BigDecimal), SQLite pool size 1 + one writer thread, MySQL stripes = pool size. | Portability across SQLite/MariaDB; exact money. |
| D-13 | Startup loads the database with blocking waits (migrations, countries, caps, BUILTIN balances) before the server ticks. JDBC still runs on the storage executor, never on the main thread; at runtime nothing waits on a future. Shutdown also waits (bounded by the flush timeout). | Protection and the BUILTIN provider must be complete before the first player joins; spec §7 shutdown flush. |
| D-14 | Economy is resolved one tick after enable through `ServicesManager` registrations: VaultUnlocked first, then legacy Vault, else none. Vault classes are referenced only from nested classes that load when the API exists. | Spec §2. Economy plugins register late. |
| D-15 | BUILTIN mode needs Vault or VaultUnlocked installed to be visible to other plugins (the API classes cannot be shaded without breaking service lookup). Without them it works for Countries only, with a warning. When another provider is at High priority or above, Countries falls back to SOFT and uses it. Registrations named "Countries" (our provider and Vault bridge wrappers of it) are ignored in that check. | Spec §5.6. |
| D-16 | Legacy Vault name-based calls on the BUILTIN provider resolve online players only. | Offline name lookups can block on a web request. |
| D-17 | Recovery never pays a payout twice: a payout whose change applied but whose payment is unconfirmed goes to `REFUND_FAILED` for admin review. Recovery checks are evaluated against a snapshot taken on the main thread. | Spec §6.7. |
| D-18 | Zone edges are drawn with particles when a player uses the shovel within 32 blocks of the edge (GP's visualization draws claims only). | Spec §5.2. |
| D-19 | Flags: `false` always blocks inside the country; `true` leaves GP's world rules in charge (`pvp=true` additionally cancels GP's `PreventPvPEvent` so fights in the claim are allowed). `explosions` maps to GP's per-claim explosion switch. `public-interact` / `public-containers` grant through `ClaimPermissionCheckEvent`. | Spec §5.5: no second permission engine. |
| D-20 | Paper 26.3 entity events (`EntityBreakEvent`, `EntityBreakByEntityEvent`, `EntityPlaceEvent`) are handled by a Paper-only listener for all GP claims, requiring Build trust. | AUDIT §6 gap. |
| D-21 | Entry/exit messages are only sent when the flag is set; texts allow MiniMessage colours and decorations only. | Player-written text must not carry click/hover tags. |
| D-22 | GP import keeps over-limit claims as `EXCLAVE` (or `MAIN`) rows with `over_limit = 1`; trust entries for players already in another country (or who own a country) are skipped and reported. | Spec §7 migration; one country per member. |
| D-23 | Unquoted `OFF`/`ON` in YAML (read as booleans) are accepted for enum keys; the bundled config quotes `"OFF"`. | Found by the config resource test. |
| D-24 | Exclave abandon refunds like a shrink (`shrink.refund-ratio` of the base price per block). | Spec lists `exclave abandon` without a price rule. |
| D-25 | Known gap: if the server crashes after the provider took the money but before the `WITHDRAWN` note is written, recovery treats the row as never withdrawn (void, no refund). The window is one async write; the ledger row and the provider's own logs show it. | No two-phase commit exists across an external economy plugin. |
| D-26 | `/countryadmin reload` cannot switch BUILTIN on or off, nor change storage; it says so and keeps the running values. | Provider registration and pools are start-time resources. |
