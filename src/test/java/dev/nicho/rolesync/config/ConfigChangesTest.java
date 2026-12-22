package dev.nicho.rolesync.config;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigChangesTest {

    private static final String base = String.join("\n",
            "manageWhitelist: false",
            "requireVerification: false",
            "chatPrefix:",
            "  text: '[DRS]'",
            "commandNames:",
            "  link: link",
            "  verify: verify",
            "botActivity:",
            "  enable: true",
            "  status: 'Playing with $online_players$ players'",
            "database:",
            "  type: sqlite",
            "  tablePrefix: syncbot",
            "  mysql:",
            "    dbpass: ''",
            "groups:",
            "  admin:",
            "  - '111'",
            ""
    );

    private static YamlConfiguration yaml(String contents) throws InvalidConfigurationException {
        YamlConfiguration config = new YamlConfiguration();
        config.loadFromString(contents);
        return config;
    }

    private static ConfigChanges changes(String after) throws InvalidConfigurationException {
        return ConfigChanges.between(yaml(base), yaml(after));
    }

    @Test
    void testNoChanges() throws InvalidConfigurationException {
        ConfigChanges changes = changes(base);

        assertFalse(changes.needsBotRestart());
        assertEquals(List.of(), changes.needsServerRestart());
        assertFalse(changes.changed("manageWhitelist"));
    }

    @Test
    void testBotSettingsNeedBotRestart() throws InvalidConfigurationException {
        ConfigChanges commandName = changes(base.replace("  verify: verify", "  verify: verificar"));
        assertTrue(commandName.needsBotRestart());
        assertEquals(List.of(), commandName.needsServerRestart());

        assertTrue(changes(base.replace("requireVerification: false", "requireVerification: true")).needsBotRestart());
        assertTrue(changes(base.replace("  enable: true", "  enable: false")).needsBotRestart());
        assertTrue(changes(base + "language: pt_BR\n").needsBotRestart());
    }

    @Test
    void testSettingsReadOnEveryUseDontRestart() throws InvalidConfigurationException {
        ConfigChanges changes = changes(base
                .replace("'Playing with $online_players$ players'", "'Online: $online_players$'")
                .replace("manageWhitelist: false", "manageWhitelist: true")
                .replace("'[DRS]'", "'[Sync]'"));

        assertFalse(changes.needsBotRestart());
        assertEquals(List.of(), changes.needsServerRestart());
        assertTrue(changes.changed("manageWhitelist"));
        assertTrue(changes.changed("chatPrefix"));
        assertFalse(changes.changed("commandNames"));
    }

    @Test
    void testWhitelistSettingsNeedUserSync() throws InvalidConfigurationException {
        assertTrue(changes(base.replace("manageWhitelist: false", "manageWhitelist: true")).needsUserSync());
        assertTrue(changes(base + "whitelistRoles:\n- '333'\n").needsUserSync());

        assertFalse(changes(base.replace("'[DRS]'", "'[Sync]'")).needsUserSync());
        assertFalse(changes(base).needsUserSync());
    }

    @Test
    void testGroupAndLinkedRoleSettingsNeedUserSync() throws InvalidConfigurationException {
        assertTrue(changes(base.replace("  - '111'", "  - '111'\n  vip:\n  - '222'")).needsUserSync());
        assertTrue(changes(base.replace("  - '111'", "  - '444'")).needsUserSync());
        assertTrue(changes(base + "giveLinkedRole: true\n").needsUserSync());
        assertTrue(changes(base + "linkedRole: '555'\n").needsUserSync());
        assertTrue(changes(base + "discordRename:\n  template: '$minecraft_name$'\n").needsUserSync());

        assertFalse(changes(base.replace("  - '111'", "  - '111'\n  vip:\n  - '222'")).needsBotRestart());
    }

    @Test
    void testDatabaseSettingsNeedServerRestart() throws InvalidConfigurationException {
        ConfigChanges changes = changes(base
                .replace("tablePrefix: syncbot", "tablePrefix: drs")
                .replace("dbpass: ''", "dbpass: hunter2"));

        assertEquals(List.of("database.mysql.dbpass", "database.tablePrefix"), changes.needsServerRestart());
        assertFalse(changes.needsBotRestart());
    }

    @Test
    void testListChange() throws InvalidConfigurationException {
        ConfigChanges changes = changes(base.replace("  - '111'", "  - '111'\n  - '222'"));

        assertTrue(changes.changed("groups.admin"));
        assertTrue(changes.changed("groups"));
        assertFalse(changes.changed("group"));
    }

    @Test
    void testMissingKeysUseDefaults() throws InvalidConfigurationException {
        YamlConfiguration defaults = yaml("language: en_US\nmanageWhitelist: false\n");

        YamlConfiguration before = yaml(base);
        before.setDefaults(defaults);

        // Writing out the default value is not a change
        YamlConfiguration same = yaml(base + "language: en_US\n");
        same.setDefaults(defaults);
        assertFalse(ConfigChanges.between(before, same).needsBotRestart());

        // Removing a key goes back to the default
        YamlConfiguration removed = yaml(base.replace("manageWhitelist: false\n", ""));
        removed.setDefaults(defaults);
        assertFalse(ConfigChanges.between(before, removed).changed("manageWhitelist"));

        YamlConfiguration changed = yaml(base + "language: pt_BR\n");
        changed.setDefaults(defaults);
        assertTrue(ConfigChanges.between(before, changed).needsBotRestart());
    }

    @Test
    void testTokenServerAndUuidModeNeedBotRestart() throws InvalidConfigurationException {
        String before = base + "bot:\n  token: abc\n  server: '100000000000000001'\nuserUUIDMode: DEFAULT\n";
        ConfigChanges token = ConfigChanges.between(yaml(before), yaml(before.replace("token: abc", "token: def")));
        ConfigChanges server = ConfigChanges.between(yaml(before),
                yaml(before.replace("100000000000000001", "100000000000000002")));
        ConfigChanges uuidMode = ConfigChanges.between(yaml(before),
                yaml(before.replace("userUUIDMode: DEFAULT", "userUUIDMode: OFFLINE")));

        assertTrue(token.needsBotRestart());
        assertTrue(server.needsBotRestart());
        assertTrue(uuidMode.needsBotRestart());
        assertFalse(ConfigChanges.between(yaml(before), yaml(before)).needsBotRestart());
    }

    @Test
    void testRemovedSectionAndRemovedEntryCountAsChanged() throws InvalidConfigurationException {
        String twoGroups = base.replace("  - '111'", "  - '111'\n  vip:\n  - '222'");

        // A group mapping removed from groups
        ConfigChanges entry = ConfigChanges.between(yaml(twoGroups), yaml(base));
        assertTrue(entry.changed("groups.vip"));
        assertTrue(entry.changed("groups"));
        assertTrue(entry.needsUserSync());

        // The whole section removed
        ConfigChanges section = ConfigChanges.between(yaml(base), yaml(base.replace("groups:\n  admin:\n  - '111'\n", "")));
        assertTrue(section.changed("groups.admin"));
        assertTrue(section.needsUserSync());

        // Removing commandNames.verify, with no default, is a bot restart
        assertTrue(changes(base.replace("  verify: verify\n", "")).needsBotRestart());
    }

    /**
     * Fails when config.yml gets a setting that /drs reload doesn't know what to do with.
     * If it fails for a new setting, decide what reloading must do when it changes:
     * - Only read when the bot starts: add it to botRestartKeys in ConfigChanges.
     * - Only applied when a linked user is synced: add it to userSyncKeys.
     * - Only applied when the plugin starts: add it to serverRestartKeys.
     * - Read every time it is used, or applied by the reload itself: add it to the list below.
     */
    @Test
    void testEverySettingInConfigYmlHasAReloadDecision() throws InvalidConfigurationException {
        Set<String> readOnEveryUse = Set.of(
                "configVersion", // Only changed by the config migration
                "discordUrl",
                "chatPrefix.text", // Reloaded by /drs reload itself
                "notifyOnRoleSync",
                "alternativeServer",
                "botActivity.status",
                "embed.useEmbed",
                "embed.title",
                "embed.colors.INFO",
                "embed.colors.SUCCESS",
                "embed.colors.ERROR",
                "publicReplies.link",
                "publicReplies.info",
                "publicReplies.admlink",
                "publicReplies.unlink",
                "integrations.plugins.PlaceholderAPI", // Reloaded by /drs reload itself
                "experimental.geyser.enableGeyserSupport"
        );

        YamlConfiguration real = YamlConfiguration.loadConfiguration(new File("src/main/resources/config.yml"));
        Set<String> unhandled = new TreeSet<>();
        Set<String> handledButAllowed = new TreeSet<>();
        for (String key : real.getKeys(true)) {
            if (real.isConfigurationSection(key)) continue;

            YamlConfiguration changed = yaml(real.saveToString());
            changed.set(key, "changed by test");
            ConfigChanges changes = ConfigChanges.between(real, changed);
            boolean handled = changes.needsBotRestart() || changes.needsUserSync()
                    || !changes.needsServerRestart().isEmpty();

            if (!handled && !readOnEveryUse.contains(key)) unhandled.add(key);
            if (handled && readOnEveryUse.contains(key)) handledButAllowed.add(key);
        }

        assertEquals(Set.of(), unhandled, "Settings with no reload decision, see this test's comment");
        assertEquals(Set.of(), handledButAllowed, "Settings in the list that ConfigChanges already handles");
        assertTrue(real.getKeys(true).containsAll(readOnEveryUse), "Settings in the list that no longer exist");
    }
}
