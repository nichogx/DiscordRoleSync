package dev.nicho.rolesync.bot.listeners;

import dev.nicho.rolesync.RoleSync;
import dev.nicho.rolesync.db.SQLiteHandler;
import dev.nicho.rolesync.util.vault.VaultAPI;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.User;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.interactions.commands.OptionMapping;
import net.dv8tion.jda.api.requests.restaction.interactions.ReplyCallbackAction;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.PluginManager;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class SlashCommandListenerTest {

    private static final String CONFIGURED_SERVER = "100000000000000001";
    private static final String OTHER_SERVER = "100000000000000002";
    private static final String DISCORD_ID = "200000000000000001";
    private static final String UUID = "00000000-0000-0000-0000-000000000001";

    @TempDir
    File tempDir;

    private MockedStatic<Bukkit> bukkit;
    private SQLiteHandler db;
    private SlashCommandListener listener;

    @BeforeEach
    void setUp() throws IOException, SQLException, InvalidConfigurationException {
        bukkit = Mockito.mockStatic(Bukkit.class);
        bukkit.when(Bukkit::isPrimaryThread).thenReturn(false);

        YamlConfiguration config = new YamlConfiguration();
        config.loadFromString(String.join("\n",
                "database:",
                "  tablePrefix: drs",
                "bot:",
                "  server: '" + CONFIGURED_SERVER + "'"
        ));

        YamlConfiguration language;
        try (Reader reader = new InputStreamReader(
                Objects.requireNonNull(getClass().getResourceAsStream("/language/en_US.yml")),
                StandardCharsets.UTF_8)) {
            language = YamlConfiguration.loadConfiguration(reader);
        }

        BukkitScheduler scheduler = Mockito.mock(BukkitScheduler.class);
        Server server = Mockito.mock(Server.class);
        Mockito.when(server.getScheduler()).thenReturn(scheduler);
        Mockito.when(server.getPluginManager()).thenReturn(Mockito.mock(PluginManager.class));

        VaultAPI vault = Mockito.mock(VaultAPI.class);
        Mockito.when(vault.setGroups(Mockito.anyString(), Mockito.any()))
                .thenReturn(new VaultAPI.GroupChangeResult(List.of(), List.of()));

        RoleSync plugin = Mockito.mock(RoleSync.class);
        Mockito.when(plugin.getConfig()).thenReturn(config);
        Mockito.when(plugin.getLanguage()).thenReturn(language);
        Mockito.when(plugin.getLogger()).thenReturn(Logger.getLogger("SlashCommandListenerTest"));
        Mockito.when(plugin.getServer()).thenReturn(server);
        Mockito.when(plugin.getVault()).thenReturn(vault);

        db = new SQLiteHandler(plugin, new File(tempDir, "database.db"));
        Mockito.when(plugin.getDb()).thenReturn(db);

        db.linkUser(DISCORD_ID, UUID);

        listener = new SlashCommandListener(plugin, Mockito.mock(JDA.class, Mockito.RETURNS_DEEP_STUBS));
    }

    @AfterEach
    void tearDown() throws SQLException {
        db.close();
        bukkit.close();
    }

    private static SlashCommandInteractionEvent unlinkEvent(String guildId) {
        Guild guild = Mockito.mock(Guild.class);
        Mockito.when(guild.getId()).thenReturn(guildId);
        User user = Mockito.mock(User.class);
        Mockito.when(user.getId()).thenReturn(DISCORD_ID);
        OptionMapping discordUser = Mockito.mock(OptionMapping.class);
        Mockito.when(discordUser.getAsUser()).thenReturn(user);

        SlashCommandInteractionEvent event = Mockito.mock(SlashCommandInteractionEvent.class, Mockito.RETURNS_DEEP_STUBS);
        Mockito.when(event.getGuild()).thenReturn(guild);
        Mockito.when(event.getName()).thenReturn("unlink");
        Mockito.when(event.getOption("minecraft_username")).thenReturn(null);
        Mockito.when(event.getOption("discord_user")).thenReturn(discordUser);
        Mockito.when(event.getOption("offline_mode")).thenReturn(null);
        return event;
    }

    @Test
    void unlinkFromOtherServerKeepsLinkAndRepliesWrongServer() throws SQLException {
        SlashCommandInteractionEvent event = unlinkEvent(OTHER_SERVER);
        ReplyCallbackAction reply = Mockito.mock(ReplyCallbackAction.class);
        ReplyCallbackAction ephemeralReply = Mockito.mock(ReplyCallbackAction.class);
        Mockito.when(event.reply("This command can't be used in this Discord server.")).thenReturn(reply);
        Mockito.when(reply.setEphemeral(true)).thenReturn(ephemeralReply);

        listener.onSlashCommandInteraction(event);

        assertNotNull(db.getLinkedUserInfo(DISCORD_ID));
        Mockito.verify(ephemeralReply).queue();
    }

    @Test
    void unlinkFromConfiguredServerRemovesLink() throws SQLException {
        listener.onSlashCommandInteraction(unlinkEvent(CONFIGURED_SERVER));

        assertNull(db.getLinkedUserInfo(DISCORD_ID));
    }
}
