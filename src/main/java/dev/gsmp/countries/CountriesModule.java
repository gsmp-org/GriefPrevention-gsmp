package dev.gsmp.countries;

import dev.gsmp.countries.command.BalanceCapCommand;
import dev.gsmp.countries.command.CountryAdminCommand;
import dev.gsmp.countries.command.CountryCommand;
import dev.gsmp.countries.config.CountriesConfig;
import dev.gsmp.countries.economy.BalanceCapService;
import dev.gsmp.countries.economy.BuiltinCore;
import dev.gsmp.countries.economy.BuiltinGateway;
import dev.gsmp.countries.economy.DelegatingGateway;
import dev.gsmp.countries.economy.EconomyGateway;
import dev.gsmp.countries.economy.TransactionService;
import dev.gsmp.countries.gp.CountryHooksImpl;
import dev.gsmp.countries.gp.GpBridge;
import dev.gsmp.countries.i18n.Lang;
import dev.gsmp.countries.listener.FlagListener;
import dev.gsmp.countries.listener.PaperEntityListener;
import dev.gsmp.countries.listener.PresenceListener;
import dev.gsmp.countries.migration.GpImporter;
import dev.gsmp.countries.sched.BukkitScheduling;
import dev.gsmp.countries.sched.Scheduling;
import dev.gsmp.countries.service.CountryService;
import dev.gsmp.countries.service.RecoveryProbe;
import dev.gsmp.countries.storage.CachedCapStore;
import dev.gsmp.countries.storage.Database;
import dev.gsmp.countries.storage.SqlStorage;
import dev.gsmp.countries.storage.StripedExecutor;
import dev.gsmp.countries.storage.ThreadGuard;
import dev.gsmp.countries.storage.WriteBehind;
import dev.gsmp.countries.territory.ReservationBook;
import me.ryanhamshire.GriefPrevention.CountryHooks;
import me.ryanhamshire.GriefPrevention.GriefPrevention;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Boots and stops the Countries layer inside GriefPrevention. Needs Paper (Adventure / MiniMessage); on other servers
 * it stays off and GriefPrevention behaves as upstream.
 */
public final class CountriesModule
{
    private final GriefPrevention plugin;
    private final Logger log;
    private final File folder;
    private final Scheduling scheduling;
    private volatile CountriesConfig config;
    private Lang lang;
    private Database db;
    private StripedExecutor executor;
    private SqlStorage sql;
    private WriteBehind writeBehind;
    private CachedCapStore capStore;
    private DelegatingGateway gateway;
    private BalanceCapService caps;
    private TransactionService tx;
    private CountryService service;
    private final List<Scheduling.Task> tasks = new ArrayList<>();
    private final List<Object> registeredProviders = new ArrayList<>();
    private volatile boolean closing;

    private CountriesModule(@NotNull GriefPrevention plugin)
    {
        this.plugin = plugin;
        this.log = plugin.getLogger();
        this.folder = new File(plugin.getDataFolder(), "countries");
        this.scheduling = new BukkitScheduling(plugin);
    }

    /** Starts the module. Returns null (and leaves GriefPrevention untouched) when it cannot run. */
    public static @Nullable CountriesModule enable(@NotNull GriefPrevention plugin)
    {
        if (!classExists("net.kyori.adventure.text.minimessage.MiniMessage"))
        {
            plugin.getLogger().warning("Countries needs Paper (Adventure/MiniMessage). Running as plain GriefPrevention.");
            return null;
        }
        CountriesModule m = new CountriesModule(plugin);
        try
        {
            m.start();
            return m;
        }
        catch (RuntimeException | IOException e)
        {
            plugin.getLogger().log(Level.SEVERE, "Countries failed to start; running as plain GriefPrevention", e);
            m.stopQuietly();
            return null;
        }
    }

    static boolean classExists(String name)
    {
        try
        {
            Class.forName(name, false, CountriesModule.class.getClassLoader());
            return true;
        }
        catch (ClassNotFoundException | LinkageError e)
        {
            return false;
        }
    }

    public @NotNull CountriesConfig config()
    {
        return config;
    }

    public @NotNull CountryService service()
    {
        return service;
    }

    public @NotNull TransactionService transactions()
    {
        return tx;
    }

    public @NotNull SqlStorage storage()
    {
        return sql;
    }

    public @NotNull EconomyGateway gateway()
    {
        return gateway;
    }

    public @NotNull Scheduling scheduling()
    {
        return scheduling;
    }

    public boolean isClosing()
    {
        return closing;
    }

