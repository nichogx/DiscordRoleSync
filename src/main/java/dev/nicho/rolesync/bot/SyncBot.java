package dev.nicho.rolesync.bot;

import dev.nicho.rolesync.RoleSync;
import dev.nicho.rolesync.bot.discord.BotPermissionChecker;
import dev.nicho.rolesync.bot.discord.DiscordAgent;
import dev.nicho.rolesync.bot.listeners.MemberEventsListener;
import dev.nicho.rolesync.bot.listeners.SlashCommandListener;
import dev.nicho.rolesync.config.ConfigSecrets;
import dev.nicho.rolesync.db.DatabaseHandler;
import me.clip.placeholderapi.PlaceholderAPI;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.JDABuilder;
import net.dv8tion.jda.api.entities.Activity;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.User;
import net.dv8tion.jda.api.events.StatusChangeEvent;
import net.dv8tion.jda.api.events.guild.GuildJoinEvent;
import net.dv8tion.jda.api.events.session.ReadyEvent;
import net.dv8tion.jda.api.events.session.SessionRecreateEvent;
import net.dv8tion.jda.api.events.session.ShutdownEvent;
import net.dv8tion.jda.api.exceptions.ErrorResponseException;
import net.dv8tion.jda.api.exceptions.InvalidTokenException;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.requests.ErrorResponse;
import net.dv8tion.jda.api.requests.GatewayIntent;
import net.dv8tion.jda.api.utils.cache.CacheFlag;
import org.bukkit.Server;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.sql.SQLException;
import java.time.Duration;
import java.util.List;

public class SyncBot extends ListenerAdapter {

    private final RoleSync plugin;
    private final DiscordAgent discordAgent;

    private volatile JDA jda = null;

    private BukkitTask presenceTimer;

    /**
     * Set when a sync of all users was requested while the bot was not connected.
     */
    private volatile boolean syncPending = false;

    /**
     * Held while the bot starts or shuts down, so restarts can't overlap and leave two bots running.
     */
    private final Object lifecycleLock = new Object();

    public SyncBot(RoleSync plugin) {
        super();
        this.plugin = plugin;
        this.discordAgent = new DiscordAgent(plugin);
    }

    /**
     * Starts the bot. If it is already running, it is shut down first. Blocks until logged in.
     *
     * @throws InvalidTokenException if the token is invalid
     * @throws IllegalStateException if the bot is not in the configured server
     */
    public void start() throws InvalidTokenException, IllegalStateException {
        synchronized (lifecycleLock) {
            shutdown();

            plugin.getLogger().info("Initializing bot");
            JDA newJda = buildJDA();

            synchronized (this) {
                this.jda = newJda;
            }

            SlashCommandListener slashCommandListener = new SlashCommandListener(plugin, newJda);
            newJda.addEventListener(
                    this,
                    new MemberEventsListener(plugin),
                    slashCommandListener
            );

            plugin.getLogger().info("Updating bot commands");
            newJda.updateCommands()
                    .addCommands(slashCommandListener.getCommandData())
                    .queue((cmds) -> {
                        plugin.getLogger().info("Updated bot commands successfully");
                    });
        }
    }

    /**
     * Logs in to Discord. Blocks until logged in.
     *
     * @return the new JDA instance
     * @throws InvalidTokenException if the token is invalid
     */
    JDA buildJDA() throws InvalidTokenException {
        JDABuilder builder = JDABuilder
                .create(new ConfigSecrets(plugin.getConfig()).getBotToken(),
                        GatewayIntent.GUILD_MEMBERS,
                        GatewayIntent.GUILD_MODERATION)
                .disableCache(
                        CacheFlag.EMOJI,
                        CacheFlag.STICKER,
                        CacheFlag.ONLINE_STATUS,
                        CacheFlag.SCHEDULED_EVENTS,
                        CacheFlag.VOICE_STATE,
                        CacheFlag.ACTIVITY,
                        CacheFlag.CLIENT_STATUS,
                        CacheFlag.SOUNDBOARD_SOUNDS
                );

        return builder.build();
    }

