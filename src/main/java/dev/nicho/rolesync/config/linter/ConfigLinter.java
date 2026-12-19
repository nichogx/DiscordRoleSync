package dev.nicho.rolesync.config.linter;

import dev.nicho.rolesync.RoleSync;
import dev.nicho.rolesync.config.ConfigSecrets;
import dev.nicho.rolesync.minecraft.UUIDMode;
import org.bukkit.configuration.Configuration;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.UnaryOperator;

public class ConfigLinter {

    private static final String discordIdRegex = "^\\d{16,}$";
    private static final String placeholderAPIRegex = "%\\w+%";

    /** Valid table prefixes. Must be safe to add directly to SQL queries. Can be empty. */
    private static final String tablePrefixRegex = "^[A-Za-z0-9_]*$";

    /** Valid language names. Must be safe to use as a file name. */
    private static final String languageRegex = "^[A-Za-z0-9_-]+$";

    /** Valid Discord slash command names. They must also be lowercase. */
    private static final String commandNameRegex = "^[-_\\p{L}\\p{N}]{1,32}$";
    private final RoleSync plugin;
    private UnaryOperator<String> env;

    /**
     * Creates a config linter linked to the plugin.
     *
     * @param plugin a reference to the plugin
     */
    public ConfigLinter(RoleSync plugin) {
        this(plugin, System::getenv);
    }

    /**
     * Creates a config linter without linking to the plugin, for tests.
     * Some features such as warn logging are not available. Environment
     * variables are ignored, so tests don't depend on the developer's shell.
     */
    ConfigLinter() {
        this(null, name -> null);
    }

    /**
     * Creates a config linter with a custom environment variable lookup, for tests.
     *
     * @param plugin a reference to the plugin, or null
     * @param env    returns the value of an environment variable, or null if it isn't set
     */
    ConfigLinter(RoleSync plugin, UnaryOperator<String> env) {
        this.plugin = plugin;
        this.env = env;
    }

