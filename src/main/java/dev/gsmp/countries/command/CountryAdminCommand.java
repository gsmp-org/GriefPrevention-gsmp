package dev.gsmp.countries.command;

import dev.gsmp.countries.CountriesModule;
import dev.gsmp.countries.economy.LedgerEntry;
import dev.gsmp.countries.migration.GpImporter;
import me.ryanhamshire.GriefPrevention.GriefPrevention;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** /countryadmin reload | ledger [player] | resolve &lt;id&gt; [refund|accept] | setlimit | delete | import-gp | zones */
public final class CountryAdminCommand implements TabExecutor
{
    static final List<String> SUBS = List.of("reload", "ledger", "resolve", "setlimit", "delete", "import-gp", "zones");
    static final List<String> LIMIT_KEYS = List.of("max-total-area", "max-side-length", "min-side-length", "max-exclaves", "max-exclave-area");

    private final CountriesModule module;

    public CountryAdminCommand(@NotNull CountriesModule module)
    {
        this.module = module;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args)
    {
        if (module.isClosing()) return true;
        if (!sender.hasPermission("countries.admin"))
        {
            module.send(sender, "err.no-permission");
            return true;
        }
        String sub = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        switch (sub)
        {
            case "reload" ->
            {
                List<String> notes = module.reload();
                module.send(sender, "admin.reloaded", "warnings", String.valueOf(notes.size()));
                for (String n : notes) module.send(sender, "admin.warning", "text", n);
            }
            case "ledger" -> ledger(sender, args.length > 1 ? args[1] : null);
            case "resolve" ->
            {
                if (args.length < 2)
                {
                    module.send(sender, "usage", "usage", "/" + label + " resolve <ledgerId> [refund|accept]");
                    return true;
                }
                boolean retry = args.length < 3 || !args[2].equalsIgnoreCase("accept");
                module.transactions().resolve(args[1], retry).whenComplete((msg, err) -> module.scheduling().runSync(() ->
                        module.send(sender, "admin.resolved", "id", args[1], "result", err != null ? "error: " + err.getMessage() : msg)));
            }
            case "setlimit" ->
            {
                if (args.length < 4)
                {
                    module.send(sender, "usage", "usage", "/" + label + " setlimit <country> <key> <value>");
                    return true;
                }
                boolean ok = module.service().adminSetLimit(args[1], args[2].toLowerCase(Locale.ROOT), args[3]);
                module.send(sender, ok ? "admin.limit-set" : "admin.limit-invalid", "name", args[1], "key", args[2], "value", args[3],
                        "keys", String.join(", ", LIMIT_KEYS));
            }
            case "delete" ->
            {
                if (args.length < 2)
                {
                    module.send(sender, "usage", "usage", "/" + label + " delete <country>");
                    return true;
                }
                module.send(sender, module.service().adminDelete(args[1]) ? "admin.deleted" : "err.unknown-country", "name", args[1]);
            }
            case "import-gp" ->
            {
                GpImporter.Summary s = new GpImporter(GriefPrevention.instance, module.service(), module.storage(), Bukkit.getLogger())
                        .run(new java.io.File(GriefPrevention.instance.getDataFolder(), "countries"));
                module.send(sender, "admin.imported", "countries", String.valueOf(s.countries()), "claims", String.valueOf(s.claims()),
                        "report", s.report());
            }
            case "zones" ->
            {
                for (World w : Bukkit.getWorlds()) module.service().zones(sender, w);
            }
            default -> module.send(sender, "admin.help");
        }
        return true;
    }

    private void ledger(CommandSender sender, String playerName)
    {
        UUID filter = null;
        if (playerName != null)
        {
            OfflinePlayer op = GriefPrevention.instance.resolvePlayerByName(playerName);
            if (op == null)
            {
                module.send(sender, "err.player-offline", "player", playerName);
                return;
            }
            filter = op.getUniqueId();
        }
        module.storage().recent(filter, 15).whenComplete((rows, err) -> module.scheduling().runSync(() ->
        {
            if (err != null)
            {
                module.send(sender, "tx.failed", "reason", "storage error");
                return;
            }
            module.send(sender, "admin.ledger-header", "count", String.valueOf(rows.size()));
            SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT);
            for (LedgerEntry e : rows)
            {
                String name = Bukkit.getOfflinePlayer(e.player()).getName();
                module.send(sender, "admin.ledger-entry", "id", e.id(), "time", fmt.format(new Date(e.createdAt())),
                        "player", name != null ? name : e.player().toString(), "type", e.type().name(), "amount", e.amount().toPlainString(),
                        "status", e.status().name(), "note", e.note());
            }
        }));
    }

    @Override
    public @NotNull List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, @NotNull String[] args)
    {
        if (module.isClosing() || !sender.hasPermission("countries.admin")) return List.of();
        if (args.length == 1) return CountryCommand.filter(SUBS, args[0]);
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (args.length == 2 && (sub.equals("setlimit") || sub.equals("delete"))) return CountryCommand.filter(module.service().countryNames(), args[1]);
        if (args.length == 2 && sub.equals("ledger")) return CountryCommand.filter(Bukkit.getOnlinePlayers().stream().map(Player::getName).toList(), args[1]);
        if (args.length == 3 && sub.equals("setlimit")) return CountryCommand.filter(LIMIT_KEYS, args[2]);
        if (args.length == 3 && sub.equals("resolve")) return CountryCommand.filter(List.of("refund", "accept"), args[2]);
        return List.of();
    }
}
