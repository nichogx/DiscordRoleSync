package dev.nicho.rolesync.config;

import org.bukkit.configuration.Configuration;
import org.bukkit.configuration.ConfigurationSection;

import java.util.*;

/**
 * The settings that changed between two versions of config.yml, used by /drs reload
 * to decide what needs to be re-applied.
 */
public final class ConfigChanges {

    /**
     * Settings that are only read when the Discord bot starts, such as the slash commands.
     * A key also covers everything under it.
     */
    private static final List<String> botRestartKeys = List.of(
            "bot.token",
            "bot.server",
            "requireVerification",
            "commandNames",
            "userUUIDMode",
            "language",
            "botActivity.enable"
    );

    /**
     * Settings that are only applied to a linked user when that user is synced, such as their
     * groups or whitelist status, so every linked user must be synced again.
     * The whitelist status is only kept up to date while manageWhitelist is on.
     * A key also covers everything under it.
     */
    private static final List<String> userSyncKeys = List.of(
            "manageWhitelist",
            "whitelistRoles",
            "groups",
            "giveLinkedRole",
            "linkedRole",
            "discordRename"
    );

    /**
     * Settings that can only be applied when the plugin starts. A key also covers everything under it.
     */
    private static final List<String> serverRestartKeys = List.of(
            "database"
    );

    private final SortedSet<String> changedKeys;

    private ConfigChanges(SortedSet<String> changedKeys) {
        this.changedKeys = changedKeys;
    }

    /**
     * Compares two configs. Missing keys are compared using each config's defaults.
     *
     * @param before the config in use before the reload
     * @param after  the newly loaded config
     * @return the changes between them
     */
    public static ConfigChanges between(Configuration before, Configuration after) {
        Set<String> keys = new HashSet<>(before.getKeys(true));
        keys.addAll(after.getKeys(true));

        SortedSet<String> changed = new TreeSet<>();
        for (String key : keys) {
            Object oldValue = before.get(key);
            Object newValue = after.get(key);

            // Sections are compared through their children
            if (oldValue instanceof ConfigurationSection && newValue instanceof ConfigurationSection) continue;
            if (!Objects.equals(oldValue, newValue)) {
                changed.add(key);
            }
        }

        return new ConfigChanges(changed);
    }

    /**
     * Checks if a setting, or anything under it, changed.
     *
     * @param key the setting, such as "manageWhitelist" or "commandNames"
     * @return true if it changed
     */
    public boolean changed(String key) {
        return changedKeys.stream().anyMatch(k -> isUnder(k, key));
    }

    /**
     * @return true if a setting that is only read when the Discord bot starts changed
     */
    public boolean needsBotRestart() {
        return botRestartKeys.stream().anyMatch(this::changed);
    }

    /**
     * @return true if every linked user must be synced again. Starting the bot also does this.
     */
    public boolean needsUserSync() {
        return userSyncKeys.stream().anyMatch(this::changed);
    }

    /**
     * @return the changed settings that only apply after a server restart, sorted
     */
    public List<String> needsServerRestart() {
        return changedKeys.stream()
                .filter(k -> serverRestartKeys.stream().anyMatch(prefix -> isUnder(k, prefix)))
                .toList();
    }

    private static boolean isUnder(String key, String prefix) {
        return key.equals(prefix) || key.startsWith(prefix + ".");
    }
}
