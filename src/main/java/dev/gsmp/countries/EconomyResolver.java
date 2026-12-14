package dev.gsmp.countries;

import dev.gsmp.countries.economy.EconomyGateway;
import dev.gsmp.countries.economy.LegacyVaultGateway;
import dev.gsmp.countries.economy.NoEconomyGateway;
import dev.gsmp.countries.economy.VaultUnlockedGateway;
import dev.gsmp.countries.sched.Scheduling;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.ServicePriority;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Finds the economy provider through {@link org.bukkit.plugin.ServicesManager} registrations (never by plugin name):
 * VaultUnlocked first, then legacy Vault, else none. Each API lives in its own nested class so its classes are only
 * loaded when that API is installed.
 */
final class EconomyResolver
{
    private EconomyResolver() {}

    static @NotNull EconomyGateway resolve(@NotNull Plugin plugin, @NotNull String currency, @NotNull Scheduling scheduling)
    {
        if (CountriesModule.classExists("net.milkbowl.vault2.economy.Economy"))
        {
            EconomyGateway g = Unlocked.best(plugin, currency, scheduling, List.of(), null);
            if (g != null) return g;
        }
        if (CountriesModule.classExists("net.milkbowl.vault.economy.Economy"))
        {
            EconomyGateway g = Legacy.best(scheduling, List.of(), null);
            if (g != null) return g;
        }
        return new NoEconomyGateway();
    }

    /** A foreign provider at High priority or above (it would win over the built-in one), or null. */
    static @Nullable EconomyGateway strongerThanBuiltin(@NotNull Plugin plugin, @NotNull String currency, @NotNull Scheduling scheduling,
                                                         @NotNull List<Object> ours)
    {
        if (CountriesModule.classExists("net.milkbowl.vault2.economy.Economy"))
        {
            EconomyGateway g = Unlocked.best(plugin, currency, scheduling, ours, ServicePriority.High);
            if (g != null) return g;
        }
        if (CountriesModule.classExists("net.milkbowl.vault.economy.Economy"))
        {
            return Legacy.best(scheduling, ours, ServicePriority.High);
        }
        return null;
    }

    /** Registrations made by the Vault bridges for our own provider carry our provider name. */
    private static boolean isOurs(Object provider, String providerName, List<Object> ours)
    {
        return ours.contains(provider) || "Countries".equals(providerName);
    }

    private static final class Unlocked
    {
        static @Nullable EconomyGateway best(Plugin plugin, String currency, Scheduling scheduling, List<Object> ours, @Nullable ServicePriority min)
        {
            for (RegisteredServiceProvider<net.milkbowl.vault2.economy.Economy> r
                    : Bukkit.getServicesManager().getRegistrations(net.milkbowl.vault2.economy.Economy.class))
            {
                net.milkbowl.vault2.economy.Economy eco = r.getProvider();
                if (isOurs(eco, eco.getName(), ours)) continue;
                if (min != null && r.getPriority().compareTo(min) < 0) continue;
                return new VaultUnlockedGateway(eco, plugin.getName(), currency, scheduling);
            }
            return null;
        }
    }

    private static final class Legacy
    {
        static @Nullable EconomyGateway best(Scheduling scheduling, List<Object> ours, @Nullable ServicePriority min)
        {
            for (RegisteredServiceProvider<net.milkbowl.vault.economy.Economy> r
                    : Bukkit.getServicesManager().getRegistrations(net.milkbowl.vault.economy.Economy.class))
            {
                net.milkbowl.vault.economy.Economy eco = r.getProvider();
                if (isOurs(eco, eco.getName(), ours)) continue;
                if (min != null && r.getPriority().compareTo(min) < 0) continue;
                return new LegacyVaultGateway(eco, scheduling);
            }
            return null;
        }
    }
}
