package com.aether.sky.addon.bank;

import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.permission.FlagGroup;
import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.api.permission.IslandSetting;
import org.bukkit.NamespacedKey;

import java.util.List;

public final class BankFlags {
    private BankFlags() {}

    public static NamespacedKey key(String name) { return new NamespacedKey("as_bank", name); }

    private static final FlagGroup GROUP = FlagGroup.of(key("bank"), "as_bank:group.bank", 65);
    public static final IslandPermission ACCESS = IslandPermission.of(key("bank-access"), GROUP, false, true);
    public static final IslandPermission LOG = IslandPermission.childOf(key("bank-view-log"), GROUP, ACCESS, false, true);
    public static final IslandPermission DEPOSIT = IslandPermission.childOf(key("bank-deposit"), GROUP, ACCESS, false, true);
    public static final IslandPermission USE = IslandPermission.childOf(key("bank-use"), GROUP, ACCESS, false, false);
    public static final IslandPermission WITHDRAW = IslandPermission.childOf(key("bank-withdraw"), GROUP, USE, false, false);
    public static final IslandPermission ISLAND = IslandPermission.childOf(key("bank-spend-island"), GROUP, USE, false, false);
    public static final IslandPermission SHOP = IslandPermission.childOf(key("bank-spend-shop"), GROUP, USE, false, false);

    public static final IslandSetting ROUTING = IslandSetting.of(key("setting-bank-routing"), GROUP, true);
    public static final IslandSetting INCOME = IslandSetting.childOf(key("setting-proxy-income"), GROUP, ROUTING, true);
    public static final IslandSetting EXPENSE = IslandSetting.childOf(key("setting-proxy-expense"), GROUP, ROUTING, true);
    public static final IslandSetting COOP = IslandSetting.childOf(key("setting-coop-bank-access"), GROUP, ROUTING, false);

    static void register(AddonContext context) {
        context.registerFlagGroup(GROUP);
        List.of(ACCESS, LOG, DEPOSIT, USE, WITHDRAW, ISLAND, SHOP).forEach(context::registerPermission);
        List.of(ROUTING, INCOME, EXPENSE, COOP).forEach(context::registerSetting);
    }
}
