package com.aether.sky.addon.ui;

import com.aether.config.core.ConfigManager;
import com.aether.config.core.DirectoryConfig;
import com.aether.config.core.ResourceProvider;
import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aether.config.paper.MessageBundle;
import com.aether.config.view.ConfigSection;
import com.aether.config.yaml.YamlFormat;
import com.aether.gui.menu.MenuParser;
import com.aether.gui.menu.MenuRegistry;
import com.aether.action.ReactionSpec;
import com.aether.gui.menu.MenuSpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class DeclarativeBankMenuValidationTest {

    @Test
    void confirmMenuAndMultiLayoutBankValidateWithZeroWarnings(@TempDir Path tempDir) throws IOException {
        ConfigManager cm = ConfigManager.builder().format(YamlFormat.create()).build();
        Path uiRes = Path.of("src/main/resources");
        Path bankRes = Path.of("../bank/src/main/resources");

        // Ensure zero stray root prompts.yml (strict AetherDataLayout) and legacy menus/confirm.yml removed
        assertFalse(Files.exists(uiRes.resolve("prompts.yml")), "Root prompts.yml violates AetherDataLayout");
        assertFalse(Files.exists(uiRes.resolve("menus/confirm.yml")), "Legacy menus/confirm.yml should be removed");
        assertTrue(Files.isRegularFile(uiRes.resolve("dialogs/confirm.yml")), "Missing declarative dialogs/confirm.yml");
        assertTrue(Files.isRegularFile(bankRes.resolve("menus/bank.yml")), "Missing AS-Bank menus/bank.yml");

        ResourceProvider uiProvider = path -> openIfExists(uiRes.resolve(path));
        ResourceProvider bankProvider = path -> openIfExists(bankRes.resolve(path));

        MessageBundle uiBundle = MessageBundle.builder(cm, tempDir.resolve("ui-lang"))
                .defaultLocale(Locale.SIMPLIFIED_CHINESE)
                .defaults(uiProvider, DirectoryConfig.DefaultSeedPolicy.FILL_MISSING, "lang/en_US.yml", "lang/zh_CN.yml")
                .load();
        MessageBundle bankBundle = MessageBundle.builder(cm, tempDir.resolve("bank-lang"))
                .defaultLocale(Locale.SIMPLIFIED_CHINESE)
                .defaults(bankProvider, DirectoryConfig.DefaultSeedPolicy.FILL_MISSING, "lang/en_US.yml", "lang/zh_CN.yml")
                .load();
        uiBundle.mountNamespace("as_bank", bankBundle);

        MenuRegistry registry = new MenuRegistry();
        registry.bindMessages(uiBundle);
        registry.install(new SkyMenuActions(null), new SkyMenuDataSources(null));
        registry.registerValidationStubs(
                List.of("bank:ledger", "bank:ledger-async", "bank:contributions", "bank:upgrades"),
                List.of(
                        "bank:back", "bank:main", "bank:deposit", "bank:withdraw", "bank:preset",
                        "bank:tax", "bank:rent", "bank:mode", "bank:dividend", "bank:upgrade", "bank:open-ledger"
                )
        );

        Set<String> knownIds = new java.util.HashSet<>(Set.of("bank", "bank-ledger"));
        List<Path> uiMenus;
        try (var paths = Files.list(uiRes.resolve("menus"))) {
            uiMenus = paths.filter(path -> path.toString().endsWith(".yml")).sorted().toList();
        }
        uiMenus.forEach(file -> knownIds.add(file.getFileName().toString().replace(".yml", "")));
        for (Path file : uiMenus) {
            String name = file.getFileName().toString().replace(".yml", "");
            ConfigDiagnostics diagnostics = new ConfigDiagnostics();
            ConfigSection section = cm.parseSection(file.getFileName().toString(),
                    new StringReader(Files.readString(file, StandardCharsets.UTF_8)), diagnostics);
            assertFalse(diagnostics.hasErrors(), diagnostics::formatAll);
            MenuSpec menu = MenuParser.parse(name, section);
            List<String> warnings = registry.validateMenuSpec(menu, knownIds);
            assertTrue(warnings.isEmpty(), () -> name + " " + warnings);
            if (name.equals("homes")) {
                var arm = assertInstanceOf(ReactionSpec.Conditional.class,
                        menu.icon('.').actions().get("shift-left,shift-right").getFirst());
                assertTrue(arm.actions().contains(new ReactionSpec.ActionLine("state: delete")));
                var confirmSub = menu.icon('.').subIcons().stream()
                        .filter(icon -> icon.condition() instanceof String condition && condition.contains("{state}"))
                        .findFirst()
                        .orElseThrow();
                assertTrue(confirmSub.actions().containsKey("left"), "Armed home must allow left-click cancel+teleport");
                assertTrue(confirmSub.actions().containsKey("right"), "Armed home must allow right-click cancel+rename");
            }
        }

        var dialogReg = new com.aether.dialog.DialogRegistry(uiBundle);
        dialogReg.registerValidationStubs(List.of("menu:sound", "menu:confirm"));
        var dialogDiag = dialogReg.reload(uiRes.resolve("dialogs"));
        assertFalse(dialogDiag.hasErrors(), () -> "dialogs/confirm.yml errors:\n" + dialogDiag.formatAll());
        assertFalse(dialogDiag.hasWarnings(), () -> "dialogs/confirm.yml warnings:\n" + dialogDiag.formatAll());

        String rawBank = Files.readString(bankRes.resolve("menus/bank.yml"), StandardCharsets.UTF_8);
        ConfigDiagnostics diag = new ConfigDiagnostics();
        ConfigSection sec = cm.parseSection("bank.yml", new StringReader(rawBank), diag);
        assertFalse(diag.hasErrors(), () -> diag.formatAll());

        MenuSpec spec = MenuParser.parse("bank", sec);
        assertTrue(spec.isMultiLayout(), "bank.yml must use multi-layout");
        assertEquals(Set.of("overview", "ledger", "contributions", "upgrades"), spec.layouts().keySet());
        assertEquals("overview", spec.defaultLayout());
        for (char symbol : new char[]{'a', 'd', 'w', 't'}) {
            assertTrue(spec.icon(symbol).actions().get("all").contains(new ReactionSpec.ActionLine("state: confirm")));
            assertEquals("{state} == confirm", spec.icon(symbol).subIcons().getFirst().condition());
        }

        assertInstanceOf(ReactionSpec.Conditional.class, spec.icon('U').actions().get("all").getFirst());
        assertEquals("{upgrade_material}", spec.icon('U').display().material());
        assertEquals("{upgrade_material}", spec.icon('U').subIcons().getFirst().display().material());
        assertEquals(2, spec.icon('U').subIcons().size());
        List<String> warnings = registry.validateMenuSpec(spec, knownIds);
        assertTrue(warnings.isEmpty(), () -> "menus/bank.yml validation warnings:\n" + String.join("\n", warnings));
        try (var ledger = Files.newBufferedReader(bankRes.resolve("menus/bank-ledger.yml"), StandardCharsets.UTF_8)) {
            ConfigDiagnostics diagnostics = new ConfigDiagnostics();
            MenuSpec ledgerSpec = MenuParser.parse("bank-ledger", cm.parseSection("bank-ledger.yml", ledger, diagnostics));
            assertFalse(diagnostics.hasErrors(), diagnostics::formatAll);
            assertEquals(List.of(), registry.validateMenuSpec(ledgerSpec, knownIds));
        }
    }

    @Test
    void uiConfirmationSettingsLoadFromTheUiSection(@TempDir Path tempDir) throws IOException {
        Path file = tempDir.resolve("config.yml");
        Files.writeString(file, """
                ui:
                  slot-state-timeout-seconds: 8
                """, StandardCharsets.UTF_8);
        ConfigManager manager = ConfigManager.builder().format(YamlFormat.create()).build();
        UiConfig config = manager.load(UiConfig.class, file).get();
        assertEquals(8, config.ui().slotStateTimeoutSeconds());
    }

    private static InputStream openIfExists(Path p) {
        try {
            return Files.isRegularFile(p) ? Files.newInputStream(p) : null;
        } catch (IOException ex) {
            return null;
        }
    }
}
