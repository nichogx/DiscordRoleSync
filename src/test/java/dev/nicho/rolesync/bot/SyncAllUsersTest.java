package dev.nicho.rolesync.bot;

import dev.nicho.rolesync.RoleSync;
import dev.nicho.rolesync.db.SQLiteHandler;
import dev.nicho.rolesync.util.vault.VaultAPI;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.entities.User;
import net.dv8tion.jda.api.events.StatusChangeEvent;
import net.dv8tion.jda.api.events.session.SessionRecreateEvent;
import net.dv8tion.jda.api.events.session.SessionResumeEvent;
import net.dv8tion.jda.api.exceptions.ErrorResponseException;
import net.dv8tion.jda.api.requests.ErrorResponse;
import net.dv8tion.jda.api.requests.restaction.AuditableRestAction;
import net.dv8tion.jda.api.requests.restaction.CacheRestAction;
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
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SyncAllUsersTest {

    private static final String SERVER = "100000000000000001";
    private static final String LINKED_ROLE = "300000000000000002";
    private static final String WHITELIST_ROLE = "300000000000000001";
    private static final String WITH_ROLE_ID = "200000000000000001";
    private static final String WITH_ROLE_UUID = "00000000-0000-0000-0000-000000000001";
    private static final String WITHOUT_ROLE_ID = "200000000000000002";
    private static final String WITHOUT_ROLE_UUID = "00000000-0000-0000-0000-000000000002";

    @TempDir
    File tempDir;

    private MockedStatic<Bukkit> bukkit;
    private SQLiteHandler db;
    private SyncBot bot;
    private YamlConfiguration config;
    private VaultAPI vault;

    @BeforeEach
    void setUp() throws IOException, SQLException, InvalidConfigurationException {
        bukkit = Mockito.mockStatic(Bukkit.class);
        bukkit.when(Bukkit::isPrimaryThread).thenReturn(false);

        config = new YamlConfiguration();
        config.loadFromString(String.join("\n",
                "bot:",
                "  server: '" + SERVER + "'",
                "manageWhitelist: true",
                "whitelistRoles:",
                "- '" + WHITELIST_ROLE + "'",
                "requireVerification: false",
                "giveLinkedRole: false",
                "discordRename:",
                "  template: ''",
                "groups:",
                "  admin:",
                "  - '300000000000000009'",
                "database:",
                "  tablePrefix: drs",
                ""
        ));

        // Run scheduled tasks right away
        BukkitScheduler scheduler = Mockito.mock(BukkitScheduler.class);
        Mockito.when(scheduler.runTaskAsynchronously(Mockito.any(), Mockito.any(Runnable.class)))
                .thenAnswer(inv -> {
                    inv.getArgument(1, Runnable.class).run();
                    return null;
                });
        Server server = Mockito.mock(Server.class);
        Mockito.when(server.getScheduler()).thenReturn(scheduler);
        Mockito.when(server.getPluginManager()).thenReturn(Mockito.mock(PluginManager.class));

        RoleSync plugin = Mockito.mock(RoleSync.class);
        Mockito.when(plugin.getConfig()).thenReturn(config);
        Mockito.when(plugin.getLogger()).thenReturn(Logger.getLogger("SyncAllUsersTest"));
        Mockito.when(plugin.getServer()).thenReturn(server);
        vault = Mockito.mock(VaultAPI.class);
        Mockito.when(vault.setGroups(Mockito.anyString(), Mockito.any()))
                .thenReturn(new VaultAPI.GroupChangeResult(List.of(), List.of()));
        Mockito.when(plugin.getVault()).thenReturn(vault);

        db = new SQLiteHandler(plugin, new File(tempDir, "database.db"));
        Mockito.when(plugin.getDb()).thenReturn(db);

        bot = new SyncBot(plugin);
    }

    @AfterEach
    void tearDown() throws SQLException {
        db.close();
        bukkit.close();
    }

    private static Member member(String id, List<String> roleIds) {
        List<Role> roles = roleIds.stream().map(roleId -> {
            Role role = Mockito.mock(Role.class);
            Mockito.when(role.getId()).thenReturn(roleId);
            return role;
        }).toList();

        Member member = Mockito.mock(Member.class);
        Mockito.when(member.getId()).thenReturn(id);
        Mockito.when(member.getRoles()).thenReturn(roles);
        return member;
    }

    @SuppressWarnings("unchecked")
    private static void returnMember(Guild guild, Member member) {
        CacheRestAction<Member> action = Mockito.mock(CacheRestAction.class);
        Mockito.doAnswer(inv -> {
            inv.getArgument(0, Consumer.class).accept(member);
            return null;
        }).when(action).queue(Mockito.any(), Mockito.any());
        Mockito.when(guild.retrieveMemberById(member.getId())).thenReturn(action);
    }

    @Test
    void updatesWhitelistOfAllLinkedUsers() throws SQLException {
        // Linked while manageWhitelist was off, so nobody is whitelisted yet
        db.linkUser(WITH_ROLE_ID, WITH_ROLE_UUID);
        db.linkUser(WITHOUT_ROLE_ID, WITHOUT_ROLE_UUID);

        Guild guild = Mockito.mock(Guild.class);
        returnMember(guild, member(WITH_ROLE_ID, List.of(WHITELIST_ROLE)));
        returnMember(guild, member(WITHOUT_ROLE_ID, List.of()));

        JDA jda = Mockito.mock(JDA.class);
        Mockito.when(jda.getGuildById(SERVER)).thenReturn(guild);

        bot.syncAllUsers(jda);

        assertTrue(db.getLinkedUserInfo(WITH_ROLE_UUID).whitelisted);
        assertFalse(db.getLinkedUserInfo(WITHOUT_ROLE_UUID).whitelisted);
    }

    private void connect(JDA jda, JDA.Status status) throws Exception {
        Mockito.when(jda.getStatus()).thenReturn(status);
        Field field = SyncBot.class.getDeclaredField("jda");
        field.setAccessible(true);
        field.set(bot, jda);
    }

    @Test
    void doesNothingWhenTheBotIsNotConnected() throws Exception {
        db.linkUser(WITH_ROLE_ID, WITH_ROLE_UUID);

        // Never started
        bot.syncAllUsers();
        assertFalse(db.getLinkedUserInfo(WITH_ROLE_UUID).whitelisted);

        // Started, but not connected right now
        Guild guild = Mockito.mock(Guild.class);
        returnMember(guild, member(WITH_ROLE_ID, List.of(WHITELIST_ROLE)));
        JDA jda = Mockito.mock(JDA.class);
        Mockito.when(jda.getGuildById(SERVER)).thenReturn(guild);
        connect(jda, JDA.Status.CONNECTING_TO_WEBSOCKET);

        bot.syncAllUsers();

        assertFalse(db.getLinkedUserInfo(WITH_ROLE_UUID).whitelisted);
        Mockito.verify(jda, Mockito.never()).getGuildById(Mockito.anyString());
    }

    @Test
    void syncsAllUsersWhenTheBotIsConnected() throws Exception {
        db.linkUser(WITH_ROLE_ID, WITH_ROLE_UUID);

        Guild guild = Mockito.mock(Guild.class);
        returnMember(guild, member(WITH_ROLE_ID, List.of(WHITELIST_ROLE)));
        JDA jda = Mockito.mock(JDA.class);
        Mockito.when(jda.getGuildById(SERVER)).thenReturn(guild);
        connect(jda, JDA.Status.CONNECTED);

        bot.syncAllUsers();

        assertTrue(db.getLinkedUserInfo(WITH_ROLE_UUID).whitelisted);
    }

    /**
     * @return a connected bot's JDA, whose server has one member with the whitelist role
     */
    private JDA jdaWithWhitelistedMember() {
        Guild guild = Mockito.mock(Guild.class);
        returnMember(guild, member(WITH_ROLE_ID, List.of(WHITELIST_ROLE)));
        JDA jda = Mockito.mock(JDA.class);
        Mockito.when(jda.getGuildById(SERVER)).thenReturn(guild);
        return jda;
    }

    /**
     * What JDA does after the resume event: sets the status, then fires the status event.
     */
    private void finishConnecting(JDA jda) throws Exception {
        connect(jda, JDA.Status.CONNECTED);
        bot.onEvent(new StatusChangeEvent(jda, JDA.Status.CONNECTED, JDA.Status.LOADING_SUBSYSTEMS));
    }

    @Test
    void syncRequestedWhileDisconnectedRunsWhenTheSessionResumes() throws Exception {
        db.linkUser(WITH_ROLE_ID, WITH_ROLE_UUID);
        JDA jda = jdaWithWhitelistedMember();
        connect(jda, JDA.Status.WAITING_TO_RECONNECT);
        bot.syncAllUsers();

        bot.onEvent(new SessionResumeEvent(jda));
        finishConnecting(jda);

        assertTrue(db.getLinkedUserInfo(WITH_ROLE_UUID).whitelisted);
    }

    @Test
    void syncRequestedBetweenTheResumeEventAndTheConnectedStatusStillRuns() throws Exception {
        db.linkUser(WITH_ROLE_ID, WITH_ROLE_UUID);
        JDA jda = jdaWithWhitelistedMember();
        connect(jda, JDA.Status.LOADING_SUBSYSTEMS);

        bot.onEvent(new SessionResumeEvent(jda));
        bot.syncAllUsers();
        finishConnecting(jda);

        assertTrue(db.getLinkedUserInfo(WITH_ROLE_UUID).whitelisted);
    }

    @Test
    void resumingWithNothingPendingDoesNotSync() throws Exception {
        db.linkUser(WITH_ROLE_ID, WITH_ROLE_UUID);

        JDA jda = jdaWithWhitelistedMember();
        bot.onEvent(new SessionResumeEvent(jda));
        finishConnecting(jda);

        assertFalse(db.getLinkedUserInfo(WITH_ROLE_UUID).whitelisted);
    }

    @Test
    void recreatingTheSessionSyncs() throws Exception {
        db.linkUser(WITH_ROLE_ID, WITH_ROLE_UUID);
        JDA jda = jdaWithWhitelistedMember();
        SessionRecreateEvent event = Mockito.mock(SessionRecreateEvent.class);
        Mockito.when(event.getJDA()).thenReturn(jda);

        bot.onSessionRecreate(event);

        assertTrue(db.getLinkedUserInfo(WITH_ROLE_UUID).whitelisted);
    }

    @SuppressWarnings("unchecked")
    private void syncWithFailingLookup(Throwable error) {
        CacheRestAction<Member> action = Mockito.mock(CacheRestAction.class);
        Mockito.doAnswer(inv -> {
            inv.getArgument(1, Consumer.class).accept(error);
            return null;
        }).when(action).queue(Mockito.any(), Mockito.any());
        Guild guild = Mockito.mock(Guild.class);
        Mockito.when(guild.retrieveMemberById(WITH_ROLE_ID)).thenReturn(action);
        JDA jda = Mockito.mock(JDA.class);
        Mockito.when(jda.getGuildById(SERVER)).thenReturn(guild);

        bot.syncAllUsers(jda);
    }

    private static ErrorResponseException errorResponse(ErrorResponse response) {
        ErrorResponseException error = Mockito.mock(ErrorResponseException.class);
        Mockito.when(error.getErrorResponse()).thenReturn(response);
        return error;
    }

    @Test
    void usersWhoLeftTheServerLoseTheirWhitelistAndGroups() throws SQLException {
        db.linkUser(WITH_ROLE_ID, WITH_ROLE_UUID);
        db.addToWhitelist(WITH_ROLE_UUID);

        syncWithFailingLookup(errorResponse(ErrorResponse.UNKNOWN_MEMBER));

        assertFalse(db.getLinkedUserInfo(WITH_ROLE_UUID).whitelisted);
        Mockito.verify(vault).setGroups(WITH_ROLE_UUID, null);
    }

    @Test
    @SuppressWarnings("unchecked")
    void lateLookupErrorDoesNotAffectAnAccountRelinkedToAnotherUser() throws SQLException {
        db.linkUser(WITH_ROLE_ID, WITH_ROLE_UUID);

        // Keep the lookup unanswered until the account has been relinked
        CacheRestAction<Member> action = Mockito.mock(CacheRestAction.class);
        Guild guild = Mockito.mock(Guild.class);
        Mockito.when(guild.retrieveMemberById(WITH_ROLE_ID)).thenReturn(action);
        JDA jda = Mockito.mock(JDA.class);
        Mockito.when(jda.getGuildById(SERVER)).thenReturn(guild);
        bot.syncAllUsers(jda);
        ArgumentCaptor<Consumer<Throwable>> onError = ArgumentCaptor.forClass(Consumer.class);
        Mockito.verify(action).queue(Mockito.any(), onError.capture());

        db.unlink(WITH_ROLE_UUID);
        db.linkUser(WITHOUT_ROLE_ID, WITH_ROLE_UUID);
        db.addToWhitelist(WITH_ROLE_UUID);
        onError.getValue().accept(errorResponse(ErrorResponse.UNKNOWN_MEMBER));

        assertTrue(db.getLinkedUserInfo(WITH_ROLE_UUID).whitelisted);
        Mockito.verify(vault, Mockito.never()).setGroups(Mockito.anyString(), Mockito.any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void lateLookupDoesNotGiveAccessToAnAccountRelinkedToAnotherUser() throws SQLException {
        db.linkUser(WITH_ROLE_ID, WITH_ROLE_UUID);

        // Keep the lookup unanswered until the account has been relinked
        CacheRestAction<Member> action = Mockito.mock(CacheRestAction.class);
        Guild guild = Mockito.mock(Guild.class);
        Mockito.when(guild.retrieveMemberById(WITH_ROLE_ID)).thenReturn(action);
        JDA jda = Mockito.mock(JDA.class);
        Mockito.when(jda.getGuildById(SERVER)).thenReturn(guild);
        bot.syncAllUsers(jda);
        ArgumentCaptor<Consumer<Member>> onSuccess = ArgumentCaptor.forClass(Consumer.class);
        Mockito.verify(action).queue(onSuccess.capture(), Mockito.any());

        db.unlink(WITH_ROLE_UUID);
        db.linkUser(WITHOUT_ROLE_ID, WITH_ROLE_UUID);
        onSuccess.getValue().accept(member(WITH_ROLE_ID, List.of(WHITELIST_ROLE, "300000000000000009")));

        assertFalse(db.getLinkedUserInfo(WITH_ROLE_UUID).whitelisted);
        Mockito.verify(vault, Mockito.never()).setGroups(Mockito.anyString(), Mockito.any());
    }

    @Test
    void otherLookupErrorsChangeNothing() throws SQLException {
        db.linkUser(WITH_ROLE_ID, WITH_ROLE_UUID);
        db.addToWhitelist(WITH_ROLE_UUID);

        syncWithFailingLookup(errorResponse(ErrorResponse.SERVER_ERROR));
        syncWithFailingLookup(new TimeoutException());

        assertTrue(db.getLinkedUserInfo(WITH_ROLE_UUID).whitelisted);
        Mockito.verify(vault, Mockito.never()).setGroups(Mockito.anyString(), Mockito.any());
    }

    @Test
    void unverifiedUsersDontGetTheLinkedRoleOrNicknameWhenVerificationIsRequired() throws Exception {
        config.set("requireVerification", true);
        config.set("giveLinkedRole", true);
        config.set("linkedRole", LINKED_ROLE);
        config.set("discordRename.template", "$minecraft_name$");
        db.linkUser(WITH_ROLE_ID, WITH_ROLE_UUID);
        db.updateUsername(WITH_ROLE_UUID, "VerifiedPlayer");
        assertTrue(db.verify(WITH_ROLE_UUID, db.getLinkedUserInfo(WITH_ROLE_UUID).code));
        db.linkUser(WITHOUT_ROLE_ID, WITHOUT_ROLE_UUID);
        db.updateUsername(WITHOUT_ROLE_UUID, "UnverifiedPlayer");

        Role linkedRole = Mockito.mock(Role.class);
        Guild guild = Mockito.mock(Guild.class, Mockito.RETURNS_DEEP_STUBS);
        Mockito.when(guild.getRoleById(LINKED_ROLE)).thenReturn(linkedRole);
        Member verified = member(WITH_ROLE_ID, List.of());
        Member unverified = member(WITHOUT_ROLE_ID, List.of());
        for (Member member : List.of(verified, unverified)) {
            Mockito.when(member.getGuild()).thenReturn(guild);
            User user = Mockito.mock(User.class);
            Mockito.when(user.getEffectiveName()).thenReturn("Discord Name");
            Mockito.when(member.getUser()).thenReturn(user);
            Mockito.when(member.modifyNickname(Mockito.any())).thenReturn(Mockito.mock(AuditableRestAction.class));
            returnMember(guild, member);
        }
        JDA jda = Mockito.mock(JDA.class);
        Mockito.when(jda.getGuildById(SERVER)).thenReturn(guild);

        bot.syncAllUsers(jda);

        Mockito.verify(guild).addRoleToMember(verified, linkedRole);
        Mockito.verify(verified).modifyNickname("VerifiedPlayer");
        Mockito.verify(guild, Mockito.never()).addRoleToMember(Mockito.eq(unverified), Mockito.any(Role.class));
        Mockito.verify(unverified, Mockito.never()).modifyNickname("UnverifiedPlayer");
        // And they lose the role and nickname they may have had
        Mockito.verify(guild).removeRoleFromMember(unverified, linkedRole);
        Mockito.verify(unverified).modifyNickname(null);
    }
}
