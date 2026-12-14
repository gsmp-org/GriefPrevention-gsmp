package dev.gsmp.countries.command;

import dev.gsmp.countries.CountriesModule;
import dev.gsmp.countries.geometry.Direction;
import dev.gsmp.countries.model.Country;
import dev.gsmp.countries.model.CountryFlag;
import dev.gsmp.countries.service.CountryService;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/** /country (alias /kraj). Polish sub-command aliases are accepted too. */
public final class CountryCommand implements TabExecutor
{
    static final List<String> SUBS = List.of("create", "confirm", "cancel", "info", "list", "map", "expand", "shrink", "exclave",
            "invite", "accept", "kick", "leave", "promote", "demote", "transfer", "disband", "flag", "zones", "overflow");
    static final List<String> EXCLAVE_SUBS = List.of("select", "info", "buy", "list", "abandon");
    static final List<String> DIRECTIONS = List.of("north", "south", "east", "west", "all");

    /** Polish aliases for /kraj. */
    static final Map<String, String> ALIASES = Map.ofEntries(
            Map.entry("zaloz", "create"), Map.entry("załóż", "create"), Map.entry("potwierdz", "confirm"), Map.entry("anuluj", "cancel"),
            Map.entry("lista", "list"), Map.entry("mapa", "map"), Map.entry("powieksz", "expand"), Map.entry("zmniejsz", "shrink"),
            Map.entry("eksklawa", "exclave"), Map.entry("zapros", "invite"), Map.entry("akceptuj", "accept"), Map.entry("wyrzuc", "kick"),
            Map.entry("opusc", "leave"), Map.entry("awansuj", "promote"), Map.entry("degraduj", "demote"), Map.entry("przekaz", "transfer"),
            Map.entry("rozwiaz", "disband"), Map.entry("flaga", "flag"), Map.entry("strefy", "zones"), Map.entry("nadwyzka", "overflow"));

    private final CountriesModule module;

    public CountryCommand(@NotNull CountriesModule module)
    {
        this.module = module;
    }

    static String canonical(String sub)
    {
        String s = sub.toLowerCase(Locale.ROOT);
        return ALIASES.getOrDefault(s, s);
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args)
    {
        if (module.isClosing()) return true;
        CountryService s = module.service();
        if (args.length == 0)
        {
            module.send(sender, "help");
            return true;
        }
        String sub = canonical(args[0]);
        if (sub.equals("list"))
        {
            s.list(sender);
            return true;
        }
        if (sub.equals("info"))
        {
            s.info(sender, args.length > 1 ? args[1] : null);
            return true;
        }
        if (!(sender instanceof Player p))
        {
            module.send(sender, "err.players-only");
            return true;
        }
        switch (sub)
        {
            case "create" ->
            {
                if (args.length < 2) usage(p, "/" + label + " create <name>");
                else s.found(p, args[1]);
            }
            case "confirm" -> s.confirm(p);
            case "cancel" -> s.cancel(p);
            case "map" -> s.map(p);
            case "expand", "shrink" ->
            {
                Optional<Direction> dir = args.length > 2 ? Direction.parse(args[1]) : Optional.empty();
                Integer n = args.length > 2 ? parseInt(args[2]) : null;
                if (dir.isEmpty() || n == null) usage(p, "/" + label + " " + sub + " <north|south|east|west|all> <blocks>");
                else s.resizeCommand(p, dir.get(), n, sub.equals("expand"));
            }
            case "exclave" ->
            {
                String what = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
                switch (what)
                {
                    case "select" -> s.exclaveSelect(p);
                    case "info" -> s.exclaveInfo(p);
                    case "buy" -> s.exclaveBuy(p);
                    case "list" -> s.exclaveList(p);
                    case "abandon" -> s.exclaveAbandon(p);
                    default -> usage(p, "/" + label + " exclave <select|info|buy|list|abandon>");
                }
            }
            case "invite", "kick", "promote", "demote", "transfer" ->
            {
                if (args.length < 2)
                {
                    usage(p, "/" + label + " " + sub + " <player>");
                    return true;
                }
                switch (sub)
                {
                    case "invite" -> s.invite(p, args[1]);
                    case "kick" -> s.kick(p, args[1]);
                    case "promote" -> s.changeRole(p, args[1], true);
                    case "demote" -> s.changeRole(p, args[1], false);
                    default -> s.transfer(p, args[1]);
                }
            }
            case "accept" -> s.accept(p);
            case "leave" -> s.leave(p);
            case "disband" -> s.disband(p);
            case "flag" ->
            {
                if (args.length < 3) usage(p, "/" + label + " flag <flag> <value>");
                else s.setFlag(p, args[1], String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length)));
            }
            case "zones" -> s.zones(p, p.getWorld());
            case "overflow" ->
            {
                if (args.length > 1 && args[1].equalsIgnoreCase("claim")) s.overflowClaim(p);
                else usage(p, "/" + label + " overflow claim");
            }
            default -> module.send(p, "help");
        }
        return true;
    }

    private void usage(CommandSender to, String usage)
    {
        module.send(to, "usage", "usage", usage);
    }

    static Integer parseInt(String s)
    {
        try
        {
            return Integer.parseInt(s);
        }
        catch (NumberFormatException e)
        {
            return null;
        }
    }

    @Override
    public @NotNull List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, @NotNull String[] args)
    {
        if (module.isClosing()) return List.of();
        CountryService s = module.service();
        if (args.length == 1) return filter(SUBS, args[0]);
        String sub = canonical(args[0]);
        Country mine = sender instanceof Player p ? s.resolve(p) : null;
        if (args.length == 2)
        {
            return switch (sub)
            {
                case "expand", "shrink" -> filter(DIRECTIONS, args[1]);
                case "exclave" -> filter(EXCLAVE_SUBS, args[1]);
                case "flag" -> filter(CountryFlag.all(), args[1]);
                case "info" -> filter(s.countryNames(), args[1]);
                case "kick", "promote", "demote", "transfer" -> filter(s.memberNames(mine), args[1]);
                case "invite" -> filter(Bukkit.getOnlinePlayers().stream().map(Player::getName).toList(), args[1]);
                case "overflow" -> filter(List.of("claim"), args[1]);
                default -> List.of();
            };
        }
        if (args.length == 3)
        {
            if (sub.equals("flag") && CountryFlag.isBoolean(args[1].toLowerCase(Locale.ROOT))) return filter(List.of("true", "false"), args[2]);
            if (sub.equals("flag")) return filter(List.of("none"), args[2]);
            if (sub.equals("expand") || sub.equals("shrink")) return filter(List.of("1", "5", "10", "25"), args[2]);
        }
        return List.of();
    }

    static List<String> filter(List<String> options, String prefix)
    {
        String p = prefix.toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (String o : options) if (o.toLowerCase(Locale.ROOT).startsWith(p)) out.add(o);
        return out;
    }
}
