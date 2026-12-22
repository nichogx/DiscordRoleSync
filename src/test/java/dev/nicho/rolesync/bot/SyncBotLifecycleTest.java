package dev.nicho.rolesync.bot;

import com.sun.net.httpserver.HttpServer;
import dev.nicho.rolesync.RoleSync;
import dev.nicho.rolesync.db.DatabaseHandler;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.events.session.ReadyEvent;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SyncBotLifecycleTest {

    private static final String SERVER = "100000000000000001";

    private final List<LogRecord> errors = Collections.synchronizedList(new ArrayList<>());
    private final List<JDA> built = Collections.synchronizedList(new ArrayList<>());
    private RoleSync plugin;

    @BeforeEach
    void setUp() {
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                if (record.getLevel().intValue() >= Level.SEVERE.intValue()) errors.add(record);
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });

        YamlConfiguration config = YamlConfiguration.loadConfiguration(new File("src/main/resources/config.yml"));
        config.set("bot.server", SERVER);
        config.set("botActivity.enable", false);

        plugin = Mockito.mock(RoleSync.class);
        Mockito.when(plugin.getConfig()).thenReturn(config);
        Mockito.when(plugin.getLanguage())
                .thenReturn(YamlConfiguration.loadConfiguration(new File("src/main/resources/language/en_US.yml")));
        Mockito.when(plugin.getLogger()).thenReturn(logger);
        Mockito.when(plugin.getDb()).thenReturn(Mockito.mock(DatabaseHandler.class));
    }

    /**
     * A bot whose logins take a while, like real ones, and that remembers every JDA it created.
     */
    private SyncBot slowLoginBot() {
        return new SyncBot(plugin) {
            @Override
            JDA buildJDA() {
                JDA jda = Mockito.mock(JDA.class, Mockito.RETURNS_DEEP_STUBS);
                try {
                    Thread.sleep(100);
                    Mockito.when(jda.awaitShutdown(Mockito.any(Duration.class))).thenReturn(true);
                } catch (InterruptedException e) {
                    throw new RuntimeException(e);
                }

                built.add(jda);
                return jda;
            }
        };
    }

    private static boolean wasShutDown(JDA jda) {
        return Mockito.mockingDetails(jda).getInvocations().stream()
                .anyMatch(i -> i.getMethod().getName().equals("shutdown"));
    }

    @Test
    void testStartingAgainShutsDownTheRunningBot() {
        SyncBot bot = slowLoginBot();
        bot.start();
        bot.start();

        assertEquals(2, built.size());
        assertTrue(wasShutDown(built.get(0)));
        assertFalse(wasShutDown(built.get(1)));
        assertSame(built.get(1), bot.getJDA());
    }

    @Test
    void testOverlappingRestartsLeaveOneBotRunning() throws InterruptedException {
        SyncBot bot = slowLoginBot();
        bot.start();

        CountDownLatch go = new CountDownLatch(1);
        Runnable restart = () -> {
            try {
                go.await();
            } catch (InterruptedException e) {
                throw new RuntimeException(e);
            }
            bot.start();
        };
        Thread first = new Thread(restart);
        Thread second = new Thread(restart);
        first.start();
        second.start();
        go.countDown();
        first.join();
        second.join();

        assertEquals(3, built.size());
        List<JDA> running = built.stream().filter(jda -> !wasShutDown(jda)).toList();
        assertEquals(1, running.size());
        assertSame(bot.getJDA(), running.get(0));
    }

    @Test
    void testReadyLooksUpTheServerOnTheBotThatIsReady() {
        SyncBot bot = slowLoginBot();
        bot.start();
        // The newest bot is still loading and doesn't know any servers yet
        Mockito.when(bot.getJDA().getGuildById(SERVER)).thenReturn(null);

        JDA ready = Mockito.mock(JDA.class, Mockito.RETURNS_DEEP_STUBS);
        Guild guild = Mockito.mock(Guild.class, Mockito.RETURNS_DEEP_STUBS);
        Mockito.when(guild.getId()).thenReturn(SERVER);
        Mockito.when(ready.getGuildById(SERVER)).thenReturn(guild);
        Mockito.when(ready.getGuilds()).thenReturn(List.of(guild));
        ReadyEvent event = Mockito.mock(ReadyEvent.class);
        Mockito.when(event.getJDA()).thenReturn(ready);

        bot.onReady(event);

        assertTrue(errors.isEmpty(), () -> errors.get(0).getMessage());
    }

    @Test
    void testFailedRestartDoesNotKeepTheShutDownBot() {
        boolean[] fail = {false};
        SyncBot bot = new SyncBot(plugin) {
            @Override
            JDA buildJDA() {
                if (fail[0]) throw new IllegalStateException("network down");

                JDA jda = Mockito.mock(JDA.class, Mockito.RETURNS_DEEP_STUBS);
                try {
                    Mockito.when(jda.awaitShutdown(Mockito.any(Duration.class))).thenReturn(true);
                } catch (InterruptedException e) {
                    throw new RuntimeException(e);
                }
                built.add(jda);
                return jda;
            }
        };
        bot.start();
        fail[0] = true;

        assertThrows(IllegalStateException.class, bot::start);

        assertTrue(wasShutDown(built.get(0)));
        assertNull(bot.getJDA());
        assertNull(bot.getDiscordUsername("1"));
        assertNull(bot.getDiscordDisplayName("1"));
    }

    @Test
    void testShutdownClosesOpenHttpConnections() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            exchange.sendResponseHeaders(200, 2);
            exchange.getResponseBody().write("ok".getBytes());
            exchange.close();
        });
        server.start();
        try {
            SyncBot bot = slowLoginBot();
            bot.start();
            OkHttpClient client = new OkHttpClient();
            Mockito.when(bot.getJDA().getHttpClient()).thenReturn(client);

            String url = "http://" + server.getAddress().getAddress().getHostAddress()
                    + ":" + server.getAddress().getPort() + "/";
            try (Response response = client.newCall(new Request.Builder().url(url).build()).execute()) {
                assertEquals("ok", response.body().string());
            }
            // Kept open so it can be reused
            assertEquals(1, client.connectionPool().connectionCount());

            bot.shutdown();

            assertEquals(0, client.connectionPool().connectionCount());
        } finally {
            server.stop(0);
        }
    }
}