    // ------------------------------------------------------------------ startup

    private void start() throws IOException
    {
        if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("cannot create " + folder);
        saveDefault("config.yml");
        saveDefault("messages_en.yml");
        saveDefault("messages_pl.yml");
        config = readConfig();
        lang = new Lang(config.locale(), folder, log);

        ThreadGuard guard = new ThreadGuard(config.threadGuards(), Bukkit::isPrimaryThread);
        db = new Database(config.storage(), folder.toPath(), guard);
        executor = new StripedExecutor(db.stripeCount(config.storage()));
        // Startup only: the server is not ticking yet, and protection must be complete before the first player joins.
        int applied = executor.submit("migrate", () -> db.migrate(log)).join();
        if (applied > 0) log.info("Countries: applied " + applied + " database migration(s)");
        sql = new SqlStorage(db, executor);
        writeBehind = new WriteBehind(executor, log);
        capStore = new CachedCapStore(sql, writeBehind);
        capStore.load(sql.loadCaps().join());

        gateway = new DelegatingGateway();
        caps = new BalanceCapService(this::config, capStore, gateway, uuid ->
        {
            Player p = Bukkit.getPlayer(uuid);
            return p != null && p.hasPermission("countries.bypass.balancecap");
        }, log);
        tx = new TransactionService(scheduling, gateway, sql, capStore, caps, System::currentTimeMillis, log);
        service = new CountryService(new GpBridge(plugin), this::config, lang, tx, caps, capStore, gateway, sql, writeBehind,
                new ReservationBook(System::currentTimeMillis), log, System::currentTimeMillis);
        service.load(sql.loadCountries().join());

        if (config.economy().balanceCap().mode() == CountriesConfig.CapMode.BUILTIN) startBuiltinEconomy();

        CountryHooks.instance = new CountryHooksImpl(service);

        if (sql.getMeta(GpImporter.META_KEY).join().isEmpty())
        {
            new GpImporter(plugin, service, sql, log).run(folder);
        }

        register("country", new CountryCommand(this));
        register("countryadmin", new CountryAdminCommand(this));
        register("balancecap", new BalanceCapCommand(this));
        var pm = plugin.getServer().getPluginManager();
        pm.registerEvents(new FlagListener(service), plugin);
        pm.registerEvents(new PresenceListener(service, caps, scheduling, log), plugin);
        if (classExists("io.papermc.paper.event.entity.EntityBreakEvent"))
        {
            pm.registerEvents(new PaperEntityListener(service), plugin);
        }

        // write-behind flush every 5 s
        tasks.add(scheduling.runTimer(() -> writeBehind.flush(), 100L, 100L));
        // economy plugins register in their own onEnable: resolve one tick after the server finished loading plugins
        tasks.add(scheduling.runLater(this::afterPluginsLoaded, 1L));
        for (String w : config.warnings()) log.warning("Countries config: " + w);
        log.info("Countries enabled (" + service.all().size() + " countries, storage " + config.storage().type() + ")");
    }

    private void register(String name, TabExecutor executor)
    {
        PluginCommand cmd = plugin.getCommand(name);
        if (cmd == null)
        {
            log.warning("Command /" + name + " is missing from plugin.yml");
            return;
        }
        cmd.setExecutor(executor);
        cmd.setTabCompleter(executor);
    }

