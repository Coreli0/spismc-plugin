package pl.spismc.plugin.core;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** Rozmowa z udawanym API. */
class CoreTest {
    @TempDir
    Path dir;

    private HttpServer http;
    private Core core;
    private volatile int code = 200;
    private volatile String reply = "{}";
    private final List<String> asked = Collections.synchronizedList(new ArrayList<>());
    private final List<String> logs = Collections.synchronizedList(new ArrayList<>());

    @BeforeEach
    void start() throws IOException {
        http = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        http.createContext("/", x -> {
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            try (InputStream in = x.getRequestBody()) {
                for (int b; (b = in.read()) >= 0; ) {
                    body.write(b);
                }
            }
            asked.add(x.getRequestMethod() + " " + x.getRequestURI() + " " + x.getRequestHeaders().getFirst("Authorization") + " " + body.toString("UTF-8"));
            byte[] raw = reply.getBytes("UTF-8");
            x.getResponseHeaders().set("Location", "/gdzies-indziej");
            x.sendResponseHeaders(code, raw.length);
            x.getResponseBody().write(raw);
            x.close();
        });
        http.start();
    }

    @AfterEach
    void stop() {
        core.close();
        http.stop(0);
    }

    private Core core(boolean proxy, String more) throws IOException {
        Files.write(dir.resolve("config.yml"), ("dev: http://127.0.0.1:" + http.getAddress().getPort() + "/api\n" + more).getBytes("UTF-8"));
        core = new Core(dir, new Log() {
            @Override
            public void info(String text) {
                logs.add(text);
            }

            @Override
            public void warn(String text) {
                logs.add(text);
            }
        }, "test", proxy);
        core.load();
        return core;
    }

    private String token() throws IOException {
        return new String(Files.readAllBytes(dir.resolve("token.txt")));
    }

    @Test
    void firstUseCreatesToken() throws IOException {
        code = 401;
        reply = "{\"error\":\"nie znamy\",\"code\":\"unknown_token\",\"nowe\":1}";
        core(false, "debug: true");
        assertFalse(Files.exists(dir.resolve("token.txt")));
        assertNull(core.proof(0));
        assertEquals(Answer.Result.UNKNOWN_TOKEN, core.claim("Kubson", "", "r1").result);
        String token = token();
        assertTrue(asked.stream().anyMatch(a -> a.equals("POST /api/plugin/v1/claim Bearer " + token + " {\"nick\":\"Kubson\",\"scope\":\"\",\"request\":\"r1\"}")), asked.toString());
        assertTrue(logs.stream().noneMatch(l -> l.contains(token)), "token w logach");
        assertEquals(core.proof(0), new Token(token).proof(System.currentTimeMillis() / 1000));
        assertNull(core.proof(25565));
    }

    @Test
    void results() throws IOException {
        core(false, "");
        long now = System.currentTimeMillis() / 1000;
        reply = "{\"result\":\"redeemed\",\"votedAt\":" + (now - 100) + ",\"next\":" + (now + 86300) + "}";
        Answer a = core.claim("Kubson", "", "r");
        assertEquals(Answer.Result.REDEEMED, a.result);
        assertEquals(now - 100, a.votedAt);
        reply = "{\"result\":\"already\",\"votedAt\":" + (now - 100) + ",\"next\":" + (now + 86300) + "}";
        a = core.claim("Kubson", "", "r");
        assertEquals(Answer.Result.ALREADY, a.result);
        assertTrue(Math.abs(a.left - 86300) < 5, "" + a.left);
        reply = "{\"result\":\"not_voted\",\"voteUrl\":\"https://spismc.pl/serwer/12\"}";
        assertEquals("https://spismc.pl/serwer/12", core.claim("Kubson", "", "r").voteUrl);
        reply = "{\"result\":\"not_voted\",\"voteUrl\":\"javascript:alert('x')\"}";
        assertEquals("https://spismc.pl", core.claim("Kubson", "", "r").voteUrl);
    }

