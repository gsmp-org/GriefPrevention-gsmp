package dev.gsmp.countries;

import dev.gsmp.countries.economy.BuiltinCore;
import dev.gsmp.countries.economy.BuiltinLegacyVault;
import dev.gsmp.countries.economy.BuiltinVaultUnlocked;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.ServicePriority;

/** Registers the built-in economy with each installed economy API. Only called when that API's classes exist. */
final class BuiltinRegistrar
{
    private BuiltinRegistrar() {}

    static Object registerUnlocked(Plugin plugin, BuiltinCore core)
    {
        BuiltinVaultUnlocked eco = new BuiltinVaultUnlocked(core);
        Bukkit.getServicesManager().register(net.milkbowl.vault2.economy.Economy.class, eco, plugin, ServicePriority.High);
        return eco;
    }

    static Object registerLegacy(Plugin plugin, BuiltinCore core)
    {
        BuiltinLegacyVault eco = new BuiltinLegacyVault(core);
        Bukkit.getServicesManager().register(net.milkbowl.vault.economy.Economy.class, eco, plugin, ServicePriority.High);
        return eco;
    }
}
