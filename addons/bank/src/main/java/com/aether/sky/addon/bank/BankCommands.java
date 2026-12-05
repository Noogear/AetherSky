package com.aether.sky.addon.bank;

import org.bukkit.permissions.PermissionDefault;
import com.aether.sky.api.permission.SkyPermissions;
import com.aether.command.annotation.Perm;
import com.aether.command.annotation.Sub;
import com.aether.config.paper.MessageBundle;
import com.aether.sky.addon.bank.proxy.VaultProxyHost;
import com.aether.sky.addon.bank.proxy.TargetIslandResolver;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.economy.MoneyMath;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.spi.IslandBankService.TxSource;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Supplier;

final class BankCommands {
    private final AddonContext ctx;
    private final IslandBankServiceImpl bank;
    private final TargetIslandResolver islands;
    private final VaultProxyHost proxy;
    private final MessageBundle messages;
    private final Supplier<BankConfig> config;
    private BankUiIntegration ui;

    BankCommands(AddonContext ctx, IslandBankServiceImpl bank, TargetIslandResolver islands,
                 VaultProxyHost proxy, MessageBundle messages, Supplier<BankConfig> config) {
        this.ctx = ctx;
        this.bank = bank;
        this.islands = islands;
        this.proxy = proxy;
        this.messages = messages;
        this.config = config;
    }

    void register() {
        ctx.onCleanup(ctx.commandRegistry().attachGameMode(null, "as_bank", new PlayerCommands()));
        ctx.onCleanup(ctx.commandRegistry().attachAdmin("as_bank", new AdminCommands()));
        ensureUiMounted();
    }

    synchronized void ensureUiMounted() {
        if (ui == null && ctx.api().addons().getAddon("as_ui").isPresent()) {
            ui = BankUiIntegration.mount(ctx, this, messages);
        }
    }

