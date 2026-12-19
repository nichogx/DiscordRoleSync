package dev.nicho.rolesync;

import dev.nicho.rolesync.bot.SyncBot;
import dev.nicho.rolesync.listeners.WhitelistLoginListener;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.Listener;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs /drs reload on the real plugin code, reading a real config.yml from a temporary data folder.
 * Only the server, the scheduler (tasks run right away) and the Discord bot are fake.
 */
class RoleSyncReloadTest {

    @TempDir
    File dataFolder;

    private MockedStatic<Bukkit> bukkit;
    private RoleSync plugin;
    private SyncBot bot;
    private PluginManager pluginManager;
    private CommandSender sender;
    private final List<String> messages = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        pluginManager = Mockito.mock(PluginManager.class);
        bukkit = Mockito.mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getPluginManager).thenReturn(pluginManager);

        BukkitScheduler scheduler = Mockito.mock(BukkitScheduler.class);
        Mockito.doAnswer(i -> {
            i.<Runnable>getArgument(1).run();
            return null;
        }).when(scheduler).runTaskAsynchronously(Mockito.any(), Mockito.any(Runnable.class));
        Mockito.doAnswer(i -> {
            i.<Runnable>getArgument(1).run();
            return null;
        }).when(scheduler).runTask(Mockito.any(), Mockito.any(Runnable.class));
        Server server = Mockito.mock(Server.class);
        Mockito.when(server.getScheduler()).thenReturn(scheduler);
        Mockito.when(server.getPluginManager()).thenReturn(pluginManager);

        plugin = Mockito.mock(RoleSync.class, invocation -> {
            String name = invocation.getMethod().getName();
            return name.equals("setEnabled") || name.equals("debugLog") ? null : invocation.callRealMethod();
        });
        Mockito.doReturn(server).when(plugin).getServer();
        Mockito.doReturn(Logger.getAnonymousLogger()).when(plugin).getLogger();
        Mockito.doReturn(dataFolder).when(plugin).getDataFolder();
        // The defaults and language files bundled in the .jar
        Mockito.doAnswer(i -> RoleSync.class.getClassLoader().getResourceAsStream(i.<String>getArgument(0)))
                .when(plugin).getResource(Mockito.anyString());
        set(JavaPlugin.class, "configFile", new File(dataFolder, "config.yml"));

        bot = Mockito.mock(SyncBot.class);
        set(RoleSync.class, "bot", bot);

        sender = Mockito.mock(CommandSender.class);
        Mockito.when(sender.hasPermission("discordrolesync.reload")).thenReturn(true);
        Mockito.doAnswer(i -> messages.add(i.getArgument(0))).when(sender).sendMessage(Mockito.anyString());

        writeConfig(config -> {
        });
        // Loads config.yml, the same way the plugin does when it enables
        plugin.reloadConfig();
        set(RoleSync.class, "language",
                YamlConfiguration.loadConfiguration(new File("src/main/resources/language/en_US.yml")));
        set(RoleSync.class, "chatPrefix", "[DRS] ");
    }

    @AfterEach
    void tearDown() {
        bukkit.close();
    }

    private void set(Class<?> owner, String name, Object value) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        field.set(plugin, value);
    }

    private Object getField(String name) throws Exception {
        Field field = RoleSync.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(plugin);
    }

    /**
     * Writes a valid config.yml, based on the one in the .jar, with the changes applied.
     */
    private void writeConfig(Consumer<YamlConfiguration> changes) throws IOException {
        YamlConfiguration config = YamlConfiguration.loadConfiguration(new File("src/main/resources/config.yml"));
        config.set("bot.token", "not-a-real-token");
        config.set("bot.server", "100000000000000001");
        config.set("groups.admin", List.of("200000000000000001"));
        config.set("groups.mod", null);
        config.set("groups.vip", null);
        changes.accept(config);
        config.save(new File(dataFolder, "config.yml"));
    }

    private void reload(Consumer<YamlConfiguration> changes) throws IOException {
        writeConfig(changes);
        messages.clear();
        assertTrue(plugin.onCommand(sender, null, "drs", new String[]{"reload"}));
    }

    private String allMessages() {
        return String.join("\n", messages);
    }

    @Test
    void testBotRestartKeyRestartsTheBotAndTellsTheSender() throws IOException {
        reload(config -> config.set("commandNames.link", "vincular"));

        Mockito.verify(bot).start();
        Mockito.verify(bot, Mockito.never()).syncAllUsers();
        assertTrue(allMessages().contains("Reload complete"));
        assertTrue(allMessages().contains("Bot has been restarted."));
    }

    @Test
    void testUserSyncKeysSyncAllUsersWithoutRestartingTheBot() throws IOException {
        reload(config -> config.set("whitelistRoles", List.of("200000000000000009")));
        Mockito.verify(bot).syncAllUsers();

        reload(config -> {
            config.set("whitelistRoles", List.of("200000000000000009"));
            config.set("groups.admin", List.of("200000000000000001", "200000000000000002"));
        });
        Mockito.verify(bot, Mockito.times(2)).syncAllUsers();

        Mockito.verify(bot, Mockito.never()).start();
        assertFalse(allMessages().contains("Bot has been restarted."));
        assertTrue(allMessages().contains("Reload complete"));
    }

    @Test
    void testSettingsReadOnEveryUseDoNothingElse() throws IOException {
        reload(config -> config.set("discordUrl", "https://discord.gg/example"));

        Mockito.verify(bot, Mockito.never()).start();
        Mockito.verify(bot, Mockito.never()).syncAllUsers();
        assertTrue(allMessages().contains("Reload complete"));
    }

    @Test
    void testDatabaseChangeNamesTheKeysAndDoesNotRestartTheBot() throws IOException {
        reload(config -> {
            config.set("database.tablePrefix", "other");
            config.set("database.mysql.dbhost", "db.example.com");
        });

        assertTrue(allMessages().contains("Some changes only apply after a server restart: "
                + "database.mysql.dbhost, database.tablePrefix"), allMessages());
        Mockito.verify(bot, Mockito.never()).start();
        Mockito.verify(bot, Mockito.never()).syncAllUsers();
    }

    @Test
    void testManageWhitelistRegistersAndUnregistersTheLoginListener() throws Exception {
        reload(config -> config.set("manageWhitelist", true));

        ArgumentCaptor<Listener> registered = ArgumentCaptor.forClass(Listener.class);
        Mockito.verify(pluginManager).registerEvents(registered.capture(), Mockito.eq(plugin));
        assertTrue(registered.getValue() instanceof WhitelistLoginListener);
        assertEquals(registered.getValue(), getField("whitelistListener"));

        // Reloading again with it still on keeps the same listener
        reload(config -> config.set("manageWhitelist", true));
        Mockito.verify(pluginManager, Mockito.times(1)).registerEvents(Mockito.any(), Mockito.any());

        reload(config -> config.set("manageWhitelist", false));
        assertNull(getField("whitelistListener"));

        // Turning it on again registers a new listener
        reload(config -> config.set("manageWhitelist", true));
        Mockito.verify(pluginManager, Mockito.times(2)).registerEvents(Mockito.any(), Mockito.any());
        assertNotNull(getField("whitelistListener"));
    }

    @Test
    void testNewChatPrefixIsUsedInTheReloadMessage() throws IOException {
        reload(config -> config.set("chatPrefix.text", "[Sync]"));

        assertEquals("[Sync] ", plugin.getChatPrefix());
        assertTrue(messages.get(0).contains("[Sync] "), messages.get(0));
        assertFalse(messages.get(0).contains("[DRS]"), messages.get(0));
    }

    @Test
    void testInvalidConfigKeepsTheOldConfig() throws Exception {
        reload(config -> {
            config.set("manageWhitelist", true);
            config.set("chatPrefix.text", "[Sync]");
            config.set("groups", null); // At least one group is required
        });

        assertEquals(1, messages.size());
        assertTrue(messages.get(0).contains("Reload failed: config.yml is invalid"), messages.get(0));
        assertFalse(plugin.getConfig().getBoolean("manageWhitelist"));
        assertEquals("[DRS] ", plugin.getChatPrefix());
        assertNull(getField("whitelistListener"));
        Mockito.verify(bot, Mockito.never()).start();
        Mockito.verify(bot, Mockito.never()).syncAllUsers();
    }
}
