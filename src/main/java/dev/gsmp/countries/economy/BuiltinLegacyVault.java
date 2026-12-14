package dev.gsmp.countries.economy;

import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** Legacy Vault face of the built-in economy. Banks are not supported. */
public final class BuiltinLegacyVault implements Economy
{
    private final BuiltinCore core;

    public BuiltinLegacyVault(BuiltinCore core)
    {
        this.core = core;
    }

    private static UUID id(String name)
    {
        // name based lookups only resolve online players: an offline lookup could block on a web request
        org.bukkit.entity.Player p = Bukkit.getPlayerExact(name);
        return p == null ? null : p.getUniqueId();
    }

    private EconomyResponse resp(double amount, UUID id, EcoResult r)
    {
        if (r.success()) return new EconomyResponse(amount, r.balance().doubleValue(), EconomyResponse.ResponseType.SUCCESS, "");
        return new EconomyResponse(0, id == null ? 0 : core.balance(id).doubleValue(), EconomyResponse.ResponseType.FAILURE, r.error());
    }

    private EconomyResponse noPlayer()
    {
        return new EconomyResponse(0, 0, EconomyResponse.ResponseType.FAILURE, "Unknown player");
    }

    private EconomyResponse noBanks()
    {
        return new EconomyResponse(0, 0, EconomyResponse.ResponseType.NOT_IMPLEMENTED, "Banks are not supported");
    }

    private EconomyResponse withdraw(UUID id, double amount)
    {
        return id == null ? noPlayer() : resp(amount, id, core.withdraw(id, BigDecimal.valueOf(amount)));
    }

    private EconomyResponse deposit(UUID id, double amount)
    {
        return id == null ? noPlayer() : resp(amount, id, core.deposit(id, BigDecimal.valueOf(amount)));
    }

    @Override public boolean isEnabled() { return true; }
    @Override public String getName() { return "Countries"; }
    @Override public boolean hasBankSupport() { return false; }
    @Override public int fractionalDigits() { return core.digits(); }
    @Override public String format(double amount) { return BigDecimal.valueOf(amount).setScale(core.digits(), java.math.RoundingMode.HALF_EVEN).toPlainString(); }
    @Override public String currencyNamePlural() { return "coins"; }
    @Override public String currencyNameSingular() { return "coin"; }
    @Override public boolean hasAccount(String name) { UUID i = id(name); return i != null && core.hasAccount(i); }
    @Override public boolean hasAccount(OfflinePlayer p) { return core.hasAccount(p.getUniqueId()); }
    @Override public boolean hasAccount(String name, String world) { return hasAccount(name); }
    @Override public boolean hasAccount(OfflinePlayer p, String world) { return hasAccount(p); }
    @Override public double getBalance(String name) { UUID i = id(name); return i == null ? 0 : core.balance(i).doubleValue(); }
    @Override public double getBalance(OfflinePlayer p) { return core.balance(p.getUniqueId()).doubleValue(); }
    @Override public double getBalance(String name, String world) { return getBalance(name); }
    @Override public double getBalance(OfflinePlayer p, String world) { return getBalance(p); }
    @Override public boolean has(String name, double amount) { UUID i = id(name); return i != null && core.has(i, BigDecimal.valueOf(amount)); }
    @Override public boolean has(OfflinePlayer p, double amount) { return core.has(p.getUniqueId(), BigDecimal.valueOf(amount)); }
    @Override public boolean has(String name, String world, double amount) { return has(name, amount); }
    @Override public boolean has(OfflinePlayer p, String world, double amount) { return has(p, amount); }
    @Override public EconomyResponse withdrawPlayer(String name, double amount) { return withdraw(id(name), amount); }
    @Override public EconomyResponse withdrawPlayer(OfflinePlayer p, double amount) { return withdraw(p.getUniqueId(), amount); }
    @Override public EconomyResponse withdrawPlayer(String name, String world, double amount) { return withdraw(id(name), amount); }
    @Override public EconomyResponse withdrawPlayer(OfflinePlayer p, String world, double amount) { return withdraw(p.getUniqueId(), amount); }
    @Override public EconomyResponse depositPlayer(String name, double amount) { return deposit(id(name), amount); }
    @Override public EconomyResponse depositPlayer(OfflinePlayer p, double amount) { return deposit(p.getUniqueId(), amount); }
    @Override public EconomyResponse depositPlayer(String name, String world, double amount) { return deposit(id(name), amount); }
    @Override public EconomyResponse depositPlayer(OfflinePlayer p, String world, double amount) { return deposit(p.getUniqueId(), amount); }
    @Override public EconomyResponse createBank(String name, String player) { return noBanks(); }
    @Override public EconomyResponse createBank(String name, OfflinePlayer player) { return noBanks(); }
    @Override public EconomyResponse deleteBank(String name) { return noBanks(); }
    @Override public EconomyResponse bankBalance(String name) { return noBanks(); }
    @Override public EconomyResponse bankHas(String name, double amount) { return noBanks(); }
    @Override public EconomyResponse bankWithdraw(String name, double amount) { return noBanks(); }
    @Override public EconomyResponse bankDeposit(String name, double amount) { return noBanks(); }
    @Override public EconomyResponse isBankOwner(String name, String playerName) { return noBanks(); }
    @Override public EconomyResponse isBankOwner(String name, OfflinePlayer player) { return noBanks(); }
    @Override public EconomyResponse isBankMember(String name, String playerName) { return noBanks(); }
    @Override public EconomyResponse isBankMember(String name, OfflinePlayer player) { return noBanks(); }
    @Override public List<String> getBanks() { return List.of(); }
    @Override public boolean createPlayerAccount(String name) { UUID i = id(name); return i != null && core.createAccount(i); }
    @Override public boolean createPlayerAccount(OfflinePlayer p) { return core.createAccount(p.getUniqueId()); }
    @Override public boolean createPlayerAccount(String name, String world) { return createPlayerAccount(name); }
    @Override public boolean createPlayerAccount(OfflinePlayer p, String world) { return createPlayerAccount(p); }
}
