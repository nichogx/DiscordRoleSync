package dev.nicho.rolesync;

import dev.nicho.rolesync.bot.SyncBot;
import net.dv8tion.jda.api.exceptions.InvalidTokenException;
import org.bukkit.Server;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.io.File;
import java.lang.reflect.Field;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RoleSyncStartBotTest {

    private RoleSync plugin;
    private SyncBot bot;
    private CommandSender sender;

    @BeforeEach
    void setUp() throws Exception {
        // Real startBot, with only the server and its scheduler faked. Tasks run right away.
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

        plugin = Mockito.mock(RoleSync.class, invocation ->
                invocation.getMethod().getName().equals("setEnabled") ? null : invocation.callRealMethod());
        Mockito.doReturn(server).when(plugin).getServer();
        Mockito.doReturn(Logger.getAnonymousLogger()).when(plugin).getLogger();

        bot = Mockito.mock(SyncBot.class);
        sender = Mockito.mock(CommandSender.class);
        set("bot", bot);
        set("chatPrefix", "[DRS] ");
        set("language", YamlConfiguration.loadConfiguration(new File("src/main/resources/language/en_US.yml")));
    }

    private boolean disabled() {
        return Mockito.mockingDetails(plugin).getInvocations().stream()
                .anyMatch(i -> i.getMethod().getName().equals("setEnabled") && i.getArgument(0).equals(false));
    }

    private void set(String name, Object value) throws Exception {
        Field field = RoleSync.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(plugin, value);
    }

    @Test
    void testAnyFailureAfterReloadTellsTheSenderAndKeepsThePluginEnabled() {
        Mockito.doThrow(new RuntimeException("connection reset")).when(bot).start();

        plugin.startBot(sender);

        ArgumentCaptor<String> message = ArgumentCaptor.forClass(String.class);
        Mockito.verify(sender).sendMessage(message.capture());
        assertTrue(message.getValue().contains("The bot could not start."));
        assertFalse(disabled());
    }

    @Test
    void testAnInvalidTokenAtStartupDisablesThePlugin() {
        Mockito.doThrow(Mockito.mock(InvalidTokenException.class)).when(bot).start();

        plugin.startBot(null);

        assertTrue(disabled());
    }

    @Test
    void testAnotherFailureAtStartupKeepsThePluginEnabled() {
        Mockito.doThrow(new RuntimeException("connection reset")).when(bot).start();

        plugin.startBot(null);

        assertFalse(disabled());
    }
}
