package dev.nicho.rolesync.util.vault;

import dev.nicho.rolesync.RoleSync;
import net.milkbowl.vault.permission.Permission;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.Server;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class VaultAPITest {
    static final Server server = Mockito.mock(Server.class);
    static final OfflinePlayer player = Mockito.mock(OfflinePlayer.class);
    static final String PLAYER_UUID = "069a79f4-44e9-4726-a5be-fca90e38aaf5";

    private final Set<String> playerGroups = new HashSet<>();
    private final Map<String, String> inheritedGroups = new HashMap<>(); // Group to the group it inherits
    private final Set<String> rejectedAdditions = new HashSet<>();
    private final Set<String> rejectedRemovals = new HashSet<>();
    private boolean successfulNoOps;
    private YamlConfiguration config;
    private VaultAPI vault;

    @BeforeAll
    static void setUpBukkit() {
        Mockito.when(server.getLogger()).thenReturn(Logger.getLogger("tests"));
        Bukkit.setServer(server);
    }

    @BeforeEach
    void setUp() throws InvalidConfigurationException {
        Mockito.when(server.getOfflinePlayer(UUID.fromString(PLAYER_UUID)))
                .thenReturn(player);

        // Keep the player's groups in memory, so tests can check the end result
        Permission permProvider = Mockito.mock(Permission.class);
        Mockito.when(permProvider.playerInGroup(Mockito.isNull(), Mockito.eq(player), Mockito.anyString()))
                .thenAnswer(inv -> playerGroups.contains(inv.<String>getArgument(2))
                        || playerGroups.stream().anyMatch(group ->
                                inv.getArgument(2).equals(inheritedGroups.get(group))));
        Mockito.when(permProvider.playerAddGroup(Mockito.isNull(), Mockito.eq(player), Mockito.anyString()))
                .thenAnswer(inv -> {
                    String group = inv.getArgument(2);
                    if (rejectedAdditions.contains(group)) return false;
                    return playerGroups.add(group) || successfulNoOps;
                });
        Mockito.when(permProvider.playerRemoveGroup(Mockito.isNull(), Mockito.eq(player), Mockito.anyString()))
                .thenAnswer(inv -> {
                    String group = inv.getArgument(2);
                    return !rejectedRemovals.contains(group) && playerGroups.remove(group);
                });

        config = new YamlConfiguration();
        config.loadFromString(String.join("\n",
                "groups:",
                "  admin:",
                "    - '000000000000000000'",
                "  vip:",
                "    - '111111111111111111'",
                "    - '222222222222222222'",
                "  unused: []"
        ));

        RoleSync plugin = Mockito.mock(RoleSync.class);
        Mockito.when(plugin.getConfig()).thenReturn(config);

        vault = new VaultAPI(plugin, permProvider);
    }

    @AfterEach
    void reset() {
        Mockito.reset(server);
    }

    @Test
    void addsListedGroupsAndRemovesOtherManagedGroups() {
        playerGroups.add("admin");

        VaultAPI.GroupChangeResult result = vault.setGroups(PLAYER_UUID, List.of("vip"));

        assertEquals(Set.of("vip"), playerGroups);
        assertEquals(List.of("vip"), result.getAddedGroups());
        assertEquals(List.of("admin"), result.getRemovedGroups());
    }

    @Test
    void keepsGroupsNotInConfig() {
        playerGroups.addAll(List.of("builder", "admin"));

        vault.setGroups(PLAYER_UUID, Collections.emptyList());

        assertEquals(Set.of("builder"), playerGroups);
    }

    @Test
    void nullRemovesAllManagedGroups() {
        playerGroups.addAll(List.of("admin", "vip", "builder"));

        vault.setGroups(PLAYER_UUID, null);

        assertEquals(Set.of("builder"), playerGroups);
    }

    @Test
    void groupsWithNoRolesAreNotManaged() {
        playerGroups.add("unused");

        vault.setGroups(PLAYER_UUID, Collections.emptyList());

        assertEquals(Set.of("unused"), playerGroups);
    }

    @Test
    void inheritedMembershipDoesNotBlockADirectGrant() {
        playerGroups.add("staff");
        inheritedGroups.put("staff", "vip");

        vault.setGroups(PLAYER_UUID, List.of("vip"));

        // The Discord grant must survive the unrelated parent group expiring.
        playerGroups.remove("staff");
        assertEquals(Set.of("vip"), playerGroups);
    }

    @Test
    void rejectedAdditionIsNotReportedAsAChange() {
        rejectedAdditions.add("vip");

        VaultAPI.GroupChangeResult result = vault.setGroups(PLAYER_UUID, List.of("vip"));

        assertEquals(Set.of(), playerGroups);
        assertFalse(result.hasChanges());
    }

    @Test
    void rejectedRemovalIsNotReportedAsAChange() {
        playerGroups.add("admin");
        rejectedRemovals.add("admin");

        VaultAPI.GroupChangeResult result = vault.setGroups(PLAYER_UUID, List.of());

        assertEquals(Set.of("admin"), playerGroups);
        assertFalse(result.hasChanges());
    }

    @Test
    void unchangedMembershipIsNotReportedEvenIfProviderReturnsSuccess() {
        playerGroups.add("vip");
        successfulNoOps = true;

        VaultAPI.GroupChangeResult result = vault.setGroups(PLAYER_UUID, List.of("vip"));

        assertEquals(Set.of("vip"), playerGroups);
        assertFalse(result.hasChanges());
    }

    private void configureGroupsInheritingVip(String... configOrder) {
        config.set("groups", null);
        for (String group : configOrder) {
            config.set("groups." + group, List.of("300000000000000001"));
        }
        inheritedGroups.put("admin", "vip");
        inheritedGroups.put("mod", "vip");
    }

    @Test
    void groupInheritedBeforeAndAfterIsNotReported() {
        configureGroupsInheritingVip("vip", "admin", "mod");
        playerGroups.add("admin");

        VaultAPI.GroupChangeResult result = vault.setGroups(PLAYER_UUID, List.of("vip", "mod"));

        assertEquals(Set.of("vip", "mod"), playerGroups);
        assertEquals(List.of("mod"), result.getAddedGroups());
        assertEquals(List.of("admin"), result.getRemovedGroups());
    }

    @Test
    void removedGroupIsReportedWhenAnotherRemovedGroupInheritedIt() {
        configureGroupsInheritingVip("vip", "admin", "mod");
        playerGroups.addAll(List.of("vip", "admin"));

        VaultAPI.GroupChangeResult result = vault.setGroups(PLAYER_UUID, List.of());

        assertEquals(Set.of(), playerGroups);
        assertEquals(List.of(), result.getAddedGroups());
        assertEquals(List.of("vip", "admin"), result.getRemovedGroups());
    }

    @Test
    void addedGroupIsReportedWhenAnotherAddedGroupInheritsIt() {
        configureGroupsInheritingVip("admin", "mod", "vip");

        VaultAPI.GroupChangeResult result = vault.setGroups(PLAYER_UUID, List.of("mod", "vip"));

        assertEquals(Set.of("mod", "vip"), playerGroups);
        assertEquals(List.of("mod", "vip"), result.getAddedGroups());
        assertEquals(List.of(), result.getRemovedGroups());
    }
}
