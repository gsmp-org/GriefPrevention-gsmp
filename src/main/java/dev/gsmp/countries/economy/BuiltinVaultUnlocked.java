package dev.gsmp.countries.economy;

import net.milkbowl.vault2.economy.AccountPermission;
import net.milkbowl.vault2.economy.Economy;
import net.milkbowl.vault2.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** VaultUnlocked face of the built-in economy. One currency, no shared accounts. */
public final class BuiltinVaultUnlocked implements Economy
{
    public static final String CURRENCY = "money";
    private final BuiltinCore core;

    public BuiltinVaultUnlocked(BuiltinCore core)
    {
        this.core = core;
    }

    private EconomyResponse resp(BigDecimal amount, EcoResult r)
    {
        return r.success()
                ? new EconomyResponse(amount, r.balance(), EconomyResponse.ResponseType.SUCCESS, "")
                : new EconomyResponse(BigDecimal.ZERO, BigDecimal.ZERO, EconomyResponse.ResponseType.FAILURE, r.error());
    }

    @Override public boolean isEnabled() { return true; }
    @Override public String getName() { return "Countries"; }
    @Override public boolean hasSharedAccountSupport() { return false; }
    @Override public boolean hasMultiCurrencySupport() { return false; }
    @Override public int fractionalDigits(String currency) { return core.digits(); }
    @Override public String format(BigDecimal amount) { return amount.setScale(core.digits(), java.math.RoundingMode.HALF_EVEN).toPlainString(); }
    @Override public String format(String pluginName, BigDecimal amount) { return format(amount); }
    @Override public String format(BigDecimal amount, String currency) { return format(amount); }
    @Override public String format(String pluginName, BigDecimal amount, String currency) { return format(amount); }
    @Override public String defaultCurrencyNamePlural(String pluginName) { return "coins"; }
    @Override public String defaultCurrencyNameSingular(String pluginName) { return "coin"; }
    @Override public boolean hasCurrency(String currency) { return CURRENCY.equalsIgnoreCase(currency); }
    @Override public String getDefaultCurrency(String pluginName) { return CURRENCY; }
    @Override public Collection<String> currencies() { return List.of(CURRENCY); }
    @Override public boolean createAccount(UUID accountID, String name) { return core.createAccount(accountID); }
    @Override public boolean createAccount(UUID accountID, String name, boolean player) { return core.createAccount(accountID); }
    @Override public boolean createAccount(UUID accountID, String pluginName, String name) { return core.createAccount(accountID); }
    @Override public boolean createAccount(UUID accountID, String pluginName, String name, boolean player) { return core.createAccount(accountID); }

    @Override
    public Map<UUID, String> getUUIDNameMap()
    {
        Map<UUID, String> out = new HashMap<>();
        for (UUID id : core.snapshot().keySet())
        {
            OfflinePlayer p = Bukkit.getOfflinePlayer(id);
            if (p.getName() != null) out.put(id, p.getName());
        }
        return out;
    }

    @Override
    public Optional<String> getAccountName(UUID accountID)
    {
        return core.hasAccount(accountID) ? Optional.ofNullable(Bukkit.getOfflinePlayer(accountID).getName()) : Optional.empty();
    }

    @Override public boolean hasAccount(UUID accountID) { return core.hasAccount(accountID); }
    @Override public boolean hasAccount(UUID accountID, String worldName) { return core.hasAccount(accountID); }
    @Override public boolean renameAccount(UUID accountID, String name) { return core.hasAccount(accountID); }
    @Override public boolean renameAccount(String pluginName, UUID accountID, String name) { return core.hasAccount(accountID); }
    @Override public boolean deleteAccount(String pluginName, UUID accountID) { return false; }
    @Override public boolean accountSupportsCurrency(String pluginName, UUID accountID, String currency) { return hasCurrency(currency); }
    @Override public boolean accountSupportsCurrency(String pluginName, UUID accountID, String currency, String world) { return hasCurrency(currency); }
    @Override public BigDecimal getBalance(String pluginName, UUID accountID) { return core.balance(accountID); }
    @Override public BigDecimal getBalance(String pluginName, UUID accountID, String world) { return core.balance(accountID); }
    @Override public BigDecimal getBalance(String pluginName, UUID accountID, String world, String currency) { return core.balance(accountID); }
    @Override public boolean has(String pluginName, UUID accountID, BigDecimal amount) { return core.has(accountID, amount); }
    @Override public boolean has(String pluginName, UUID accountID, String worldName, BigDecimal amount) { return core.has(accountID, amount); }
    @Override public boolean has(String pluginName, UUID accountID, String worldName, String currency, BigDecimal amount) { return core.has(accountID, amount); }
    @Override public EconomyResponse withdraw(String pluginName, UUID accountID, BigDecimal amount) { return resp(amount, core.withdraw(accountID, amount)); }
    @Override public EconomyResponse withdraw(String pluginName, UUID accountID, String worldName, BigDecimal amount) { return resp(amount, core.withdraw(accountID, amount)); }
    @Override public EconomyResponse withdraw(String pluginName, UUID accountID, String worldName, String currency, BigDecimal amount) { return resp(amount, core.withdraw(accountID, amount)); }
    @Override public EconomyResponse deposit(String pluginName, UUID accountID, BigDecimal amount) { return resp(amount, core.deposit(accountID, amount)); }
    @Override public EconomyResponse deposit(String pluginName, UUID accountID, String worldName, BigDecimal amount) { return resp(amount, core.deposit(accountID, amount)); }
    @Override public EconomyResponse deposit(String pluginName, UUID accountID, String worldName, String currency, BigDecimal amount) { return resp(amount, core.deposit(accountID, amount)); }
    @Override public boolean createSharedAccount(String pluginName, UUID accountID, String name, UUID owner) { return false; }
    @Override public boolean isAccountOwner(String pluginName, UUID accountID, UUID uuid) { return false; }
    @Override public boolean setOwner(String pluginName, UUID accountID, UUID uuid) { return false; }
    @Override public boolean isAccountMember(String pluginName, UUID accountID, UUID uuid) { return false; }
    @Override public boolean addAccountMember(String pluginName, UUID accountID, UUID uuid) { return false; }
    @Override public boolean addAccountMember(String pluginName, UUID accountID, UUID uuid, AccountPermission... initialPermissions) { return false; }
    @Override public boolean removeAccountMember(String pluginName, UUID accountID, UUID uuid) { return false; }
    @Override public boolean hasAccountPermission(String pluginName, UUID accountID, UUID uuid, AccountPermission permission) { return false; }
    @Override public boolean updateAccountPermission(String pluginName, UUID accountID, UUID uuid, AccountPermission permission, boolean value) { return false; }
}
