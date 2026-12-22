package dev.nicho.rolesync.bot.discord;

import dev.nicho.rolesync.RoleSync;
import dev.nicho.rolesync.config.ConfigReader;
import dev.nicho.rolesync.util.vault.VaultAPI;
import net.milkbowl.vault.permission.Permission;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.OfflinePlayer;
import org.bukkit.Server;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RoleSyncNotificationTest {
    private static final String PLAYER_UUID = "069a79f4-44e9-4726-a5be-fca90e38aaf5";

    private final Queue<Runnable> workerTasks = new ArrayDeque<>();
    private final Queue<Runnable> mainTasks = new ArrayDeque<>();
    private final Set<String> playerGroups = new HashSet<>();
    private final List<String> messages = new ArrayList<>();
    private MockedStatic<Bukkit> bukkit;
    private YamlConfiguration config;
    private FileConfiguration language;
    private PluginManager pluginManager;
    private Player onlinePlayer;
    private boolean mainThread = true;
    private boolean online = true;
    private boolean rejectChanges;
    private String fallbackGroup;
    private DiscordAgent agent;

    @BeforeEach
    void setUp() throws InvalidConfigurationException, IOException {
        bukkit = Mockito.mockStatic(Bukkit.class);
        OfflinePlayer offlinePlayer = Mockito.mock(OfflinePlayer.class);
        bukkit.when(() -> Bukkit.getOfflinePlayer(UUID.fromString(PLAYER_UUID))).thenReturn(offlinePlayer);
        bukkit.when(() -> Bukkit.getPlayer(UUID.fromString(PLAYER_UUID))).thenAnswer(inv -> {
            assertTrue(mainThread, "Player lookup must run on the main thread");
            return onlinePlayer;
        });
        onlinePlayer = Mockito.mock(Player.class);
        Mockito.when(onlinePlayer.isOnline()).thenAnswer(inv -> {
            assertTrue(mainThread, "Online state must be checked on the main thread");
            return online;
        });
        Mockito.doAnswer(inv -> {
            assertTrue(mainThread, "Messages must be sent on the main thread");
            messages.add(ChatColor.stripColor(inv.getArgument(0)));
            return null;
        }).when(onlinePlayer).sendMessage(Mockito.anyString());

        config = new YamlConfiguration();
        config.loadFromString("groups:\n  admin: ['100']\n  vip: ['200']\n"
                + "notifyOnRoleSync: true\nchatPrefix:\n  text: '[DRS]'\n");
        Permission provider = Mockito.mock(Permission.class);
        Mockito.when(provider.playerInGroup(Mockito.isNull(), Mockito.eq(offlinePlayer), Mockito.anyString()))
                .thenAnswer(inv -> playerGroups.contains(inv.<String>getArgument(2)));
        Mockito.when(provider.playerAddGroup(Mockito.isNull(), Mockito.eq(offlinePlayer), Mockito.anyString()))
                .thenAnswer(inv -> !rejectChanges && playerGroups.add(inv.getArgument(2)));
        Mockito.when(provider.playerRemoveGroup(Mockito.isNull(), Mockito.eq(offlinePlayer), Mockito.anyString()))
                .thenAnswer(inv -> {
                    if (rejectChanges) return false;
                    boolean removed = playerGroups.remove(inv.<String>getArgument(2));
                    if (fallbackGroup != null && playerGroups.isEmpty()) playerGroups.add(fallbackGroup);
                    return removed;
                });

        BukkitScheduler scheduler = Mockito.mock(BukkitScheduler.class);
        Mockito.when(scheduler.runTaskAsynchronously(Mockito.any(Plugin.class), Mockito.any(Runnable.class)))
                .thenAnswer(inv -> {
                    workerTasks.add(inv.getArgument(1));
                    return null;
                });
        Mockito.when(scheduler.runTask(Mockito.any(Plugin.class), Mockito.any(Runnable.class)))
                .thenAnswer(inv -> {
                    mainTasks.add(inv.getArgument(1));
                    return null;
                });
        pluginManager = Mockito.mock(PluginManager.class);
        Server server = Mockito.mock(Server.class);
        Mockito.when(server.getScheduler()).thenReturn(scheduler);
        Mockito.when(server.getPluginManager()).thenReturn(pluginManager);

        language = ConfigReader.getConfigFromResource("language/en_US.yml");
        RoleSync plugin = Mockito.mock(RoleSync.class);
        Mockito.when(plugin.getConfig()).thenReturn(config);
        Mockito.when(plugin.getLanguage()).thenReturn(language);
        Mockito.when(plugin.getServer()).thenReturn(server);
        Mockito.when(plugin.getVault()).thenReturn(new VaultAPI(plugin, provider));
        agent = new DiscordAgent(plugin);
    }

    @AfterEach
    void tearDown() {
        bukkit.close();
    }

    private void runWorkerTasks() {
        mainThread = false;
        try {
            while (!workerTasks.isEmpty()) workerTasks.remove().run();
        } finally {
            mainThread = true;
        }
    }

    private void runMainTasks() {
        while (!mainTasks.isEmpty()) mainTasks.remove().run();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void sendsChangesOnMainThreadWithEitherPermissionScheduler(boolean permissionsEx) {
        if (permissionsEx) {
            Mockito.when(pluginManager.getPlugin("PermissionsEx")).thenReturn(Mockito.mock(Plugin.class));
        }
        playerGroups.add("admin");

        agent.setPermissions(PLAYER_UUID, List.of("vip"));
        assertEquals(List.of(), messages);
        runWorkerTasks();
        assertEquals(List.of(), messages);
        runMainTasks();

        assertEquals(Set.of("vip"), playerGroups);
        assertEquals(List.of("[DRS] Your roles have been synced from Discord. Added: vip. Removed: admin."), messages);
    }

    @Test
    void onlyMentionsAddedGroupsWhenNoneWereRemoved() {
        agent.setPermissions(PLAYER_UUID, List.of("vip"));
        runWorkerTasks();
        runMainTasks();

        assertEquals(List.of("[DRS] Your roles have been synced from Discord. Added: vip."), messages);
    }

    @Test
    void onlyMentionsRemovedGroupsWhenNoneWereAdded() {
        playerGroups.add("admin");

        agent.setPermissions(PLAYER_UUID, List.of());
        runWorkerTasks();
        runMainTasks();

        assertEquals(List.of("[DRS] Your roles have been synced from Discord. Removed: admin."), messages);
    }

    @Test
    void languageControlsWhereGroupsAppear() {
        language.set("rolesSynced.added", "$groups$ added");
        language.set("rolesSynced.removed", "$groups$ removed");
        playerGroups.add("admin");

        agent.setPermissions(PLAYER_UUID, List.of("vip"));
        runWorkerTasks();
        runMainTasks();

        assertEquals(List.of("[DRS] Your roles have been synced from Discord. vip added. admin removed."), messages);
    }

    @Test
    void skipsDeliveryIfPlayerDisconnectsBeforeMainTaskRuns() {
        agent.setPermissions(PLAYER_UUID, List.of("vip"));
        runWorkerTasks();

        onlinePlayer = null;
        runMainTasks();

        assertEquals(Set.of("vip"), playerGroups);
        assertEquals(List.of(), messages);
    }

    @Test
    void checksOnlineStateAtDelivery() {
        agent.setPermissions(PLAYER_UUID, List.of("vip"));
        runWorkerTasks();

        online = false;
        runMainTasks();

        assertEquals(Set.of("vip"), playerGroups);
        assertEquals(List.of(), messages);
    }

    @Test
    void disabledNotificationsStillSyncGroups() {
        config.set("notifyOnRoleSync", false);

        agent.setPermissions(PLAYER_UUID, List.of("vip"));
        runWorkerTasks();
        runMainTasks();

        assertEquals(Set.of("vip"), playerGroups);
        assertEquals(List.of(), messages);
    }

    @Test
    void unchangedGroupsDoNotNotify() {
        playerGroups.add("vip");

        agent.setPermissions(PLAYER_UUID, List.of("vip"));
        runWorkerTasks();
        runMainTasks();

        assertEquals(Set.of("vip"), playerGroups);
        assertEquals(List.of(), messages);
    }

    @Test
    void rejectedChangesDoNotNotify() {
        playerGroups.add("admin");
        rejectChanges = true;

        agent.setPermissions(PLAYER_UUID, List.of("vip"));
        runWorkerTasks();
        runMainTasks();

        assertEquals(Set.of("admin"), playerGroups);
        assertEquals(List.of(), messages);
    }

    @Test
    void repeatedSyncDoesNotAnnounceRemovalOfAnAutomaticallyRestoredDefaultGroup() {
        config.set("groups.default", List.of("300"));
        fallbackGroup = "default";
        playerGroups.add("default");

        // Some providers restore the default group when removing the last group,
        // while still returning success for the removal.
        for (int sync = 0; sync < 2; sync++) {
            agent.setPermissions(PLAYER_UUID, List.of());
            runWorkerTasks();
            runMainTasks();
        }

        assertEquals(Set.of("default"), playerGroups);
        assertEquals(List.of(), messages);
    }
}