    /**
     * The list of lint rules that will run.
     */
    private final LintRule[] lintRules = {
            new LintRule("Requires config version",
                    c -> {
                        List<String> result = new ArrayList<>();

                        if (!c.isInt("configVersion")) {
                            result.add("configVersion is set incorrectly. Please do not modify this field.");
                        }

                        return result;
                    }),
            new LintRule("Validate language",
                    c -> {
                        List<String> result = new ArrayList<>();

                        String language = c.getString("language");
                        if (language == null || !language.matches(languageRegex)) {
                            result.add(String.format("Invalid language '%s', must only contain letters, numbers, underscores and dashes", language));
                        }

                        return result;
                    }),
            new LintRule("Validate bot essential config",
                    c -> {
                        List<String> result = new ArrayList<>();

                        String token = new ConfigSecrets(c, env).getBotToken();
                        if (token == null || token.isEmpty()) {
                            result.add("Invalid or empty token set in 'bot.token' (or the DRS_BOT_TOKEN environment variable)");
                        }

                        String serverId = c.getString("bot.server");
                        if (!isDiscordId(serverId)) {
                            result.add(String.format("'%s' is not a valid Discord ID for field bot.server", serverId));
                            return result;
                        }

                        if (serverId.equals("000000000000000000")) {
                            result.add("The bot.server value has not been modified from the default. Please set it in your config.yml.");
                        }

                        return result;
                    }),
            new LintRule("Validate groups",
                    c -> {
                        List<String> result = new ArrayList<>();

                        ConfigurationSection groups = c.getConfigurationSection("groups");
                        if (groups == null) {
                            result.add("At least one group configuration is required in 'groups:'");
                            return result;
                        }

                        Set<String> keys = groups.getKeys(true);
                        if (keys.isEmpty()) {
                            result.add("At least one group configuration is required in 'groups:'");
                        }

                        for (String group : keys) {
                            List<String> ids = groups.getStringList(group);
                            for (String id : ids) {
                                if (!isDiscordId(id)) {
                                    result.add(String.format("'%s' is not a valid Discord ID for field 'groups.%s'", id, group));
                                }
                            }
                        }

                        return result;
                    }),
            new LintRule("Validate database config",
                    c -> {
                        List<String> result = new ArrayList<>();

                        String dbType = c.getString("database.type");
                        if (dbType.equalsIgnoreCase("mysql")) {
                            if (c.getString("database.mysql.dbhost").isEmpty()) {
                                result.add("You must configure `database.mysql` when using database type `mysql`.");
                            }

                            if (c.getBoolean("database.mysql.disableSSL")) {
                                warn("WARNING! Using MySQL with SSL disabled. This is very unsafe. Traffic to the database is not encrypted.");
                            }
                        } else if (!dbType.equalsIgnoreCase("sqlite")) {
                            result.add(String.format("Invalid database type '%s', must be mysql or sqlite", dbType));
                        }

                        String tablePrefix = c.getString("database.tablePrefix");
                        if (tablePrefix == null || !tablePrefix.matches(tablePrefixRegex)) {
                            result.add(String.format("Invalid database.tablePrefix '%s', must only contain letters, numbers and underscores", tablePrefix));
                        }

                        return result;
                    }),
            new LintRule("Validate whitelist config",
                    c -> {
                        List<String> result = new ArrayList<>();
                        if (!c.getBoolean("manageWhitelist")) return result;

                        List<String> roles = c.getStringList("whitelistRoles");
                        if (roles == null || roles.isEmpty()) {
                            result.add("whitelistRoles must not be empty when manageWhitelist is enabled");
                            return result;
                        }

                        for (String role : roles) {
                            if (!isDiscordId(role)) {
                                result.add(String.format("'%s' is not a valid Discord ID for field 'whitelistRoles'", role));
                            }
                        }

                        return result;
                    }),
            new LintRule("Validate linked role config",
                    c -> {
                        List<String> result = new ArrayList<>();
                        if (!c.getBoolean("giveLinkedRole")) return result;

                        String role = c.getString("linkedRole");
                        if (role == null || role.isEmpty() || !role.matches(discordIdRegex)) {
                            result.add(String.format("'%s' is not a valid Discord ID for field 'linkedRole'", role));
                        }

                        return result;
                    }),
            new LintRule("Validate bot activity config",
                    c -> {
                        List<String> result = new ArrayList<>();
                        if (!c.getBoolean("botActivity.enable")) return result;

                        String pattern = c.getString("botActivity.status");
                        if (pattern == null || pattern.isEmpty()) {
                            result.add("botActivity.status must not be empty when botActivity is enabled");
                            return result;
                        }

                        if (pattern.matches(placeholderAPIRegex) && !c.getBoolean("integrations.plugins.PlaceholderAPI")) {
                            result.add("botActivity.status contains a PlaceholderAPI placeholder, but the PlaceholderAPI integration is disabled. Please set integrations.plugins.PlaceholderAPI to true.");
                        }

                        return result;
                    }),
            new LintRule("Validate discordRename",
                    c -> {
                        List<String> result = new ArrayList<>();

                        String pattern = c.getString("discordRename.template");
                        if (pattern == null || pattern.isEmpty()) {
                            return result;
                        }

                        if (pattern.matches(placeholderAPIRegex) && !c.getBoolean("integrations.plugins.PlaceholderAPI")) {
                            result.add("discordRename.template contains a PlaceholderAPI placeholder, but the PlaceholderAPI integration is disabled. Please set integrations.plugins.PlaceholderAPI to true.");
                        }

                        return result;
                    }),
            new LintRule("Validate embed config",
                    c -> {
                        List<String> result = new ArrayList<>();
                        if (!c.getBoolean("embed.useEmbed")) return result;

                        String pattern = c.getString("embed.title");
                        if (pattern == null || pattern.isEmpty()) {
                            result.add("embed.title must not be empty when embed.useEmbed is enabled");
                        }

                        ConfigurationSection colors = c.getConfigurationSection("embed.colors");
                        if (colors == null) {
                            result.add("embed.colors must not be empty when embed.useEmbed is enabled");
                            return result;
                        }

                        Set<String> keys = colors.getKeys(true);
                        if (keys.isEmpty()) {
                            result.add("embed.colors must not be empty when embed.useEmbed is enabled");
                        }

                        for (String key : keys) {
                            String color = colors.getString(key);
                            if (!color.matches("^#[0-9A-Fa-f]{1,6}$")) {
                                try {
                                    Class.forName("java.awt.Color").getField(color);
                                } catch (ClassNotFoundException | NoSuchFieldException e) {
                                    result.add(String.format("Color '%s' is not valid in field 'embed.colors.%s'", color, key));
                                }
                            }
                        }

                        return result;
                    }),
            new LintRule("Validate userUUIDMode",
                    c -> {
                        List<String> result = new ArrayList<>();

                        String mode = c.getString("userUUIDMode");
                        try {
                            UUIDMode.fromCaseInsensitive(mode);
                        } catch (IllegalArgumentException e) {
                            result.add(String.format("Value '%s' is not valid for property userUUIDMode. Please read the field's documentation for valid values.", mode));
                        }

                        return result;
                    }),
            new LintRule("Validate command names",
                    c -> {
                        List<String> result = new ArrayList<>();

                        ConfigurationSection names = c.getConfigurationSection("commandNames");
                        if (names == null) {
                            return result;
                        }

                        for (String key : names.getKeys(false)) {
                            String name = names.getString(key);
                            if (name == null) {
                                continue;
                            }

                            if (!name.matches(commandNameRegex) || !name.equals(name.toLowerCase(Locale.ROOT))) {
                                result.add(String.format("Invalid command name '%s' for commandNames.%s. Command names must be lowercase, 1-32 characters, with only letters, numbers, dashes and underscores", name, key));
                            }
                        }

                        return result;
                    }),
    };

    /**
     * Runs the linter on the given configuration.
     *
     * @param config the Bukkit configuration
     * @return A LintResult with the results from this run
     */
    public LintResult run(Configuration config) {
        LintResult results = new LintResult();

        for (LintRule rule : lintRules) {
            List<String> result = rule.run(config);
            if (result != null && !result.isEmpty()) {
                results.add(rule.getName(), result);
            }
        }

        return results;
    }

    /**
     * Logs a config warning, if the plugin is available.
     *
     * @param msg The message to log.
     */
    private void warn(String msg) {
        if (plugin == null) return;

        plugin.getLogger().warning(msg);
    }

    /**
     * @param id A potential Discord ID
     * @return true if the given string matches the Discord ID format, false if not
     */
    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    private boolean isDiscordId(String id) {
        return id != null &&
                !id.isEmpty() &&
                id.matches(discordIdRegex);
    }
}
