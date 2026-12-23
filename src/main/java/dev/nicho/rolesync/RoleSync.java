package dev.nicho.rolesync;

import dev.nicho.rolesync.bot.SyncBot;
import dev.nicho.rolesync.config.ConfigChanges;
import dev.nicho.rolesync.config.ConfigSecrets;
import dev.nicho.rolesync.config.linter.ConfigLinter;
import dev.nicho.rolesync.config.linter.LintResult;
import dev.nicho.rolesync.config.migrations.ConfigMigration;
import dev.nicho.rolesync.config.migrations.ConfigMigrator;
import dev.nicho.rolesync.db.DatabaseHandler;
import dev.nicho.rolesync.db.MySQLHandler;
import dev.nicho.rolesync.db.SQLiteHandler;
import dev.nicho.rolesync.integrations.placeholders.RoleSyncPlaceholderExpansion;
import dev.nicho.rolesync.listeners.PlayerJoinListener;
import dev.nicho.rolesync.listeners.WhitelistLoginListener;
import dev.nicho.rolesync.minecraft.UUIDMode;
import dev.nicho.rolesync.util.caching.MetricCacher;
import dev.nicho.rolesync.util.plugin_meta.PluginVersion;
import dev.nicho.rolesync.util.vault.VaultAPI;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import net.dv8tion.jda.api.exceptions.InvalidTokenException;
import net.milkbowl.vault.permission.Permission;
import org.bstats.bukkit.Metrics;
import org.bstats.charts.SimplePie;
import org.bstats.charts.SingleLineChart;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;
import org.intellij.lang.annotations.PrintFormat;
import org.jetbrains.annotations.Nullable;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.SQLException;
import java.util.*;
import java.util.logging.Level;
import java.util.stream.Stream;

public class RoleSync extends JavaPlugin {

    private static final String defaultLanguage = "en_US";

    private YamlConfiguration language = null;

    private String configError = null;
    private volatile boolean configLoaded = false;

    private DatabaseHandler db = null;
    private SyncBot bot = null;
    private VaultAPI vault = null;
    private PluginVersion pluginVersion = null;

    private volatile String chatPrefix = null;

    private WhitelistLoginListener whitelistListener = null;
    private RoleSyncPlaceholderExpansion placeholderExpansion = null;

    @Override
    @SuppressFBWarnings(value = "PATH_TRAVERSAL_IN", justification = "Paths are constants inside the plugin's data folder")
    public void onLoad() {
        try {
            // Delete old libraries that were downloaded with DependencyManager
            File libFolder = new File(getDataFolder(), "lib");
            if (libFolder.exists() && libFolder.isDirectory()) {
                getLogger().info("Deleting old lib folder");
                deleteDirectory(libFolder.toPath());
            }

            // Delete old language folder that was replaced with translations
            File langFolder = new File(getDataFolder(), "language");
            if (langFolder.exists() && langFolder.isDirectory()) {
                getLogger().info("Deleting old language folder");
                deleteDirectory(langFolder.toPath());
            }

            // Create the new translations folder
            Files.createDirectories(Paths.get(getDataFolder().getPath(), "translations"));
        } catch (Exception e) {
            getLogger().severe("An error occurred while updating old plugin configuration.\n" +
                    e.getMessage());
            this.setEnabled(false);
        }

        try {
            getLogger().info("Reading config.yml");
            saveDefaultConfig();

            ConfigLinter linter = new ConfigLinter(this);

            getLogger().info("Attempting to migrate config.yml");
            ConfigMigrator migrator = new ConfigMigrator(this);
            FileConfiguration updatedConfig = migrator.run(getConfig());
            if (updatedConfig != null) {
                getLogger().info("Config file has been migrated. Validating...");

                LintResult lintResult = linter.run(updatedConfig);
                if (!lintResult.isValid()) {
                    throw new InvalidConfigurationException("Migrated config.yml failed to validate: " + lintResult);
                }

                getLogger().info("Migrated config.yml has been validated.");

                // Save old config to a backup file
                getConfig().save(Paths.get(getDataFolder().getPath(), String.format(
                        "config-bkp-%d-%d.yml",
                        getConfig().getInt("configVersion", 1),
                        System.currentTimeMillis()
                )).toString());

                // Save new config
                updatedConfig.save(Paths.get(getDataFolder().getPath(), "config.yml").toString());

                reloadConfig();
                getLogger().info("Done migrating configs!");
            } else {
                getLogger().info("No configs to migrate.");
            }

            getLogger().info("Validating config.yml");
            LintResult lintResult = linter.run(getConfig());
            if (!lintResult.isValid()) {
                throw new InvalidConfigurationException("config.yml failed to validate: " + lintResult);
            }
            getLogger().info("config.yml has been validated!");

            loadLang();
        } catch (InvalidConfigurationException e) {
            this.configError = "One of the yml files is invalid.\n" + e.getMessage();
            getLogger().severe(this.configError);
            this.setEnabled(false);
            return;
        } catch (IOException e) {
            getLogger().severe("An error occurred while loading the yml files.\n" + e);
            this.setEnabled(false);
            return;
        }

        loadChatPrefix();

        this.configLoaded = true;
    }