    /**
     * Shuts down the bot. Blocks for up to two seconds before forcing shutdown.
     */
    public void shutdown() {
        synchronized (lifecycleLock) {
            this.stopTimers();

            JDA old = this.jda;
            if (old == null) return;
            synchronized (this) {
                plugin.getLogger().info("Shutting down bot...");
                old.shutdown();

                try {
                    if (!old.awaitShutdown(Duration.ofSeconds(2))) {
                        plugin.getLogger().info("Forcing bot to shut down");
                        old.shutdownNow();
                        old.awaitShutdown();
                    }

                    // JDA leaves its connections to Discord open. Their threads would fail to load classes
                    // if they only closed after the server has closed the plugin's JAR.
                    old.getHttpClient().connectionPool().evictAll();

                    // So nothing uses the dead JDA if the next login fails
                    this.jda = null;
                    plugin.getLogger().info("Bot has been shut down");
                } catch (InterruptedException e) {
                    throw new RuntimeException(e);
                }
            }
        }
    }

    @Override
    public void onReady(ReadyEvent event) {

        // Stop all existing timers before re-setting them
        // Will lock `this`.
        stopTimers();

        plugin.getLogger().info("Logged in: " + event.getJDA().getSelfUser().getName());

        if (this.plugin.getConfig().getBoolean("botActivity.enable")) {
            Server server = this.plugin.getServer();

            // Lock to update the timers
            synchronized (this) {
                this.presenceTimer = server.getScheduler().runTaskTimerAsynchronously(this.plugin, () -> {
                    String template = plugin.getConfig().getString("botActivity.status");
                    String msg = template
                            .replace("$online_players$", String.valueOf(server.getOnlinePlayers().size()))
                            .replace("$total_players$", String.valueOf(server.getMaxPlayers()));

                    // Only make a database call if required
                    if (template.contains("$linked_players$")) {
                        try {
                            msg = msg.replace("$linked_players$",
                                    String.valueOf(plugin.getDb().getLinkedUserCount())
                            );
                        } catch (SQLException e) {
                            plugin.getLogger().warning("Error getting linked user count to set on the Bot's activity: " + e.getMessage());
                        }
                    }

                    // PlaceholderAPI if it's available
                    if (plugin.getIntegrationEnabled("PlaceholderAPI")) {
                        msg = PlaceholderAPI.setPlaceholders(null, msg);
                    }

                    event.getJDA().getPresence().setActivity(Activity.customStatus(msg));
                }, 0L, 3600L); // run every 3 minutes
            }
        }

        if (event.getJDA().getGuildById(plugin.getConfig().getString("bot.server")) == null) {
            plugin.getLogger().severe("Bot is not a member of the configured server. This plugin will not work correctly.");
        }

        syncAllUsers(event.getJDA());

        warnAboutOtherServers(event.getJDA().getGuilds());
    }

    @Override
    public void onStatusChange(@NotNull StatusChangeEvent event) {
        // Not onSessionResume, since JDA only sets the status to CONNECTED after that event. A sync
        // requested between the two would stay pending.
        if (event.getNewStatus() == JDA.Status.CONNECTED && syncPending) {
            syncAllUsers(event.getJDA());
        }
    }

    @Override
    public void onSessionRecreate(@NotNull SessionRecreateEvent event) {
        // Events may have been missed while disconnected
        syncAllUsers(event.getJDA());
    }

    /**
     * Re-checks the groups, whitelist status, linked role and nickname of every linked user.
     * If the bot is not connected, this runs once it connects again. Does nothing if the bot
     * is not started, since starting it syncs all users.
     * Must not run on the main thread.
     */
    public void syncAllUsers() {
        JDA current = this.jda;
        if (current == null) {
            plugin.debugLog("Bot is not started, not syncing all users");
            return;
        }

        if (current.getStatus() != JDA.Status.CONNECTED) {
            syncPending = true;

            // Check again, in case the bot reconnected before the flag was set
            if (current.getStatus() != JDA.Status.CONNECTED) {
                plugin.debugLog("Bot is not connected, syncing all users when it reconnects");
                return;
            }
        }

        syncAllUsers(current);
    }

