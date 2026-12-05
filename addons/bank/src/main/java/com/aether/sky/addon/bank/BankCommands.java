package com.aether.sky.addon.bank;

import org.bukkit.permissions.PermissionDefault;
import com.aether.sky.api.permission.SkyPermissions;
import com.aether.command.annotation.Perm;
import com.aether.command.annotation.Sub;
import com.aether.common.MoneyParser;
import com.aether.sky.addon.bank.IslandBankServiceImpl.LedgerFilter;
import com.aether.config.paper.MessageBundle;
import com.aether.sky.addon.bank.proxy.VaultProxyHost;
import com.aether.sky.addon.bank.proxy.TargetIslandResolver;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.economy.MoneyMath;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.spi.IslandBankService;
import com.aether.sky.api.spi.IslandBankService.TxSource;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.UUID;
import java.util.function.Supplier;

final class BankCommands {
    private final AddonContext ctx;
    private final IslandBankServiceImpl bank;
    private final @Nullable BankGovernanceAndUpgrades governance;
    private final TargetIslandResolver islands;
    private final VaultProxyHost proxy;
    private final MessageBundle messages;
    private final Supplier<BankConfig> config;
    private BankUiIntegration ui;

    BankCommands(AddonContext ctx, IslandBankServiceImpl bank, @Nullable BankGovernanceAndUpgrades governance,
                 TargetIslandResolver islands, VaultProxyHost proxy, MessageBundle messages, Supplier<BankConfig> config) {
        this.ctx = ctx;
        this.bank = bank;
        this.governance = governance;
        this.islands = islands;
        this.proxy = proxy;
        this.messages = messages;
        this.config = config;
    }

    @Nullable BankGovernanceAndUpgrades governance() { return governance; }
    IslandBankServiceImpl bank() { return bank; }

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