    @Override
    public void onEnable() {
        if (!this.configLoaded) {
            getLogger().severe("Not enabling DiscordRoleSync since the config files failed to load. " +
                    "Make sure no errors are shown when loading the config and language files.");

            // This error has already been printed, but people don't scroll up enough
            // and end up asking why the plugin is not enabled. Print it again here as
            // it's the most common reason the plugin is disabled
            if (this.configError != null) {
                getLogger().severe(this.configError);
            }

            this.setEnabled(false);

            return;
        }

        try {
            if (getConfig().getString("database.type").equalsIgnoreCase("mysql")) {
                this.db = new MySQLHandler(this,
                        getConfig().getString("database.mysql.dbhost"),
                        getConfig().getInt("database.mysql.dbport"),
                        getConfig().getString("database.mysql.dbname"),
                        getConfig().getString("database.mysql.dbuser"),
                        new ConfigSecrets(getConfig()).getDbPassword());
            } else {
                this.db = new SQLiteHandler(this, new File(getDataFolder(), "database.db"));
            }

            // get permissions provider (vault)
            RegisteredServiceProvider<Permission> rsp = Bukkit.getServicesManager().getRegistration(Permission.class);
            if (rsp == null) {
                throw new IllegalStateException("Vault is not loaded.");
            }

            this.vault = new VaultAPI(this, rsp.getProvider());
            this.bot = new SyncBot(this);
            startBot(null);

        } catch (IOException | SQLException e) {
            getLogger().severe("Error setting up database.\n" + e.getMessage());
            this.setEnabled(false);

            return;
        } catch (IllegalStateException e) {
            getLogger().severe("Vault is not installed/loaded. Please install VaultUnlocked (or the original Vault).");
            this.setEnabled(false);

            return;
        }

        // event listeners
        updateWhitelistListener();
        // Shared so the startup and join checks reuse the latest version instead of each asking Modrinth
        pluginVersion = new PluginVersion(this);
        getServer().getPluginManager().registerEvents(new PlayerJoinListener(this), this);

        // bstats metrics
        registerMetrics();

        // Contacts Modrinth, so it runs off the main thread to not hold up server startup
        getServer().getScheduler().runTaskAsynchronously(this, () -> {
            try {
                checkLatestVersion();
            } catch (IOException e) {
                getLogger().warning("Unable to run checks on the installed plugin version.\n" + e.getMessage());
            }
        });

        // PlaceholderAPI
        updatePlaceholderExpansion();
    }