    @Test
    void failuresAreErrors() throws IOException {
        core(false, "");
        for (Object[] x : new Object[][]{{200, "{\"result\":\"cos_nowego\"}"}, {200, "<html>"}, {200, "[]"}, {502, "<html>"}, {503, "{\"error\":\"baza\"}"}, {401, "{}"}, {302, ""}}) {
            code = (int) x[0];
            reply = (String) x[1];
            assertEquals(Answer.Result.ERROR, core.claim("Kubson", "", "r").result, x[0] + " " + x[1]);
        }
        assertTrue(asked.stream().noneMatch(a -> a.contains("gdzies-indziej")), "token poszedł za przekierowaniem");
    }

    @Test
    void ordinaryPingShowsProofOnlyWhenAsked() throws IOException {
        code = 401;
        reply = "{\"code\":\"unknown_token\"}";
        core(false, "");
        core.claim("Kubson", "", "r");
        assertNull(core.proof(25565));
        core.pingWithoutPort(); // stary Spigot
        assertNotNull(core.proof(-1));
        code = 200;
        reply = "{\"result\":\"not_voted\",\"voteUrl\":\"\"}";
        core.claim("Kubson", "", "r");
        assertNull(core.proof(-1), "po dodaniu na stronie MOTD wraca do normy");
        core.verify();
        assertNotNull(core.proof(-1));
    }

    @Test
    void unknownTokenPausesPlayerLookups() throws IOException {
        Token.create(dir);
        code = 401;
        reply = "{\"code\":\"unknown_token\"}";
        core(false, "");
        for (int i = 0; i < 50; i++) {
            assertNull(core.player("Kubson"));
        }
        assertEquals(1, asked.stream().filter(a -> a.contains("/players/")).count());
        // nagrody nie czekają, a po przeładowaniu pytamy od razu
        assertEquals(Answer.Result.UNKNOWN_TOKEN, core.claim("Kubson", "", "r").result);
        code = 200;
        reply = "{\"votes\":3,\"votedAt\":null,\"next\":null}";
        assertNull(core.player("Kubson"));
        core.load();
        assertEquals(3, core.player("Kubson").votes);
    }

    @Test
    void backendBehindProxyHasNoToken() throws IOException {
        Token.create(dir);
        core(false, "proxy_mode: true");
        assertNull(core.proof(0));
    }

    @Test
    void proxyAnswersForServer() throws Exception {
        core(true, "one_reward_on_proxy: false");
        long now = System.currentTimeMillis() / 1000;
        reply = "{\"result\":\"already\",\"votedAt\":" + now + ",\"next\":" + (now + 500) + "}";
        BlockingQueue<byte[]> got = new LinkedBlockingQueue<>();
        core.answer(Wire.askClaim("abc"), "Kubson", "survival", got::add);
        Wire w = Wire.read(got.poll(5, TimeUnit.SECONDS));
        assertEquals("abc", w.request);
        assertEquals(Answer.Result.ALREADY, w.answer.result);
        assertTrue(asked.toString().contains("\"scope\":\"survival\""), asked.toString());

        reply = "{\"votes\":5,\"votedAt\":" + now + ",\"next\":" + (now + 500) + "}";
        core.answer(Wire.askPlayer(""), "Kubson", "survival", got::add);
        w = Wire.read(got.poll(5, TimeUnit.SECONDS));
        assertEquals(5, w.player.votes);
        assertTrue(Math.abs(w.player.next - now - 500) < 5);
    }

    @Test
    void damagedMessagesAreIgnored() throws Exception {
        core(true, "");
        for (byte[] raw : new byte[][]{{}, {1}, {9, 1, 0, 0, 0}, {1, 1, 0, 5, 'a'}, {1, 1, 0, 0, 1, 99}}) {
            assertNull(Wire.read(raw));
            core.answer(raw, "Kubson", "survival", x -> fail());
        }
    }

    @Test
    void brokenConfigKeepsTheOldOne() throws IOException {
        core(false, "rewards: [say a]");
        Files.write(dir.resolve("config.yml"), "rewards: [".getBytes());
        assertThrows(IOException.class, () -> core.load());
        assertEquals(Collections.singletonList("say a"), core.config().rewards);
    }
}