    private void saveDefault(String name) throws IOException
    {
        File target = new File(folder, name);
        if (target.exists()) return;
        try (InputStream in = CountriesModule.class.getClassLoader().getResourceAsStream("countries/" + name))
        {
            if (in == null) throw new IOException("bundled countries/" + name + " is missing");
            Files.copy(in, target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private CountriesConfig readConfig()
    {
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(new File(folder, "config.yml"));
        Map<String, Object> flat = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : yaml.getValues(true).entrySet())
        {
            if (!(e.getValue() instanceof ConfigurationSection)) flat.put(e.getKey(), e.getValue());
        }
        return CountriesConfig.load(flat);
    }

    /** /countryadmin reload: config and messages, never data. Storage settings need a restart. */
    public @NotNull List<String> reload()
    {
        CountriesConfig fresh = readConfig();
        CountriesConfig.CapMode running = config.economy().balanceCap().mode();
        List<String> notes = new ArrayList<>(fresh.warnings());
        if (fresh.economy().balanceCap().mode() != running && (running == CountriesConfig.CapMode.BUILTIN || fresh.economy().balanceCap().mode() == CountriesConfig.CapMode.BUILTIN))
        {
            notes.add("economy.balance-cap.mode BUILTIN on/off needs a restart; keeping " + running);
            fresh = fresh.withCapMode(running);
        }
        if (!fresh.storage().equals(config.storage())) notes.add("storage settings need a restart");
        config = fresh;
        lang.reload(fresh.locale(), folder, log);
        for (String n : notes) log.warning("Countries reload: " + n);
        return notes;
    }

    // ------------------------------------------------------------------ economy

    private void startBuiltinEconomy()
    {
        CountriesConfig.Economy e = config.economy();
        Map<java.util.UUID, BigDecimal> balances = sql.loadBalances().join();
        BuiltinCore core = new BuiltinCore(e.builtinFractionalDigits(), e.builtinStartingBalance(), uuid ->
        {
            if (config.economy().balanceCap().mode() == CountriesConfig.CapMode.OFF) return null;
            Player p = Bukkit.getPlayer(uuid);
            if (p != null && p.hasPermission("countries.bypass.balancecap")) return null;
            BigDecimal def = config.economy().balanceCap().defaultCap();
            BigDecimal bought = capStore.cached(uuid);
            return bought == null ? def : bought.max(def);
        }, (uuid, amount) -> writeBehind.mark("balance:" + uuid, () -> sql.writeBalance(uuid, amount)), balances);
        gateway.set(new BuiltinGateway(core, ""));
        // Other plugins can only see the built-in economy through an installed Vault / VaultUnlocked API.
        if (classExists("net.milkbowl.vault2.economy.Economy")) registeredProviders.add(BuiltinRegistrar.registerUnlocked(plugin, core));
        if (classExists("net.milkbowl.vault.economy.Economy")) registeredProviders.add(BuiltinRegistrar.registerLegacy(plugin, core));
        if (registeredProviders.isEmpty())
        {
            log.warning("BUILTIN economy is active for Countries only: install Vault or VaultUnlocked so other plugins can use it");
        }
        log.info("Countries built-in economy active (" + balances.size() + " accounts)");
    }

    private void afterPluginsLoaded()
    {
        if (config.economy().balanceCap().mode() == CountriesConfig.CapMode.BUILTIN)
        {
            EconomyGateway other = EconomyResolver.strongerThanBuiltin(plugin, config.economy().currency(), scheduling, registeredProviders);
            if (other != null)
            {
                log.warning("Another economy provider (" + other.describe() + ") is registered at High priority or above. "
                        + "BUILTIN balance-cap mode falls back to SOFT and Countries uses that provider.");
                for (Object p : registeredProviders) Bukkit.getServicesManager().unregister(p);
                registeredProviders.clear();
                config = config.withCapMode(CountriesConfig.CapMode.SOFT);
                gateway.set(other);
            }
        }
        else
        {
            gateway.set(EconomyResolver.resolve(plugin, config.economy().currency(), scheduling));
        }
        log.info("Countries economy: " + gateway.describe());
        runRecovery();
    }

    private void runRecovery()
    {
        RecoveryProbe probe = new RecoveryProbe(service.all(), capStore::cached);
        tx.recover(probe).whenComplete((lines, err) ->
        {
            if (err != null) log.log(Level.SEVERE, "Countries ledger recovery failed", err);
            else if (!lines.isEmpty()) log.warning("Countries ledger recovery resolved " + lines.size() + " pending entries: " + lines);
        });
    }

    // ------------------------------------------------------------------ shutdown

    public void disable()
    {
        closing = true;
        CountryHooks.instance = new CountryHooks();
        for (Scheduling.Task t : tasks) t.cancel();
        for (Object p : registeredProviders) Bukkit.getServicesManager().unregister(p);
        registeredProviders.clear();
        int timeout = config.storage().shutdownFlushSeconds();
        if (writeBehind != null && !writeBehind.closeAndFlush(timeout))
        {
            log.severe("Countries: storage did not finish within " + timeout + " s");
        }
        if (db != null) db.close();
        log.info("Countries disabled, data flushed");
    }

    private void stopQuietly()
    {
        CountryHooks.instance = new CountryHooks();
        try
        {
            if (executor != null) executor.shutdownAndAwait(5, java.util.concurrent.TimeUnit.SECONDS);
            if (db != null) db.close();
        }
        catch (RuntimeException ignored)
        {
            // already failing
        }
    }

    /** Sends a localized message (for the command classes). */
    public void send(@NotNull CommandSender to, @NotNull String key, String... kv)
    {
        lang.send(to, key, kv);
    }

    public @NotNull Lang lang()
    {
        return lang;
    }
}