    /**
     * Registers or unregisters the whitelist listener, following manageWhitelist.
     */
    private void updateWhitelistListener() {
        boolean enabled = getConfig().getBoolean("manageWhitelist");

        if (enabled && this.whitelistListener == null) {
            this.whitelistListener = new WhitelistLoginListener(this);
            getServer().getPluginManager().registerEvents(this.whitelistListener, this);

            if (getServer().hasWhitelist()) {
                getLogger().warning("manageWhitelist is enabled, but the vanilla whitelist is also on. "
                        + "Players allowed by DiscordRoleSync will still be kicked unless they are on the vanilla whitelist. "
                        + "Turn it off with /whitelist off or white-list=false in server.properties.");
            }
        } else if (!enabled && this.whitelistListener != null) {
            HandlerList.unregisterAll(this.whitelistListener);
            this.whitelistListener = null;
        }
    }

    /**
     * Registers or unregisters the PlaceholderAPI expansion, following integrations.plugins.PlaceholderAPI.
     */
    private void updatePlaceholderExpansion() {
        boolean enabled = getIntegrationEnabled("PlaceholderAPI");

        if (enabled && this.placeholderExpansion == null) {
            this.placeholderExpansion = new RoleSyncPlaceholderExpansion(this);
            this.placeholderExpansion.register();
        } else if (!enabled && this.placeholderExpansion != null) {
            this.placeholderExpansion.unregister();
            this.placeholderExpansion = null;
        }
    }

    private void loadChatPrefix() {
        this.chatPrefix = getConfig().getString("chatPrefix.text", "[DRS]") + " ";
    }

    @Override
    public void onDisable() {
        synchronized (this) {
            // Cleanup bot
            if (this.bot != null)
                this.bot.shutdown();

            for (MetricCacher<?> cacher : metricCaches.values()) {
                cacher.stop();
            }

            // Close the database after the bot, since bot events use it
            if (this.db != null) {
                try {
                    this.db.close();
                } catch (SQLException e) {
                    getLogger().warning("Unable to close the database.\n" + e.getMessage());
                }
            }
        }
    }

    private final Map<String, MetricCacher<?>> metricCaches = new HashMap<>();

    public void registerMetrics() {
        Metrics metrics = new Metrics(this, 7533);

        // Simple metrics, no caching required.

        metrics.addCustomChart(new SimplePie("used_language",
                () -> getConfig().getString("language")));

        metrics.addCustomChart(new SimplePie("whitelist_enabled",
                () -> String.valueOf(getConfig().getBoolean("manageWhitelist"))));

        metrics.addCustomChart(new SimplePie("linked_role",
                () -> String.valueOf(getConfig().getBoolean("giveLinkedRole"))));

        metrics.addCustomChart(new SimplePie("show_players_online",
                () -> String.valueOf(getConfig().getBoolean("botActivity.enable"))));

        metrics.addCustomChart(new SimplePie("require_verification",
                () -> String.valueOf(getConfig().getBoolean("requireVerification"))));

        metrics.addCustomChart(new SimplePie("user_uuid_mode",
                () -> UUIDMode.fromCaseInsensitive(getConfig().getString("userUUIDMode")).toString()));

        metrics.addCustomChart(new SimplePie("change_nicknames", () -> {
            if (!getConfig().getString("discordRename.template").isEmpty()) {
                return "Custom";
            }

            return "No";
        }));

        metrics.addCustomChart(new SimplePie("database_type", () -> {
            if (getConfig().getString("database.type").equalsIgnoreCase("mysql")) {
                return "MySQL";
            }

            return "SQLite"; // default is sqlite
        }));

        metrics.addCustomChart(new SimplePie("changed_alternative_server", () -> {
            if (getConfig().getString("alternativeServer").isEmpty()) {
                return "Not changed";
            }

            return "Changed";
        }));

        metrics.addCustomChart(new SimplePie("permissions_plugin", () -> {
            String permPlugin = vault.getPermPluginName();

            if (permPlugin != null && !permPlugin.isEmpty()) return permPlugin;
            return "unknown/other";
        }));

        metrics.addCustomChart(new SimplePie("use_embeds",
                () -> String.valueOf(getConfig().getBoolean("embed.useEmbed"))));

        metrics.addCustomChart(new SimplePie("enabled_geyser_support",
                () -> String.valueOf(getConfig().getBoolean("experimental.geyser.enableGeyserSupport", false))));

        metrics.addCustomChart(new SimplePie("integration_placeholder_api",
                () -> String.valueOf(getIntegrationEnabled("PlaceholderAPI"))));

        // Expensive metrics, or metrics that shouldn't run on the main thread.

        String linkedUsersChartId = "linked_users"; // Update linked user count every 10 minutes
        MetricCacher<Integer> linkedUsersCache = new MetricCacher<>(this, () -> db.getLinkedUserCount(), 12000L);
        this.metricCaches.put(linkedUsersChartId, linkedUsersCache);

        this.getServer().getScheduler().runTaskLater(this, () -> {
            // All metrics are added a few seconds after initializing them, so that the caches have
            // time to populate.

            metrics.addCustomChart(new SingleLineChart(linkedUsersChartId, linkedUsersCache::getValue));
        }, 200L); // 10 seconds
    }

