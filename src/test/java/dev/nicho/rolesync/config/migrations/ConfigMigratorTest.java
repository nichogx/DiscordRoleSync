package dev.nicho.rolesync.config.migrations;

import dev.nicho.rolesync.config.ConfigReader;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ConfigMigratorTest {

    private ConfigMigrator newMigrator() {
        JavaPlugin plugin = mock(JavaPlugin.class);
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        return new ConfigMigrator(plugin);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 4, 5})
    void testMigratesFromEachVersionToLatest(int version) throws IOException {
        FileConfiguration old = ConfigReader.getConfigFromResource("config_versions/" + version + ".yml");

        FileConfiguration migrated = newMigrator().run(old);

        assertNotNull(migrated);
        assertEquals(6, migrated.getInt("configVersion"));
        assertTrue(migrated.getBoolean("notifyOnRoleSync"));
        assertEquals("admlink", migrated.getString("commandNames.admlink"));
        assertFalse(migrated.getBoolean("publicReplies.admlink"));
        assertFalse(migrated.contains("commandNames.admLink", true));
        assertFalse(migrated.contains("publicReplies.admLink", true));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 4, 5})
    void testPreservesCustomOnlyGroupsFromEachVersion(int version) throws IOException {
        FileConfiguration old = ConfigReader.getConfigFromResource("config_versions/" + version + ".yml");
        old.set("groups", null);
        old.set("groups.builder", List.of("300000000000000001"));

        FileConfiguration migrated = newMigrator().run(old);

        assertNotNull(migrated);
        assertEquals(Set.of("builder"), migrated.getConfigurationSection("groups").getKeys(false));
        assertEquals(List.of("300000000000000001"), migrated.getStringList("groups.builder"));
    }

    @Test
    void testMigratesAdminSetAdmLinkValues() throws IOException {
        FileConfiguration old = ConfigReader.getConfigFromResource("config_versions/4.yml");
        old.set("commandNames.admLink", "AdminLink");
        old.set("publicReplies.admLink", true);

        FileConfiguration migrated = newMigrator().run(old);

        assertNotNull(migrated);
        assertEquals("adminlink", migrated.getString("commandNames.admlink"));
        assertTrue(migrated.getBoolean("publicReplies.admlink"));
        assertFalse(migrated.contains("commandNames.admLink", true));
        assertFalse(migrated.contains("publicReplies.admLink", true));
    }

    @Test
    void testMigratesWhenAdmLinkKeysAreMissing() throws IOException {
        FileConfiguration old = ConfigReader.getConfigFromResource("config_versions/4.yml");
        old.set("commandNames.admLink", null);
        old.set("publicReplies.admLink", null);

        FileConfiguration migrated = newMigrator().run(old);

        assertNotNull(migrated);
        assertEquals("admlink", migrated.getString("commandNames.admlink"));
        assertFalse(migrated.getBoolean("publicReplies.admlink"));
    }

    @Test
    void testMigratesVersion5WithoutChangingAdminLinkSettings() throws IOException {
        FileConfiguration old = ConfigReader.getConfigFromResource("config_versions/5.yml");
        old.set("commandNames.admlink", "adminlink");
        old.set("publicReplies.admlink", true);

        FileConfiguration migrated = newMigrator().run(old);

        assertNotNull(migrated);
        assertEquals(6, migrated.getInt("configVersion"));
        assertTrue(migrated.getBoolean("notifyOnRoleSync"));
        assertEquals("adminlink", migrated.getString("commandNames.admlink"));
        assertTrue(migrated.getBoolean("publicReplies.admlink"));
    }

    @Test
    void testLatestVersionIsNotMigrated() throws IOException {
        FileConfiguration latest = ConfigReader.getConfigFromResource("config.yml");
        assertNull(newMigrator().run(latest));
    }
}
