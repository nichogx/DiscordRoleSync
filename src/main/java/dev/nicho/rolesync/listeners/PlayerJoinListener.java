package dev.nicho.rolesync.listeners;

import dev.nicho.rolesync.RoleSync;
import dev.nicho.rolesync.db.DatabaseHandler.LinkedUserInfo;
import dev.nicho.rolesync.util.plugin_meta.PluginVersion;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.Guild;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

import java.io.IOException;
import java.sql.SQLException;

public class PlayerJoinListener implements Listener {

    private final RoleSync plugin;

    public PlayerJoinListener(RoleSync plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        String uuid = player.getUniqueId().toString();
        String username = player.getName();

        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                LinkedUserInfo usrInfo = plugin.getDb().getLinkedUserInfo(uuid);
                if (usrInfo != null) {
                    if (!username.equals(usrInfo.username)) {
                        plugin.getLogger().info(
                                String.format("User with UUID %s has changed names from '%s' to '%s', updating in the database...", uuid, usrInfo.username, username)
                        );
                        plugin.getDb().updateUsername(uuid, username);
                    }

                    // Only proceed and give the linked role if the user is verified
                    if (plugin.getConfig().getBoolean("requireVerification") && !usrInfo.verified) return;

                    // The bot is not connected yet, or it failed to restart. Roles are synced when it is ready.
                    JDA jda = plugin.getBot().getJDA();
                    if (jda == null || jda.getStatus() != JDA.Status.CONNECTED) return;

                    Guild guild = jda.getGuildById(plugin.getConfig().getString("bot.server"));
                    if (guild != null) guild.retrieveMemberById(usrInfo.discordId).queue(member -> {
                        if (member == null) return;

                        plugin.getBot().getAgent().giveRoleAndNickname(member, username, uuid);
                    });
                }
            } catch (SQLException e) {
                plugin.getLogger().severe("Error while checking/updating newly joined user's username.\n" +
                        e.getMessage());
            }
        });

        if (player.hasPermission("discordrolesync.notifyupdates")) {
            String installedVersion = plugin.getDescription().getVersion();
            PluginVersion.VersionType versionType = PluginVersion.getVersionType(installedVersion);

            if (versionType != PluginVersion.VersionType.RELEASE) {
                // Server is running an unsupported version. Alert the user.
                String message = ChatColor.BLUE + plugin.getChatPrefix() + ChatColor.RED
                        + plugin.getLanguage().getString("nonReleaseVersion.running." + versionType.toString());

                event.getPlayer().sendMessage(message);
                return;
            }

            plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
                // Server is running a release version. Check for updates and send if available.
                String latestVersion;
                try {
                    latestVersion = plugin.getPluginVersion().getLatestVersion();
                } catch (IOException e) {
                    plugin.getLogger().warning("Error while checking for latest version." + e.getMessage());
                    return;
                }

                if (PluginVersion.isOldRelease(installedVersion, latestVersion)) {
                    String message = ChatColor.BLUE + plugin.getChatPrefix() + ChatColor.AQUA
                            + plugin.getLanguage().getString("notLatestVersion") + "\n" +
                            ChatColor.BLUE + plugin.getChatPrefix() + ChatColor.AQUA + plugin.getLanguage().getString("current") + " "
                            + ChatColor.RED + installedVersion + ChatColor.AQUA + "\n" +
                            ChatColor.BLUE + plugin.getChatPrefix() + ChatColor.AQUA + plugin.getLanguage().getString("latest") + " "
                            + ChatColor.GREEN + latestVersion;

                    event.getPlayer().sendMessage(message);
                }
            });
        }
    }
}