    /**
     * Checks the installed version against the latest available, and logs
     * appropriate messages if the user is running either old or unsupported versions.
     *
     * @throws IOException if we need to and can't contact Modrinth.
     */
    private void checkLatestVersion() throws IOException {
        String installedVersion = getDescription().getVersion();
        String latestVersion = pluginVersion.getLatestVersion();

        PluginVersion.VersionType versionType = PluginVersion.getVersionType(installedVersion);
        if (versionType != PluginVersion.VersionType.RELEASE) {
            // Server is running an unsupported version. Alert the user.
            getLogger().warning(language.getString("nonReleaseVersion.running." + versionType.toString()));
            return;
        }

        // Server is running a release version. Check for updates and send if available.
        if (PluginVersion.isOldRelease(installedVersion, latestVersion)) {
            getLogger().warning(String.format(
                    "%s %s %s, %s %s",
                    language.getString("notLatestVersion"),
                    language.getString("current"), installedVersion,
                    language.getString("latest"), latestVersion
            ));
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        // no arguments
        if (args.length < 1) { // print usage and return
            sender.sendMessage(ChatColor.BLUE + chatPrefix + ChatColor.RESET + language.getString("usage") + "\n" +
                    ChatColor.BLUE + chatPrefix + ChatColor.RESET + "/drs reload: " + language.getString("drsReloadDescription") + "\n" +
                    ChatColor.BLUE + chatPrefix + ChatColor.RESET + "/drs botrestart: " + language.getString("drsBotRestartDescription") + "\n" +
                    ChatColor.BLUE + chatPrefix + ChatColor.RESET + "/drs verify: " + language.getString("drsVerifyDescription")
            );

            return true;
        }

        if (args[0].equalsIgnoreCase("reload")) {
            if (!sender.hasPermission("discordrolesync.reload")) {
                sender.sendMessage(ChatColor.BLUE + chatPrefix + ChatColor.RED + language.getString("noPermissionError"));

                return false;
            }

            // Validate before reloading, so an invalid config never replaces the one in use
            LintResult lintResult = lintConfigFile();
            if (!lintResult.isValid()) {
                getLogger().severe("config.yml failed to validate, keeping the previous config: " + lintResult);
                sender.sendMessage(ChatColor.BLUE + chatPrefix + ChatColor.RED + language.getString("reloadFailed"));

                return true;
            }

            FileConfiguration oldConfig = getConfig();
            reloadConfig();
            loadLang();

            ConfigChanges changes = ConfigChanges.between(oldConfig, getConfig());
            loadChatPrefix();
            updateWhitelistListener();
            updatePlaceholderExpansion();

            sender.sendMessage(ChatColor.BLUE + chatPrefix + ChatColor.GREEN + language.getString("reloadComplete"));

            List<String> needsRestart = changes.needsServerRestart();
            if (!needsRestart.isEmpty()) {
                String keys = String.join(", ", needsRestart);
                getLogger().warning("These config.yml changes only apply after a server restart: " + keys);
                sender.sendMessage(ChatColor.BLUE + chatPrefix + ChatColor.YELLOW
                        + language.getString("reloadNeedsRestart") + " " + keys);
            }

            if (changes.needsBotRestart()) {
                // Starting the bot also syncs all users
                getLogger().info("Restarting the bot to apply the config.yml changes");
                startBot(sender);
            } else if (changes.needsUserSync()) {
                getServer().getScheduler().runTaskAsynchronously(this, () -> bot.syncAllUsers());
            }

            return true;
        } else if (args[0].equalsIgnoreCase("botrestart")) {
            if (!sender.hasPermission("discordrolesync.botrestart")) {
                sender.sendMessage(ChatColor.BLUE + chatPrefix + ChatColor.RED + language.getString("noPermissionError"));

                return false;
            }

            startBot(sender);

            return true;
        } else if (args[0].equalsIgnoreCase("verify")) {
            if (sender instanceof Player) {
                this.getServer().getScheduler().runTaskAsynchronously(this, () -> {
                    try {
                        DatabaseHandler.LinkedUserInfo userInfo = db.getLinkedUserInfo(((Player) sender).getUniqueId().toString());
                        if (userInfo == null) {
                            sender.sendMessage(ChatColor.BLUE + chatPrefix + ChatColor.RESET + language.getString("pleaseLink")
                                    + " " + getConfig().getString("discordUrl"));
                        } else if (!userInfo.verified) {
                            sender.sendMessage(ChatColor.BLUE + chatPrefix + ChatColor.RESET + language.getString("verification.instructions")
                                    .replace("$verify_command_name$", getConfig().getString("commandNames.verify", "verify"))
                                    .replace("$verification_code$", ChatColor.AQUA + String.valueOf(userInfo.code) + ChatColor.RESET));
                        } else {
                            sender.sendMessage(ChatColor.BLUE + chatPrefix + ChatColor.RESET + language.getString("verification.alreadyVerified"));
                        }
                    } catch (SQLException e) {
                        sender.sendMessage(ChatColor.RED + language.getString("commandError"));
                        getLogger().severe("An error occurred while getting linked user info.\n" + e.getMessage());
                    }
                });

                return true;
            } else {
                sender.sendMessage(ChatColor.BLUE + chatPrefix + ChatColor.RED + "This command can only be used in game.");

                return false;
            }
        }

        return true;
    }

    /**
     * Validates config.yml on disk, without loading it into the plugin.
     * Defaults from the .jar are applied, the same way reloadConfig() does.
     *
     * @return the lint result
     */
    private LintResult lintConfigFile() {
        YamlConfiguration config = YamlConfiguration.loadConfiguration(new File(getDataFolder(), "config.yml"));

        InputStream defaults = getResource("config.yml");
        if (defaults != null) {
            try (Reader reader = new InputStreamReader(defaults, StandardCharsets.UTF_8)) {
                config.setDefaults(YamlConfiguration.loadConfiguration(reader));
            } catch (IOException e) {
                getLogger().warning("Could not read the default config.yml from the .jar.\n" + e.getMessage());
            }
        }

        return new ConfigLinter(this).run(config);
    }

    private void loadLang() {
        getLogger().info("Updating custom translation files");

        int updated = updateLangFiles();
        getLogger().info(String.format("Updated %d language file%s", updated, updated == 1 ? "" : "s"));

        String lang = getConfig().getString("language");
        getLogger().info("Reading language file for " + lang);
        language = loadLangFile(lang);
        getLogger().info("Language file loaded! " + language.getString("hello"));
    }

    /**
     * Updates all language files in the data folder to add potentially missing
     * keys, using the .jar's en_US as source of truth.
     * If any keys are missing, they will be added from the same language.yml in
     * the .jar, and from en_US as a fallback.
     *
     * @return how many files were updated
     */
    @SuppressFBWarnings(value = "PATH_TRAVERSAL_IN", justification = "File names come from listing the translations folder")
    private int updateLangFiles() {
        // Get all keys that are supposed to exist, from en_US in the .jar
        YamlConfiguration english;
        try (InputStream stream = getResource(String.format("language/%s.yml", defaultLanguage))) {
            if (stream == null) {
                throw new IllegalStateException("Default language file not found in the .jar");
            }

            try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                english = YamlConfiguration.loadConfiguration(reader);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to read the default language file from the .jar", e);
        }

        Set<String> keys = english.getKeys(true);

        int updated = 0;

        File languageFolder = new File(getDataFolder(), "translations");
        if (!languageFolder.isDirectory()) {
            // If the language folder does not exist, then there are no
            // language files to update.
            return 0;
        }

        // Go through all existing language files, checking if each needs to be updated
        File[] languageFiles = languageFolder.listFiles(f -> f.isFile() && f.getName().endsWith(".yml"));
        if (languageFiles == null) {
            throw new UncheckedIOException(new IOException("Failed to list the translations folder"));
        }

        for (File file : languageFiles) {
            String language = file.getName();

            YamlConfiguration loaded = YamlConfiguration.loadConfiguration(file);
            ArrayList<String> missingKeys = new ArrayList<>();
            for (String key : keys) {
                if (!loaded.contains(key)) {
                    missingKeys.add(key);
                }
            }

            // No keys are missing from this file, move on!
            if (missingKeys.isEmpty()) continue;
            getLogger().info(String.format("Language file %s is missing keys, updating...", language));

            String languageResource = String.format("language/%s", language);
            try (InputStream resourceStream = getResource(languageResource)) {
                if (resourceStream == null)
                    languageResource = "language/en_US.yml";
            } catch (IOException e) {
                languageResource = "language/en_US.yml";
            }

            ConfigMigration migration = new ConfigMigration(languageResource);
            FileConfiguration newConfig = migration.run(loaded);

            try {
                newConfig.save(Paths.get(getDataFolder().getPath(), "translations", language).toString());
            } catch (IOException e) {
                getLogger().severe("Failed to update language file." + e.getMessage());
                continue;
            }

            updated++;
        }

        return updated;
    }

    /**
     * Deletes a directory and everything inside it.
     *
     * @param directory the directory to delete
     * @throws IOException if any file could not be deleted
     */
    private static void deleteDirectory(Path directory) throws IOException {
        try (Stream<Path> paths = Files.walk(directory)) {
            // Delete children before their parent directories
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        }
    }

    /**
     * Loads the requested language file.
     * Will load from plugin/DiscordRoleSync/translations/ if it exists,
     * otherwise will just read from the .jar.
     * If the language file does not exist, will default to en_US.
     *
     * @param language the language filename to use (without the extension).
     * @return the found or newly created file (extracted from the .jar)
     */
    @SuppressFBWarnings(value = "PATH_TRAVERSAL_IN", justification = "The language name is validated by ConfigLinter")
    private YamlConfiguration loadLangFile(String language) {
        File langFile = new File(getDataFolder(), String.format("translations/%s.yml", language));

        if (langFile.exists()) {
            getLogger().info(String.format("Found custom translation %s.yml", language));
            return YamlConfiguration.loadConfiguration(langFile);
        }

        try (InputStream stream = getResource(String.format("language/%s.yml", language))) {
            if (stream != null) {
                try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                    return YamlConfiguration.loadConfiguration(reader);
                }
            }
        } catch (IOException e) {
            // Fall through and treat it as not found
        }

        if (language.equals(defaultLanguage)) {
            throw new IllegalStateException(
                    String.format("%s.yml is the default language and was not found. This is a bug. " +
                            "Please contact the developer.", defaultLanguage)
            );
        }

        getLogger().warning(
                String.format("Language file %s.yml does not exist in jar or in custom translation folder" +
                        ". Is it supported? Defaulting to %s.", language, defaultLanguage));
        return loadLangFile(defaultLanguage);
    }

