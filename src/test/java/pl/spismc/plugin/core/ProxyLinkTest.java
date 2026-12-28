package pl.spismc.plugin.core;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Collections;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ProxyLinkTest {
    private static final String KEY = "prawdziwy-klucz-proxy-0123456789abcdef";
    private static final String FAKE = "podrobiony-klucz-gracza-0123456789abcd";
    private final UUID admin = UUID.randomUUID();
    private final UUID player = UUID.randomUUID();

    @TempDir
    Path dir;
    private ProxyLink link;

    @BeforeEach
    void start() throws IOException {
        link = link();
    }

    private ProxyLink link() throws IOException {
        return new ProxyLink(dir, new Log() {
            @Override
            public void info(String text) {
            }

            @Override
            public void warn(String text) {
            }
        });
    }

    /** Odpowiedź z komendą, podpisana podanym kluczem. */
    private static byte[] reply(byte[] ask, String key, boolean offerKey, String command) {
        JsonObject a = Wire.readAsk(ask);
        JsonObject o = Wire.message(Wire.text(a, "type"), Wire.text(a, "id"));
        if (offerKey) {
            o.addProperty("key", key);
        }
        o.add("answer", Wire.json(new Answer(Answer.Result.REDEEMED, 5, 6, "https://spismc.pl/serwer/1")));
        o.add("settings", new Settings(Collections.singletonMap("prefix", "P"), Collections.singletonList(command), true, false).json());
        return Wire.signed(o, key);
    }

    private void pair() {
        assertTrue(link.read(reply(link.hello(admin, true), KEY, true, "say ok"), admin).trusted);
    }

    @Test
    void adminBringsTheKeyAndItStays() throws IOException {
        assertFalse(link.paired());
        pair();
        assertTrue(link.paired());
        assertEquals("P", link.settings().message("prefix"));
        link = link(); // restart
        assertTrue(new String(java.nio.file.Files.readAllBytes(dir.resolve("klucz-proxy.txt")), "UTF-8").startsWith("# Ten plik"));
        ProxyLink.Reply r = link.read(reply(link.claim(player, "r1", false), KEY, false, "say 2"), player);
        assertTrue(r.trusted);
        assertEquals("r1", r.request);
        assertEquals(Answer.Result.REDEEMED, r.answer.result);
        assertEquals(Collections.singletonList("say 2"), link.settings().rewards);
    }

    @Test
    void playerCannotPretendToBeProxy() {
        // przed połączeniem: gracz podaje własny klucz
        ProxyLink.Reply r = link.read(reply(link.claim(player, "r1", false), FAKE, true, "op Haker"), player);
        assertFalse(r.trusted);
        assertNull(r.answer);
        assertFalse(link.paired());
        assertNull(link.settings());
        // i po nim
        pair();
        assertFalse(link.read(reply(link.claim(player, "r1", false), FAKE, true, "op Haker"), player).trusted);
        assertEquals(Collections.singletonList("say ok"), link.settings().rewards);
    }

    @Test
    void replyWorksOnceAndOnlyForItsPlayer() {
        pair();
        byte[] reply = reply(link.claim(player, "r1", false), KEY, false, "say x");
        assertNull(link.read(reply, admin));
        assertTrue(link.read(reply, player).trusted);
        assertNull(link.read(reply, player), "powtórzona odpowiedź");
    }

    @Test
    void changedReplyIsRefused() {
        pair();
        byte[] reply = reply(link.claim(player, "r1", false), KEY, false, "say x");
        String text = new String(reply, java.nio.charset.StandardCharsets.ISO_8859_1).replace("say x", "op ja");
        assertFalse(link.read(text.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1), player).trusted);
        assertNull(link.read(new byte[]{1, 2, 3}, player));
        assertNull(link.read(new byte[100], player));
    }

    @Test
    void newProxyKeyNeedsAdminAgain() {
        pair();
        String fresh = "nowy-klucz-po-reinstalacji-0123456789ab";
        assertFalse(link.read(reply(link.claim(player, "r", false), fresh, false, "say x"), player).trusted);
        assertTrue(link.read(reply(link.claim(admin, "r", true), fresh, true, "say x"), admin).trusted);
        assertTrue(link.read(reply(link.claim(player, "r", false), fresh, false, "say x"), player).trusted);
    }
}
