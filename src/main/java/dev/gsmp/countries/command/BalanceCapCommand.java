package dev.gsmp.countries.command;

import dev.gsmp.countries.CountriesModule;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/** /balancecap [upgrade] */
public final class BalanceCapCommand implements TabExecutor
{
    private final CountriesModule module;

    public BalanceCapCommand(@NotNull CountriesModule module)
    {
        this.module = module;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args)
    {
        if (module.isClosing()) return true;
        if (!(sender instanceof Player p))
        {
            module.send(sender, "err.players-only");
            return true;
        }
        if (args.length > 0 && args[0].equalsIgnoreCase("upgrade")) module.service().capUpgrade(p);
        else module.service().capInfo(p);
        return true;
    }

    @Override
    public @NotNull List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, @NotNull String[] args)
    {
        return args.length == 1 ? CountryCommand.filter(List.of("upgrade"), args[0]) : List.of();
    }
}