    /**
     * Starts or restarts the bot off the main thread.
     *
     * @param sender who restarted the bot, told if it worked. null on startup, where an invalid token or setting
     *               disables the plugin. Any other failure keeps it enabled without the bot.
     */
    void startBot(@Nullable CommandSender sender) {
        this.getServer().getScheduler().runTaskAsynchronously(this, () -> {
            try {
                this.bot.start();
            } catch (RuntimeException e) {
                if (sender == null) {
                    if (!(e instanceof InvalidTokenException || e instanceof IllegalArgumentException)) {
                        // Probably temporary, so keep the plugin enabled and the whitelist enforced
                        getLogger().log(Level.SEVERE, "The bot could not start. The plugin stays enabled without the bot. "
                                + "Run /drs botrestart once Discord is reachable.", e);
                        return;
                    }

                    getLogger().log(Level.SEVERE, "Error starting the bot. Did you set your token in config.yml or the DRS_BOT_TOKEN environment variable?", e);

                    // Switch back to main thread to disable ourselves
                    this.getServer().getScheduler().runTask(this, () -> this.setEnabled(false));
                    return;
                }

                // Keep the plugin enabled, so the whitelist stays enforced while the token is fixed
                getLogger().log(Level.SEVERE, "Error starting the bot. The plugin stays enabled without the bot. "
                        + "Check your token in config.yml or the DRS_BOT_TOKEN environment variable, then run /drs botrestart.", e);
                this.getServer().getScheduler().runTask(this, () -> sender.sendMessage(
                        ChatColor.BLUE + chatPrefix + ChatColor.RED + language.getString("botStartFailed")));
                return;
            }

            if (sender != null) {
                this.getServer().getScheduler().runTask(this, () -> sender.sendMessage(
                        ChatColor.BLUE + chatPrefix + ChatColor.GREEN + language.getString("botRestarted")));
            }
        });
    }