    private final class PlayerCommands {
        @Sub(value = "bank", category = "bank", desc = "as_bank:bank.cmd-open")
        @Perm(value = SkyPermissions.PLAYER_BANK_USE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        public int open(Player player, GameModeAddon mode) {
            Island island = ownIsland(player, mode);
            if (island == null || !allowed(player, island, BankFlags.ACCESS)) return 0;
            if (ui == null || !ui.open(player, island, mode)) showBalance(player, island);
            return 1;
        }

        @Sub(value = "bank deposit <amount>", category = "bank", desc = "as_bank:bank.cmd-deposit")
        @Perm(value = SkyPermissions.PLAYER_BANK_USE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        public int deposit(Player player, GameModeAddon mode, String amount) {
            Island island = ownIsland(player, mode);
            return island == null ? 0 : transfer(player, island, amount, true);
        }

        @Sub(value = "bank withdraw <amount>", category = "bank", desc = "as_bank:bank.cmd-withdraw")
        @Perm(value = SkyPermissions.PLAYER_BANK_USE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        public int withdraw(Player player, GameModeAddon mode, String amount) {
            Island island = ownIsland(player, mode);
            return island == null ? 0 : transfer(player, island, amount, false);
        }

        @Sub(value = "bank log [page]", category = "bank", desc = "as_bank:bank.cmd-log")
        @Perm(value = SkyPermissions.PLAYER_BANK_USE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        public int ledger(Player player, GameModeAddon mode, @Nullable Integer page) {
            Island island = ownIsland(player, mode);
            if (island == null || !allowed(player, island, BankFlags.LOG)) return 0;
            int number = page == null ? 1 : Math.max(1, page);
            bank.queryLedger(island.id(), number, 10).whenComplete((rows, error) ->
                    player.getScheduler().run(ctx.api().plugin(), task -> {
                        if (!player.isOnline() || !allowed(player, island, BankFlags.LOG)) return;
                        if (error != null) {
                            send(player, "bank.failed", "detail", "storage-error");
                        } else if (rows.isEmpty()) {
                            send(player, "bank.empty");
                        } else {
                            rows.forEach(entry -> player.sendMessage(Component.text(
                                    format(entry.deltaScaled()) + "  " + entry.source() + "  " + entry.pluginTag() + "  " + entry.note())));
                        }
                    }, null));
            return 1;
        }

        @Sub(value = "bank top", category = "bank", desc = "as_bank:bank.cmd-top")
        @Perm(value = SkyPermissions.PLAYER_BANK_USE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        public int top(Player player) {
            var top = bank.topBalancesSnapshot();
            if (top.isEmpty()) send(player, "bank.empty");
            top.forEach(entry -> player.sendMessage(Component.text(
                    entry.rank() + ". " + entry.islandName() + "  " + format(entry.balanceScaled()))));
            return 1;
        }

        @Sub(value = "bank mode <mode>", category = "bank", desc = "as_bank:bank.cmd-mode")
        @Perm(value = SkyPermissions.PLAYER_BANK_ROUTING, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        public int mode(Player player, String mode) {
            try {
                String name = TargetIslandResolver.Mode.valueOf(mode.toUpperCase(Locale.ROOT)).name();
                ctx.api().players().meta(player.getUniqueId()).set(TargetIslandResolver.MODE, name);
                send(player, "bank.mode", "mode", name);
                return 1;
            } catch (IllegalArgumentException ignored) {
                send(player, "bank.invalid-mode");
                return 0;
            }
        }

        @Sub(value = "bank primary <island>", category = "bank", desc = "as_bank:bank.cmd-primary")
        @Perm(value = SkyPermissions.PLAYER_BANK_ROUTING, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        public int primary(Player player, String island) {
            UUID id = player.getUniqueId();
            var options = ctx.api().spatial().getIslandsByMember(id).stream()
                    .filter(candidate -> TargetIslandResolver.member(candidate, id) && matches(candidate, island)).toList();
            if (options.size() != 1) {
                send(player, "bank.island-ambiguous");
                return 0;
            }
            ctx.api().players().meta(id).set(TargetIslandResolver.PRIMARY, options.getFirst().id().toString());
            send(player, "bank.primary", "island", display(options.getFirst()));
            return 1;
        }
    }

    private final class AdminCommands {
        @Sub(value = "bank info <target>", category = "bank", desc = "as_bank:bank.cmd-info")
        @Perm(SkyPermissions.ADMIN_BANK_VIEW)
        public int info(CommandSender sender, String target) {
            Island island = adminIsland(target);
            if (island == null) {
                send(sender, "bank.island-ambiguous");
                return 0;
            }
            showBalance(sender, island);
            return 1;
        }

        @Sub(value = "bank give <target> <amount>", category = "bank", desc = "as_bank:bank.cmd-give")
        @Perm(SkyPermissions.ADMIN_BANK_EDIT)
        public int give(CommandSender sender, String target, String amount) { return adjust(sender, target, amount, "give"); }

        @Sub(value = "bank take <target> <amount>", category = "bank", desc = "as_bank:bank.cmd-take")
        @Perm(SkyPermissions.ADMIN_BANK_EDIT)
        public int take(CommandSender sender, String target, String amount) { return adjust(sender, target, amount, "take"); }

        @Sub(value = "bank set <target> <amount>", category = "bank", desc = "as_bank:bank.cmd-set")
        @Perm(SkyPermissions.ADMIN_BANK_EDIT)
        public int set(CommandSender sender, String target, String amount) { return adjust(sender, target, amount, "set"); }

        @Sub(value = "bank proxy-status", category = "bank", desc = "as_bank:bank.cmd-proxy-status")
        @Perm(SkyPermissions.ADMIN_BANK_VIEW)
        public int proxyStatus(CommandSender sender) {
            sender.sendMessage(Component.text(proxy.status()));
            return 1;
        }

        @Sub(value = "bank pending list", category = "bank", desc = "as_bank:bank.cmd-pending-list")
        @Perm(SkyPermissions.ADMIN_BANK_VIEW)
        public int pendingList(CommandSender sender) {
            runPendingCommand(sender, () -> {
                var rows = bank.findStalePending(config.get().stalePendingMillis());
                if (rows.isEmpty()) return () -> send(sender, "bank.pending-empty");
                long now = System.currentTimeMillis();
                return () -> rows.forEach(row -> sender.sendMessage(Component.text(row.key() + "  "
                        + row.islandId() + "  " + MoneyMath.decimal(row.deltaScaled()) + "  "
                        + java.time.Duration.ofMillis(now - row.createdAtMs()))));
            });
            return 1;
        }

        @Sub(value = "bank pending clear <tx>", category = "bank", desc = "as_bank:bank.cmd-pending-clear")
        @Perm(SkyPermissions.ADMIN_SYSTEM_MAINTENANCE)
        public int pendingClear(CommandSender sender, String tx) {
            UUID key;
            try {
                key = UUID.fromString(tx);
            } catch (IllegalArgumentException ex) {
                send(sender, "bank.pending-invalid-id");
                return 0;
            }
            runPendingCommand(sender, () -> {
                boolean cleared = bank.clearPending(key);
                if (cleared) ctx.logger().warn("Bank reservation {} cleared by {}", key, sender.getName());
                return () -> send(sender, cleared ? "bank.pending-cleared" : "bank.pending-missing");
            });
            return 1;
        }

        @Sub(value = "bank debug-caller <mode>", category = "bank", desc = "as_bank:bank.cmd-debug-caller")
        @Perm(SkyPermissions.ADMIN_SYSTEM_DIAGNOSTICS)
        public int debug(CommandSender sender, String mode) {
            if (!"on".equalsIgnoreCase(mode) && !"off".equalsIgnoreCase(mode)) return 0;
            proxy.debug("on".equalsIgnoreCase(mode));
            sender.sendMessage(Component.text("Vault caller trace " + mode));
            return 1;
        }
    }

    private void runPendingCommand(CommandSender sender, java.util.concurrent.Callable<Runnable> query) {
        ctx.api().executors().io().execute(() -> {
            Runnable reply;
            try {
                reply = query.call();
            } catch (Exception ex) {
                ctx.logger().warn("Bank reconciliation command failed", ex);
                reply = () -> send(sender, "bank.storage-error");
            }
            Runnable result = reply;
            if (sender instanceof Player player) player.getScheduler().run(ctx.api().plugin(), task -> result.run(), null);
            else org.bukkit.Bukkit.getGlobalRegionScheduler().run(ctx.api().plugin(), task -> result.run());
        });
    }

    private void sendError(CommandSender sender, @Nullable String code) {
        var locale = sender instanceof Player player ? messages.resolveLocale(player) : messages.defaultLocale();
        String key = "bank.error." + code;
        messages.send(sender, locale, code != null && messages.hasKey(locale, key) ? key : "bank.failed");
    }

    private int adjust(CommandSender sender, String target, String value, String operation) {
        var island = adminIsland(target);
        if (island == null) {
            send(sender, "bank.island-ambiguous");
            return 0;
        }
        long amount;
        try {
            amount = parse(value);
        } catch (IllegalArgumentException | ArithmeticException ex) {
            send(sender, "bank.invalid-amount");
            return 0;
        }
        UUID actor = sender instanceof Player player ? player.getUniqueId() : null;
        var result = switch (operation) {
            case "set" -> bank.setBalance(island.id(), actor, amount);
            case "take" -> bank.withdrawAtomic(island.id(), actor, amount, TxSource.ADMIN_ADJUST, "AetherSky", operation);
            default -> bank.depositExact(island.id(), actor, amount, Long.MAX_VALUE, TxSource.ADMIN_ADJUST, "AetherSky");
        };
        if (!result.success()) {
            sendError(sender, result.errorCode());
            return 0;
        }
        showBalance(sender, island);
        return 1;
    }

    int transfer(Player player, @Nullable Island island, String value, boolean deposit) {
        if (!allowed(player, island, deposit ? BankFlags.DEPOSIT : BankFlags.WITHDRAW)) return 0;
        UUID actor = player.getUniqueId();
        var economy = ctx.api().economy();
        boolean all = value.equalsIgnoreCase("all");
        long amount = 0;
        if (!all) {
            try {
                amount = parse(value);
            } catch (IllegalArgumentException | ArithmeticException ex) {
                send(player, "bank.invalid-amount");
                return 0;
            }
        }
        long minimum = config.get().minimum();
        long balance = bank.cachedBalanceScaled(island.id());
        long capacity = deposit ? bank.capacityScaled(island) : 0;
        long remaining = deposit ? Math.max(0, capacity - balance) : 0;
        if (all) {
            if (deposit && remaining == 0) {
                send(player, "bank.full");
                return 0;
            }
            long available = deposit ? economy.balanceScaled(actor) : balance;
            if (available <= 0) {
                send(player, deposit ? "bank.wallet-empty" : "bank.bank-empty");
                return 0;
            }
            if (deposit && remaining < minimum) {
                send(player, "bank.full-below-minimum", "min", format(minimum));
                return 0;
            }
            amount = deposit ? Math.min(available, remaining) : available;
        }
        if (amount < minimum) {
            send(player, "bank.below-minimum", "min", format(minimum));
            return 0;
        }
        if (deposit) {
            if (remaining == 0) {
                send(player, "bank.full");
                return 0;
            }
            if (amount > remaining) {
                send(player, "bank.exceeds-capacity", "remaining", format(remaining));
                return 0;
            }
            if (!economy.hasScaled(actor, amount)) {
                send(player, "bank.insufficient-wallet", "amount", format(amount));
                return 0;
            }
        } else if (amount > balance) {
            send(player, "bank.insufficient-bank", "balance", format(balance));
            return 0;
        }
        long transfer = amount;
        var result = deposit ? bank.depositSplit(island.id(), actor, transfer, capacity, TxSource.MANUAL_DEPOSIT,
                "AetherSky", candidate -> candidate.overflowScaled() == 0 && economy.withdrawScaled(actor, transfer))
                : bank.withdrawSplit(island.id(), actor, transfer, TxSource.MANUAL_WITHDRAW,
                "AetherSky", candidate -> economy.depositScaled(actor, transfer));
        if (!result.success()) {
            sendError(player, result.errorCode());
            return 0;
        }
        showBalance(player, island);
        return 1;
    }

    private static final java.util.regex.Pattern AMOUNT =
            java.util.regex.Pattern.compile("(?:[0-9]+(?:\\.[0-9]{0,2})?|\\.[0-9]{1,2})");

    private static long parse(String amount) {
        if (!AMOUNT.matcher(amount).matches()) throw new IllegalArgumentException();
        return new BigDecimal(amount).movePointRight(2).longValueExact();
    }

    boolean allowed(Player player, @Nullable Island island, com.aether.sky.api.permission.IslandPermission flag) {
        if (player == null) return false;
        if (!player.hasPermission(SkyPermissions.PLAYER_BANK_USE)) {
            messages.sendArgs(player, "error.no-permission", "permission", SkyPermissions.PLAYER_BANK_USE);
            return false;
        }
        if (bank.isAvailable() && island != null
                && ctx.api().spatial().getIslandById(island.id()).isPresent()
                && island.permissions().hasPermission(player.getUniqueId(), flag)
                && (TargetIslandResolver.member(island, player.getUniqueId()) || island.membership().isActiveCoop(player.getUniqueId())
                && !island.membership().isBanned(player.getUniqueId()) && island.permissions().getSetting(BankFlags.COOP))) {
            return true;
        }
        send(player, "bank.denied");
        return false;
    }

    @Nullable Island ownIsland(Player player, GameModeAddon mode) {
        UUID id = player.getUniqueId();
        var current = ctx.api().spatial().getCurrentIslandOf(id);
        if (current.filter(island -> mode.gameModeId().equals(island.gameModeId())
                && (TargetIslandResolver.member(island, id) || island.membership().isActiveCoop(id))).isPresent()) return current.get();
        Island primary = islands.primaryIsland(id);
        if (primary != null && mode.gameModeId().equals(primary.gameModeId())) return primary;
        var own = ctx.api().spatial().getIslandsByMember(id).stream()
                .filter(island -> mode.gameModeId().equals(island.gameModeId()) && TargetIslandResolver.member(island, id)).toList();
        if (own.size() == 1) return own.getFirst();
        var owned = own.stream().filter(island -> id.equals(island.owner())).toList();
        if (owned.size() == 1) return owned.getFirst();
        send(player, own.size() > 1 ? "bank.choose-primary" : "bank.denied");
        return null;
    }

    private @Nullable Island adminIsland(String selector) {
        var player = ctx.api().players().resolveUuid(selector);
        var targets = ctx.api().spatial().allActiveIslands().stream().filter(
                island -> matches(island, selector) || player.filter(island.owner()::equals).isPresent()).toList();
        return targets.size() == 1 ? targets.getFirst() : null;
    }

    private static boolean matches(Island island, String selector) {
        return island.id().toString().equalsIgnoreCase(selector) || selector.equalsIgnoreCase(island.identity().name())
                || island.gameModeId().equalsIgnoreCase(selector);
    }

    private static String display(Island island) {
        return java.util.Objects.toString(island.identity().name(), island.id().toString());
    }

    void showBalance(CommandSender sender, Island island) {
        send(sender, "bank.balance", "balance", format(bank.cachedBalanceScaled(island.id())));
    }

    String format(long amount) { return ctx.api().economy().formatScaled(amount); }

    private void send(CommandSender sender, String key) {
        messages.send(sender, sender instanceof Player player ? messages.resolveLocale(player) : messages.defaultLocale(), key);
    }

    private void send(CommandSender sender, String key, String param, String value) {
        messages.send(sender, sender instanceof Player player ? messages.resolveLocale(player) : messages.defaultLocale(), key, Placeholder.unparsed(param, value == null ? "" : value));
    }
}
