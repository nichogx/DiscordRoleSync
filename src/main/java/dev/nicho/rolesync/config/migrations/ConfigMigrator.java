package dev.nicho.rolesync.config.migrations;

import dev.nicho.rolesync.config.ConfigReader;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * ConfigMigrator will attempt to update the existing config.yml file
 * to a newer format. Will sequentially update from v1 to the latest version.
 */
public final class ConfigMigrator {
    private final List<ConfigMigration> migrations = new ArrayList<>();
    private final int latestVersion;

    private final JavaPlugin plugin;

    public ConfigMigrator(JavaPlugin plugin) {
        this.plugin = plugin;

        // Version 1 to 2
        ConfigMigration v1to2 = new ConfigMigration(1, "config_versions/2.yml");
        v1to2.renamedKey("botInfo.token", "bot.token");
        v1to2.renamedKey("botInfo.server", "bot.server");
        v1to2.preserveSection("groups");
        migrations.add(v1to2);

        // Version 2 to 3
        ConfigMigration v2to3 = new ConfigMigration(2, "config_versions/3.yml");
        v2to3.renamedKey("showPlayers", "botActivity.enable");
        v2to3.preserveSection("groups");
        migrations.add(v2to3);

        // Version 3 to 4
        ConfigMigration v3to4 = new ConfigMigration(3, "config_versions/4.yml");
        v3to4.function("discordRename.template", (oldCfg) -> {
            String old = oldCfg.getString("changeNicknames");
            if (old.equalsIgnoreCase("after")) {
                return "$discord_name$ ($minecraft_name$)";
            }

            if (old.equalsIgnoreCase("replace")) {
                return "$minecraft_name$";
            }

            return "";
        });
        v3to4.function("userUUIDMode", (oldCfg) -> {
            if (oldCfg.getBoolean("alwaysOnlineMode")) {
                return "ONLINE";
            }

            return "DEFAULT";
        });
        v3to4.preserveSection("groups");
        migrations.add(v3to4);

        // Version 4 to 5
        ConfigMigration v4to5 = new ConfigMigration(4, "config_versions/5.yml");
        // The keys were spelled admLink, but the code reads admlink. Discord also
        // requires lowercase command names.
        v4to5.function("commandNames.admlink", (oldCfg) -> {
            String old = oldCfg.getString("commandNames.admLink");
            if (old == null) {
                return "admlink";
            }

            return old.toLowerCase(Locale.ROOT);
        });
        v4to5.renamedKey("publicReplies.admLink", "publicReplies.admlink");
        v4to5.preserveSection("groups");
        migrations.add(v4to5);

        // Version 5 to 6
        // When updating to 7, change the resource path here.
        ConfigMigration v5to6 = new ConfigMigration(5, "config.yml");
        v5to6.preserveSection("groups");
        migrations.add(v5to6);

        try {
            this.latestVersion = ConfigReader
                    .getConfigFromResource("config.yml").getInt("configVersion", 1);
        } catch (IOException e) {
            throw new IllegalStateException("Error getting resource config.yml from the .jar: " + e.getMessage());
        }
    }

    /**
     * Runs all configured migrations for this config file.
     *
     * @param config the config file to migrate
     * @return a new config file if it was migrated, null otherwise
     */
    public FileConfiguration run(FileConfiguration config) {
        int version = config.getInt("configVersion", 1);

        if (version == this.latestVersion) {
            this.plugin.getLogger().info("Found latest config version " + version);
            return null;
        }

        ConfigMigration migration = findMigration(version);
        if (migration == null) {
            this.plugin.getLogger().warning("Unable to find config migration from version " + version + " to " + this.latestVersion);
            return null;
        }

        this.plugin.getLogger().info("Running migration from version " + version);
        FileConfiguration migrated = migration.run(config);

        if (migrated.getInt("configVersion") == version) {
            this.plugin.getLogger().severe("Config migration failed. configVersion was not updated.");
            return null;
        }

        // Try migrating again
        FileConfiguration nextMigration = this.run(migrated);
        if (nextMigration != null) {
            return nextMigration;
        }

        return migrated;
    }

    private ConfigMigration findMigration(int fromVersion) {
        for (ConfigMigration m : this.migrations) {
            if (m.getFromVersion() == fromVersion) {
                return m;
            }
        }

        return null;
    }
}