    /**
     * @return the chat prefix, followed by a space
     */
    public String getChatPrefix() {
        return chatPrefix;
    }

    public FileConfiguration getLanguage() {
        return language;
    }

    public DatabaseHandler getDb() {
        return db;
    }

    public VaultAPI getVault() {
        return vault;
    }

    public PluginVersion getPluginVersion() {
        return pluginVersion;
    }

    public SyncBot getBot() {
        return bot;
    }

    /**
     * Checks if a plugin integration is enabled
     *
     * @param integration The plugin's name
     * @return true if enabled, false otherwise
     */
    public boolean getIntegrationEnabled(String integration) {
        return Bukkit.getPluginManager().isPluginEnabled(integration) &&
                getConfig().getBoolean("integrations.plugins." + integration, true);
    }

    /**
     * Logs a debug message.
     * Apparently, Bukkit does not let you change the level of the default plugin logger, so I guess
     * we'll do this...
     *
     * @param format The message to log. Supports String.format() syntax
     * @param args The String.format() args
     */
    public void debugLog(@PrintFormat String format, Object... args) {
        // Enable debug logging
        String installedVersion = getDescription().getVersion();
        PluginVersion.VersionType versionType = PluginVersion.getVersionType(installedVersion);
        boolean isDevVersion = versionType != PluginVersion.VersionType.RELEASE && versionType != PluginVersion.VersionType.RELEASE_CANDIDATE;
        if (isDevVersion || getConfig().getBoolean("enableDebugLogging", false)) {
            getLogger().warning(String.format("[DEBUG] " + format, args));
        }
    }
}
