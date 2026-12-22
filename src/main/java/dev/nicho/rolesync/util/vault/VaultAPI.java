package dev.nicho.rolesync.util.vault;

import dev.nicho.rolesync.RoleSync;
import net.milkbowl.vault.permission.Permission;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.ConfigurationSection;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * VaultAPI is a class responsible for managing permissions and groups for players
 * using the Vault permissions API. It integrates with a specified Permission provider
 * to manage group assignments and permissions for players.
 */
public class VaultAPI {

    private final Permission permProvider;
    private final RoleSync plugin;

    /**
     * Creates a VaultAPI that will manage groups.
     *
     * @param plugin the JavaPlugin
     * @throws IllegalStateException if Vault is not loaded.
     */
    public VaultAPI(RoleSync plugin, Permission permProvider) throws IllegalStateException {
        this.permProvider = permProvider;
        this.plugin = plugin;
    }

    /**
     * Sets a user's groups to the ones in the list, removing any managed groups
     * that are not in the list.
     *
     * @param uuid   the UUID of the user to manage permissions
     * @param groups the list of groups to set or null to remove all managed
     * @return the managed groups the player gained and lost, including inherited ones
     */
    public GroupChangeResult setGroups(String uuid, @Nullable List<String> groups) {
        OfflinePlayer player = Bukkit.getOfflinePlayer(UUID.fromString(uuid));
        List<String> managedGroups = getManagedGroups();

        // Groups can inherit each other, so changing one can affect membership in another.
        // Compare before and after the whole sync, not around each change.
        List<String> groupsBefore = filterCurrentGroups(player, managedGroups);

        // Remove groups that shouldn't be there
        for (String managedPerm : managedGroups) {
            if (groups == null || !groups.contains(managedPerm)) {
                removeGroup(player, managedPerm);
            }
        }

        // Add groups that should be there
        if (groups != null) groups.forEach(group -> addGroup(player, group));

        List<String> groupsAfter = filterCurrentGroups(player, managedGroups);

        List<String> addedGroups = new ArrayList<>(groupsAfter);
        addedGroups.removeAll(groupsBefore);
        List<String> removedGroups = new ArrayList<>(groupsBefore);
        removedGroups.removeAll(groupsAfter);

        return new GroupChangeResult(addedGroups, removedGroups);
    }

    /**
     * Filters a list of groups to the ones the player is in, directly or by inheritance.
     */
    private List<String> filterCurrentGroups(OfflinePlayer player, List<String> groups) {
        List<String> currentGroups = new ArrayList<>();
        for (String group : groups) {
            if (permProvider.playerInGroup(null, player, group)) currentGroups.add(group);
        }

        return currentGroups;
    }

    /**
     * Adds a group to a player. Always requests the direct grant, because
     * the player's current membership can be inherited.
     */
    private void addGroup(OfflinePlayer player, String group) {
        plugin.debugLog("Adding group %s to player %s", group, player.getName());
        permProvider.playerAddGroup(null, player, group);
    }

    /**
     * Removes a group from a player.
     */
    private void removeGroup(OfflinePlayer player, String group) {
        if (permProvider.playerInGroup(null, player, group)) {
            plugin.debugLog("Removing group %s from player %s", group, player.getName());
            permProvider.playerRemoveGroup(null, player, group);
        }
    }

    /**
     * Checks if the specified player has the given permission.
     *
     * @param player the OfflinePlayer whose permission is to be checked
     * @param permission the permission node to check for the player
     * @return true if the player has the permission, false otherwise
     */
    public boolean hasPermission(OfflinePlayer player, String permission) {
        return permProvider.playerHas(null, player, permission);
    }

    /**
     * Gets the name of the permission plugin Vault detected
     *
     * @return the name of the plugin
     */
    public String getPermPluginName() {
        return this.permProvider.getName();
    }

    protected List<String> getManagedGroups() {
        ConfigurationSection perms = plugin.getConfig().getConfigurationSection("groups");
        List<String> managedGroups = new ArrayList<>();
        for (String perm : perms.getKeys(true)) {
            if (perms.getStringList(perm).isEmpty()) continue;
            managedGroups.add(perm);
        }

        return managedGroups;
    }

    /**
     * Represents the result of a group change operation, containing lists of
     * groups that were added and removed.
     */
    public static class GroupChangeResult {
        private final List<String> addedGroups;
        private final List<String> removedGroups;

        public GroupChangeResult(List<String> addedGroups, List<String> removedGroups) {
            this.addedGroups = Collections.unmodifiableList(addedGroups);
            this.removedGroups = Collections.unmodifiableList(removedGroups);
        }

        public List<String> getAddedGroups() {
            return addedGroups;
        }

        public List<String> getRemovedGroups() {
            return removedGroups;
        }

        public boolean hasChanges() {
            return !addedGroups.isEmpty() || !removedGroups.isEmpty();
        }
    }
}
