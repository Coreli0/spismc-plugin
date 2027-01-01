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
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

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
        assertEquals(Answer.Result.UNKNOWN_TOKEN, core.claim("Kubson", "", "r1").result);
        String token = token();
        assertTrue(asked.stream().anyMatch(a -> a.equals("POST /api/plugin/v1/claim Bearer " + token + " {\"nick\":\"Kubson\",\"scope\":\"\",\"request\":\"r1\"}")), asked.toString());
        assertTrue(logs.stream().noneMatch(l -> l.contains(token)), "token w logach");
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
    void linkCode() throws IOException {
        UUID who = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");
        core(false, "debug: true");
        reply = "{\"result\":\"code\",\"code\":\"ABCD-EFGH\",\"expires\":1,\"url\":\"https://spismc.pl/logowanie#kod=ABCDEFGH\"}";
        LinkCode c = core.link(who, "Notch", true);
        assertEquals(LinkCode.Result.CODE, c.result);
        assertEquals("ABCD-EFGH", c.code);
        assertEquals("https://spismc.pl/logowanie#kod=ABCDEFGH", c.url);
        assertTrue(asked.stream().anyMatch(a -> a.equals("POST /api/plugin/v1/link Bearer " + tokenText() + " {\"uuid\":\"" + who + "\",\"nick\":\"Notch\",\"premium\":true}")), asked.toString());
        assertTrue(logs.stream().anyMatch(l -> l.contains("/plugin/v1/link")), logs.toString());
        assertTrue(logs.stream().filter(l -> !l.contains("/plugin/v1/info")).noneMatch(l -> l.contains("EFGH")), logs.toString()); // udawane API odpowiada na /info tym samym
        reply = "{\"result\":\"code\",\"code\":\"<click>\",\"url\":\"\"}";
        assertEquals(LinkCode.Result.ERROR, core.link(who, "Notch", true).result);
        for (LinkCode.Result r : new LinkCode.Result[]{LinkCode.Result.NOT_PREMIUM, LinkCode.Result.BEDROCK, LinkCode.Result.BAD_PLAYER, LinkCode.Result.NOT_APPROVED}) {
            reply = "{\"result\":\"" + r.name().toLowerCase() + "\"}";
            assertEquals(r, core.link(who, "Notch", true).result);
        }
        code = 404;
        reply = "{\"error\":\"nie ma\"}";
        assertEquals(LinkCode.Result.ERROR, core.link(who, "Notch", true).result);
        code = 401;
        reply = "{\"code\":\"unknown_token\"}";
        assertEquals(LinkCode.Result.UNKNOWN_TOKEN, core.link(who, "Notch", true).result);
    }

    private String tokenText() {
        try {
            return token();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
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

    private long verifies() {
        return asked.stream().filter(a -> a.contains("/verify")).count();
    }

    private void until(BooleanSupplier done) throws InterruptedException {
        for (int i = 0; i < 100 && !done.getAsBoolean(); i++) {
            Thread.sleep(50);
        }
        assertTrue(done.getAsBoolean(), asked.toString());
    }

    @Test
    void sendsBackPortsFromSitePings() throws Exception {
        Token.create(dir);
        reply = "{\"result\":\"waiting\"}";
        core(false, "");
        core.ping(40000); // zwykły ping przed znakiem startu
        core.ping(0);
        core.ping(40211);
        core.ping(-1);
        core.ping(40211);
        core.ping(1873);
        until(() -> verifies() == 1);
        assertTrue(asked.toString().contains("POST /api/plugin/v1/verify Bearer " + token() + " {\"ports\":[40211,1873]}"), asked.toString());
        reply = "{\"result\":\"ok\"}";
        core.ping(2000);
        until(() -> verifies() == 2);
        until(() -> logs.toString().contains("potwierdziła"));
        core.ping(2001); // próba już skończona
        Thread.sleep(600);
        assertEquals(2, verifies());
    }

    @Test
    void strangersCannotFloodTheSite() throws Exception {
        Token.create(dir);
        reply = "{\"result\":\"waiting\"}";
        core(false, "");
        core.ping(0);
        for (int port = 1000; port < 1100; port++) {
            core.ping(port);
        }
        until(() -> verifies() == 1);
        Thread.sleep(600);
        assertEquals(1, verifies());
        assertTrue(asked.toString().contains("[1000,1001,1002,1003,1004,1005,1006,1007]"), asked.toString());
    }

    @Test
    void noTokenNoAnswer() throws Exception {
        core(false, "");
        core.ping(0);
        core.ping(5000);
        Thread.sleep(500);
        assertEquals(0, verifies());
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
    void backendBehindProxyHasNoToken() throws Exception {
        Token.create(dir);
        core(false, "proxy_mode: true");
        core.ping(0);
        core.ping(5000);
        Thread.sleep(500);
        assertTrue(asked.isEmpty(), asked.toString());
    }

    @Test
    void proxyAnswersForServer() throws Exception {
        core(true, "one_reward_on_proxy: false\nrewards: [say hej]\nserver_rewards: {survival: [say surv]}");
        Path server = Files.createDirectories(dir.resolve("serwer"));
        ProxyLink link = new ProxyLink(server, core.log);
        UUID who = UUID.randomUUID();
        long now = System.currentTimeMillis() / 1000;
        reply = "{\"result\":\"already\",\"votedAt\":" + now + ",\"next\":" + (now + 500) + "}";
        BlockingQueue<byte[]> got = new LinkedBlockingQueue<>();

        core.answer(link.claim(who, "abc", true), who, "Kubson", true, "survival", got::add);
        ProxyLink.Reply r = link.read(got.poll(5, TimeUnit.SECONDS), who);
        assertEquals("abc", r.request);
        assertEquals(Answer.Result.ALREADY, r.answer.result);
        assertEquals(Collections.singletonList("say surv"), link.settings().rewards);
        assertTrue(asked.toString().contains("\"scope\":\"survival\""), asked.toString());

        reply = "{\"votes\":5,\"votedAt\":" + now + ",\"next\":" + (now + 500) + "}";
        core.answer(link.player(who, false), who, "Kubson", true, "survival", got::add);
        r = link.read(got.poll(5, TimeUnit.SECONDS), who);
        assertEquals(5, r.player.votes);
        assertTrue(Math.abs(r.player.next - now - 500) < 5);

        reply = "{\"result\":\"code\",\"code\":\"ABCD-EFGH\",\"url\":\"https://spismc.pl/logowanie#kod=ABCDEFGH\"}";
        core.answer(link.link(who, "xyz", false), who, "Kubson", true, "survival", got::add);
        r = link.read(got.poll(5, TimeUnit.SECONDS), who);
        assertEquals("xyz", r.request);
        assertEquals("ABCD-EFGH", r.link.code);
        assertTrue(asked.toString().contains("{\"uuid\":\"" + who + "\",\"nick\":\"Kubson\",\"premium\":true}"), asked.toString());

        int before = asked.size();
        core.answer(link.link(who, "xyz", false), who, "Kubson", false, "survival", got::add);
        assertEquals(LinkCode.Result.NOT_PREMIUM, link.read(got.poll(5, TimeUnit.SECONDS), who).link.result);
        assertEquals(before, asked.size(), "bez premium nie pytamy strony");

        Files.write(dir.resolve("config.yml"), "rewards: [say nowe]".getBytes());
        core.answer(link.reload(who), who, "Kubson", true, "survival", got::add);
        r = link.read(got.poll(5, TimeUnit.SECONDS), who);
        assertEquals("", r.error);
        assertEquals(Collections.singletonList("say nowe"), link.settings().rewards);
    }

    @Test
    void damagedMessagesAreIgnored() throws Exception {
        core(true, "");
        for (String raw : new String[]{"", "{", "[]", "{\"v\":1,\"type\":\"claim\"}", "{\"v\":2}", "\u0000\u0001"}) {
            core.answer(raw.getBytes(), UUID.randomUUID(), "Kubson", true, "survival", x -> fail());
        }
    }

    @Test
    void brokenConfigKeepsTheOldOne() throws IOException {
        core(false, "rewards: [say a]");
        Files.write(dir.resolve("config.yml"), "rewards: [".getBytes());
        assertThrows(IOException.class, () -> core.load());
        assertEquals(Collections.singletonList("say a"), core.config().settings.rewards);
    }
}