    void syncAllUsers(JDA jda) {
        syncPending = false;

        Guild guild = jda.getGuildById(plugin.getConfig().getString("bot.server"));
        if (guild == null) return; // Logged in onReady

        // The settings these check can change on reload
        for (String warning : BotPermissionChecker.check(plugin.getConfig(), guild)) {
            plugin.getLogger().warning(warning);
        }

        try {
            plugin.getDb().forAllLinkedUsers((userInfo) ->
                    guild.retrieveMemberById(userInfo.discordId).queue(member -> {
                        DatabaseHandler.LinkedUserInfo current = getIfStillLinked(userInfo);
                        if (member != null && current != null) {
                            if (current.verified || !plugin.getConfig().getBoolean("requireVerification")) {
                                discordAgent.giveRoleAndNickname(member, current.username, current.uuid);
                            } else {
                                discordAgent.removeRoleAndNickname(member);
                            }
                            discordAgent.checkMemberRoles(member, current);
                        }
                    }, error -> {
                        if (error instanceof ErrorResponseException response
                                && (response.getErrorResponse() == ErrorResponse.UNKNOWN_MEMBER
                                || response.getErrorResponse() == ErrorResponse.UNKNOWN_USER)) {
                            // Left the server while the bot wasn't listening
                            DatabaseHandler.LinkedUserInfo current = getIfStillLinked(userInfo);
                            if (current != null) discordAgent.removeDepartedUser(current);
                        } else {
                            plugin.getLogger().warning("Could not check the Discord user " + userInfo.discordId
                                    + ": " + error.getMessage());
                        }
                    }));
        } catch (SQLException e) {
            plugin.getLogger().severe("An error occurred while checking all users.\n" +
                    e.getMessage());
        }
    }

    /**
     * Reads a link again, since it may have changed while waiting for Discord to answer.
     *
     * @return the current info, or null if the accounts are no longer linked to each other
     */
    @Nullable
    private DatabaseHandler.LinkedUserInfo getIfStillLinked(DatabaseHandler.LinkedUserInfo userInfo) {
        try {
            DatabaseHandler.LinkedUserInfo current = plugin.getDb().getLinkedUserInfo(userInfo.discordId);
            if (current != null && current.uuid.equals(userInfo.uuid)) return current;
        } catch (SQLException e) {
            plugin.getLogger().severe("An error occurred while checking if a user is still linked.\n" +
                    e.getMessage());
        }

        return null;
    }

    @Override
    public void onGuildJoin(@NotNull GuildJoinEvent event) {
        if (isConfiguredServer(event.getGuild())) return;

        plugin.getLogger().warning("Bot was added to the Discord server " + describe(event.getGuild())
                + ", which is not the configured server. Only one server is supported. "
                + "Events from this server will be ignored.");
    }

    /**
     * Logs a warning if the bot is in any server other than the configured one.
     *
     * @param guilds All the servers the bot is in
     */
    void warnAboutOtherServers(List<Guild> guilds) {
        List<String> others = guilds.stream()
                .filter(g -> !isConfiguredServer(g))
                .map(SyncBot::describe)
                .toList();
        if (others.isEmpty()) return;

        plugin.getLogger().warning("Bot is in more than one Discord server, but only the configured server ("
                + plugin.getConfig().getString("bot.server") + ") is supported. "
                + "Events from these servers will be ignored: " + String.join(", ", others));
    }

    private boolean isConfiguredServer(Guild guild) {
        return guild.getId().equals(plugin.getConfig().getString("bot.server"));
    }

    private static String describe(Guild guild) {
        return guild.getName() + " (" + guild.getId() + ")";
    }

    @Override
    public void onShutdown(@NotNull ShutdownEvent event) {
        // Will lock `this`
        this.stopTimers();
    }

    /**
     * @return the JDA, or null if the bot has not started or is shut down
     */
    public @Nullable JDA getJDA() {
        return jda;
    }

    public DiscordAgent getAgent() {
        return discordAgent;
    }

    /**
     * Stops all timers that have been created for the bot.
     */
    private void stopTimers() {
        synchronized (this) {
            if (this.presenceTimer != null) {
                this.presenceTimer.cancel();
                this.presenceTimer = null;
            }
        }
    }

    /**
     * Gets a Discord username from a Discord ID
     *
     * @param discordId The Discord ID to check
     * @return The Discord username. null if not found.
     */
    public @Nullable String getDiscordUsername(String discordId) {
        JDA current = this.jda;
        if (current == null) return null;

        User user = current.getUserById(discordId);
        if (user == null) return null;

        return user.getName();
    }

    /**
     * Gets a Discord nickname from a Discord ID
     *
     * @param discordId The Discord ID to check
     * @return The Discord nickname. null if not found.
     */
    public @Nullable String getDiscordDisplayName(String discordId) {
        JDA current = this.jda;
        if (current == null) return null;

        User user = current.getUserById(discordId);
        if (user == null) return null;

        return user.getEffectiveName();
    }
}