        @Sub(value = "bank deposit <amount...>", category = "bank", desc = "as_bank:bank.cmd-deposit")
        @Perm(value = SkyPermissions.PLAYER_BANK_USE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        public int deposit(Player player, GameModeAddon mode, String amount) {
            Island island = ownIsland(player, mode);
            return island == null ? 0 : transfer(player, island, amount, true);
        }

        @Sub(value = "bank withdraw <amount...>", category = "bank", desc = "as_bank:bank.cmd-withdraw")
        @Perm(value = SkyPermissions.PLAYER_BANK_USE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        public int withdraw(Player player, GameModeAddon mode, String amount) {
            Island island = ownIsland(player, mode);
            return island == null ? 0 : transfer(player, island, amount, false);
        }

        @Sub(value = "bank log [filter] [page]", category = "bank", desc = "as_bank:bank.cmd-log")
        @Perm(value = SkyPermissions.PLAYER_BANK_USE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        public int ledger(Player player, GameModeAddon mode, @Nullable LedgerFilter filter, @Nullable Integer page) {
            Island island = ownIsland(player, mode);
            if (island == null || !allowed(player, island, BankFlags.LOG)) return 0;
            int number = page == null ? 1 : Math.max(1, page);
            ledgerRows(player, island, number, 10, filter != null ? filter : LedgerFilter.ALL).whenComplete((rows, error) ->
                    player.getScheduler().run(ctx.api().plugin(), task -> {
                        if (!player.isOnline() || !allowed(player, island, BankFlags.LOG)) return;
                        if (error != null) {
                            send(player, "bank.storage-error");
                        } else if (rows.isEmpty()) {
                            send(player, "bank.empty");
                        } else {
                            rows.forEach(entry -> player.sendMessage(ledgerLine(player, entry)));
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

        @Sub(value = "bank tax <rate...>", category = "bank", desc = "as_bank:bank.cmd-tax")
        @Perm(value = SkyPermissions.PLAYER_BANK_USE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        public int tax(Player player, GameModeAddon mode, String rate) {
            return setRate(player, ownIsland(player, mode), rate, false);
        }

        @Sub(value = "bank rent <rate...>", category = "bank", desc = "as_bank:bank.cmd-rent")
        @Perm(value = SkyPermissions.PLAYER_BANK_USE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        public int rent(Player player, GameModeAddon mode, String rate) {
            return setRate(player, ownIsland(player, mode), rate, true);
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

        @Sub(value = "bank budget <role> <spendLimit> <withdrawLimit>", category = "bank", desc = "as_bank:bank.cmd-budget")
        @Perm(value = SkyPermissions.PLAYER_BANK_USE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        public int budget(Player player, GameModeAddon mode, String role, String spendLimit, String withdrawLimit) {
            Island island = ownIsland(player, mode);
            if (island == null || governance == null || !island.membership().isOwner(player.getUniqueId())) {
                send(player, "bank.denied");
                return 0;
            }
            long spend = parseBudgetAmount(spendLimit);
            long withdraw = parseBudgetAmount(withdrawLimit);
            if (spend < -1L || withdraw < -1L) {
                send(player, "bank.invalid-amount");
                return 0;
            }
            governance.setRoleBudget(island.id(), role, spend, withdraw);
            player.sendMessage(Component.text("Updated daily budget for role '" + role + "': spend="
                    + (spend < 0 ? "unlimited" : format(spend)) + ", withdraw=" + (withdraw < 0 ? "unlimited" : format(withdraw))));
            return 1;
        }

        @Sub(value = "bank dividend <amount> [mode]", category = "bank", desc = "as_bank:bank.cmd-dividend")
        @Perm(value = SkyPermissions.PLAYER_BANK_USE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        public int dividend(Player player, GameModeAddon mode, String amount, @Nullable String distributionMode) {
            Island island = ownIsland(player, mode);
            if (island == null || governance == null || !island.membership().isOwner(player.getUniqueId())) {
                send(player, "bank.denied");
                return 0;
            }
            long balance = bank.cachedBalanceScaled(island.id());
            var parsed = MoneyParser.parse(amount, balance, config.get().minimum(), balance);
            if (!parsed.valid()) {
                send(player, "bank.invalid-amount");
                return 0;
            }
            boolean byContribution = distributionMode != null && distributionMode.toLowerCase(Locale.ROOT).startsWith("contrib");
            var res = governance.distributeDividend(island, player.getUniqueId(), parsed.amount(), byContribution);
            if (!res.success()) {
                sendError(player, res.errorCode());
                return 0;
            }
            player.sendMessage(Component.text("Distributed " + format(res.distributedScaled())
                    + " to " + res.recipients() + " members (" + (byContribution ? "contribution-weighted" : "equal") + ")."));
            return 1;
        }

        @Sub(value = "bank upgrade [upgradeKey]", category = "bank", desc = "as_bank:bank.cmd-upgrade")
        @Perm(value = SkyPermissions.PLAYER_BANK_USE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        public int upgrade(Player player, GameModeAddon mode, @Nullable String upgradeKey) {
            Island island = ownIsland(player, mode);
            if (island == null || governance == null || !allowed(player, island, BankFlags.ISLAND)) return 0;
            if (upgradeKey == null || upgradeKey.isBlank()) {
                if (ui != null && ui.openTab(player, island, mode, "upgrades")) return 1;
                for (var st : governance.listUpgrades(island.id())) {
                    long nextCost = governance.nextUpgradeCostScaled(island.id(), st.upgradeKey());
                    player.sendMessage(Component.text("• " + st.upgradeKey() + " Lv." + st.level()
                            + (nextCost < 0 ? " [MAX]" : " -> Next: " + format(nextCost))));
                }
                return 1;
            }
            var res = governance.purchaseUpgrade(island, player.getUniqueId(), upgradeKey);
            if (!res.success()) {
                sendError(player, res.errorCode());
                return 0;
            }
            player.sendMessage(Component.text("Upgraded " + upgradeKey + " to Lv." + res.newLevel() + " (-" + format(res.costScaled()) + ")"));
            return 1;
        }

        @Sub(value = "island upgrade [upgradeKey]", category = "island", desc = "as_bank:bank.cmd-upgrade")
        @Perm(value = SkyPermissions.PLAYER_BANK_USE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        public int islandUpgrade(Player player, GameModeAddon mode, @Nullable String upgradeKey) {
            return upgrade(player, mode, upgradeKey);
        }
    }

    private static long parseBudgetAmount(String raw) {
        if (raw == null || raw.isBlank()) return -2L;
        String s = raw.trim().toLowerCase(Locale.ROOT);
        if ("-1".equals(s) || "unlimited".equals(s) || "none".equals(s)) return -1L;
        var parsed = MoneyParser.parse(s, 0L, 0L, Long.MAX_VALUE);
        return parsed.valid() ? parsed.amount() : -2L;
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

        @Sub(value = "bank pending inspect <tx>", category = "bank", desc = "as_bank:bank.cmd-pending-inspect")
        @Perm(SkyPermissions.ADMIN_BANK_VIEW)
        public int pendingInspect(CommandSender sender, String tx) {
            UUID transaction;
            try {
                transaction = UUID.fromString(tx);
            } catch (IllegalArgumentException invalid) {
                send(sender, "bank.pending-invalid-id");
                return 0;
            }
            runPendingCommand(sender, () -> {
                var row = bank.pending(transaction);
                if (row == null) return () -> send(sender, "bank.pending-missing");
                return () -> {
                    long wallet = row.actor() != null ? ctx.api().economy().balanceScaled(row.actor()) : 0;
                    messages.sendArgs(sender, "bank.pending-details", "tx", row.key(), "island", row.islandId(),
                            "actor", row.actor() != null ? ctx.api().players().resolveName(row.actor()) : "—",
                            "delta", format(row.deltaScaled()), "wallet", row.actor() == null ? "—" : format(wallet),
                            "wallet_before", row.walletBeforeScaled() == null ? "—" : format(row.walletBeforeScaled()));
                    if (row.walletBeforeScaled() != null) {
                        long walletDiff = wallet - row.walletBeforeScaled();
                        String suggested = (row.deltaScaled() > 0 && walletDiff <= -row.deltaScaled())
                                || (row.deltaScaled() < 0 && walletDiff >= -row.deltaScaled())
                                ? "commit" : "rollback";
                        sender.sendMessage(Component.text("Reconciliation hint: walletDelta=" + format(walletDiff)
                                + " -> recommended: /asky bank pending " + suggested + " " + row.key()));
                    }
                };
            });
            return 1;
        }

        @Sub(value = "bank pending commit <tx>", category = "bank", desc = "as_bank:bank.cmd-pending-commit")
        @Perm(SkyPermissions.ADMIN_SYSTEM_MAINTENANCE)
        public int pendingCommit(CommandSender sender, String tx) {
            UUID key;
            try {
                key = UUID.fromString(tx);
            } catch (IllegalArgumentException ex) {
                send(sender, "bank.pending-invalid-id");
                return 0;
            }
            runPendingCommand(sender, () -> {
                boolean done = bank.commitPending(key);
                if (done) ctx.logger().warn("Bank pending tx {} COMMITTED by {}", key, sender.getName());
                return () -> sender.sendMessage(Component.text(done ? "Committed pending tx " + key : "Pending tx not found."));
            });
            return 1;
        }

        @Sub(value = "bank pending rollback <tx>", category = "bank", desc = "as_bank:bank.cmd-pending-rollback")
        @Perm(SkyPermissions.ADMIN_SYSTEM_MAINTENANCE)
        public int pendingRollback(CommandSender sender, String tx) {
            UUID key;
            try {
                key = UUID.fromString(tx);
            } catch (IllegalArgumentException ex) {
                send(sender, "bank.pending-invalid-id");
                return 0;
            }
            runPendingCommand(sender, () -> {
                boolean done = bank.rollbackPending(key);
                if (done) ctx.logger().warn("Bank pending tx {} ROLLED BACK by {}", key, sender.getName());
                return () -> sender.sendMessage(Component.text(done ? "Rolled back pending tx " + key : "Pending tx not found."));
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
        var parsed = MoneyParser.parse(value, 0, 0, Long.MAX_VALUE);
        if (MoneyParser.isRelative(value) || !parsed.valid()) {
            send(sender, "bank.invalid-amount");
            return 0;
        }
        long amount = parsed.amount();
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

    java.util.concurrent.CompletableFuture<java.util.List<IslandBankService.LedgerEntry>> ledgerRows(
            Player viewer, Island island, int page, int size, LedgerFilter filter) {
        return bank.queryLedger(island.id(), page, size, filter, viewer.getUniqueId());
    }

    String sourceLabel(Player viewer, IslandBankService.LedgerEntry row) {
        return messages.raw(messages.resolveLocale(viewer), "bank.source." + row.source().name().toLowerCase(Locale.ROOT));
    }

    String actorLabel(IslandBankService.LedgerEntry row) {
        return row.actorId() != null ? ctx.api().players().resolveName(row.actorId()) : "—";
    }

    String relativeTime(Player viewer, IslandBankService.LedgerEntry row) {
        long minutes = Math.max(0, (System.currentTimeMillis() - row.timestampMs()) / 60_000L);
        String unit = minutes >= 1440 ? "days" : minutes >= 60 ? "hours" : "minutes";
        long amount = minutes >= 1440 ? minutes / 1440 : minutes >= 60 ? minutes / 60 : minutes;
        var locale = messages.resolveLocale(viewer);
        return com.aether.text.SafeMiniMessage.plainText(messages.render(locale, "bank.elapsed-" + unit,
                MessageBundle.unparsed("amount", Long.toString(amount))));
    }

    String exactTime(Player viewer, IslandBankService.LedgerEntry row) {
        return java.time.format.DateTimeFormatter.ofLocalizedDateTime(java.time.format.FormatStyle.MEDIUM)
                .withLocale(messages.resolveLocale(viewer)).withZone(java.time.ZoneId.systemDefault())
                .format(java.time.Instant.ofEpochMilli(row.timestampMs()));
    }

    private Component ledgerLine(Player viewer, IslandBankService.LedgerEntry row) {
        return Component.text(format(row.deltaScaled()) + "  " + sourceLabel(viewer, row) + "  " + actorLabel(row) + "  ")
                .append(Component.text(relativeTime(viewer, row)).hoverEvent(Component.text(exactTime(viewer, row))))
                .append(Component.text("  " + row.note()));
    }

    java.util.concurrent.CompletableFuture<Long> dailyNet(Island island) { return bank.dailyNet(island.id()); }

    String routingMode(Player player) { return islands.mode(player.getUniqueId()).name(); }

    void cycleRoutingMode(Player player) {
        var modes = TargetIslandResolver.Mode.values();
        var mode = modes[(islands.mode(player.getUniqueId()).ordinal() + 1) % modes.length];
        ctx.api().players().meta(player.getUniqueId()).set(TargetIslandResolver.MODE, mode.name());
        send(player, "bank.mode", "mode", mode.name());
    }

    boolean canSetRate(Player player, @Nullable Island island, boolean rent) {
        return island != null && (rent ? island.owner().equals(player.getUniqueId()) : allowed(player, island, BankFlags.TAX));
    }

    int setRate(Player player, @Nullable Island island, String input, boolean rent) {
        if (!canSetRate(player, island, rent)) return 0;
        var governance = config.get().settings().governance();
        var leasing = config.get().settings().machines().tenantRent();
        double min = rent ? leasing.minRate() : governance.minTaxRate();
        double max = rent ? leasing.maxRate() : governance.maxTaxRate();
        String rate = input.trim();
        boolean off = rent && rate.equalsIgnoreCase("off");
        double value = off ? -1 : rent && rate.equalsIgnoreCase("on") ? leasing.defaultRate() : parseRate(rate);
        if (!off && (!Double.isFinite(value) || value < min || value > max || rent && !leasing.enabled())) {
            messages.sendArgs(player, rent ? "bank.invalid-rent" : "bank.invalid-tax", "min", min * 100, "max", max * 100);
            return 0;
        }
        var key = rent ? BankFlags.TENANT_RENT_RATE : BankFlags.CUSTOM_TAX_RATE;
        var prior = island.meta().get(key);
        island.meta().set(key, value);
        UUID actor = player.getUniqueId();
        ctx.api().auditLog().recordCustom(island.id(), key.key(), actor, null,
                prior.map(Object::toString).orElse("default") + " -> " + value).exceptionally(error -> {
            ctx.logger().warn("Could not audit rate change for island {}", island.id(), error);
            return null;
        });
        String message = off ? "bank.rent-off" : rent ? "bank.rent-updated" : "bank.tax-updated";
        messages.sendArgs(player, message, "rate", value * 100);
        if (!rent) {
            var members = new java.util.HashSet<UUID>();
            members.add(island.owner());
            island.membership().members().forEach(member -> members.add(member.playerId()));
            members.remove(actor);
            for (UUID id : members) {
                var member = org.bukkit.Bukkit.getPlayer(id);
                if (member != null) member.getScheduler().run(ctx.api().plugin(), task ->
                        messages.sendArgs(member, message, "rate", value * 100), null);
            }
        }
        return 1;
    }

    private static double parseRate(String rate) {
        try {
            return rate.endsWith("%") ? Double.parseDouble(rate.substring(0, rate.length() - 1)) / 100
                    : Double.parseDouble(rate);
        } catch (NumberFormatException invalid) {
            return Double.NaN;
        }
    }

    int transfer(Player player, @Nullable Island island, String value, boolean deposit) {
        if (!allowed(player, island, deposit ? BankFlags.DEPOSIT : BankFlags.WITHDRAW)) return 0;
        UUID actor = player.getUniqueId();
        var economy = ctx.api().economy();
        long minimum = config.get().minimum();
        long balance = bank.cachedBalanceScaled(island.id());
        long capacity = deposit ? bank.capacityScaled(island) : 0;
        long remaining = deposit ? Math.max(0, capacity - balance) : Long.MAX_VALUE;
        if (deposit && remaining == 0) {
            send(player, "bank.full");
            return 0;
        }
        boolean relative = MoneyParser.isRelative(value);
        long available = relative ? (deposit ? economy.balanceScaled(actor) : balance) : 0;
        if (relative && available == 0) {
            send(player, deposit ? "bank.wallet-empty" : "bank.bank-empty");
            return 0;
        }
        var parsed = MoneyParser.parse(value, available, minimum, remaining);
        if (!parsed.valid()) {
            switch (parsed.error()) {
                case INVALID_SYNTAX -> send(player, "bank.invalid-amount");
                case TOO_MANY_DECIMALS -> send(player, "bank.too-many-decimals");
                case BELOW_MINIMUM -> send(player, "bank.below-minimum", "min", format(minimum));
                case EXCEEDS_CAPACITY -> send(player, "bank.exceeds-capacity", "remaining", format(remaining));
            }
            return 0;
        }
        long amount = parsed.amount();
        if (deposit) {
            if (!economy.hasScaled(actor, amount)) {
                send(player, "bank.insufficient-wallet", "amount", format(amount));
                return 0;
            }
        } else if (amount > balance) {
            send(player, "bank.insufficient-bank", "balance", format(balance));
            return 0;
        }
        long transfer = amount;
        boolean budgetConsumed = false;
        if (!deposit && governance != null) {
            if (!governance.tryConsumeDailyBudget(island, actor, transfer, true)) {
                sendError(player, "daily-budget-exceeded");
                return 0;
            }
            budgetConsumed = true;
        }
        var result = deposit ? bank.depositSplit(island.id(), actor, transfer, capacity, TxSource.MANUAL_DEPOSIT,
                "AetherSky", candidate -> candidate.overflowScaled() == 0 && economy.withdrawScaled(actor, transfer))
                : bank.withdrawSplit(island.id(), actor, transfer, TxSource.MANUAL_WITHDRAW,
                "AetherSky", candidate -> economy.depositScaled(actor, transfer));
        if (!result.success()) {
            if (budgetConsumed && governance != null) {
                governance.releaseDailyBudget(island, actor, transfer, true);
            }
            sendError(player, result.errorCode());
            return 0;
        }
        showBalance(player, island);
        return 1;
    }

    boolean allowed(Player player, @Nullable Island island, com.aether.sky.api.permission.IslandPermission flag) {
        if (player == null) return false;
        if (!player.hasPermission(SkyPermissions.PLAYER_BANK_USE)) {
            messages.sendArgs(player, "error.server-no-permission", "permission", SkyPermissions.PLAYER_BANK_USE);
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
