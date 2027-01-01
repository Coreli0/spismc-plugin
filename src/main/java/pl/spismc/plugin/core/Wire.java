package pl.spismc.plugin.core;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;

/**
 * Wiadomości między pluginem na serwerze a pluginem na proxy.
 *
 * <p>Prośba serwera to JSON. Odpowiedź proxy niesie komendy dla konsoli, więc ma z przodu podpis:
 * bez niego gracz ze zmienionym klientem mógłby udawać proxy.
 */
public final class Wire {
    public static final String CHANNEL = "spismc:main";
    static final int MAX_SIZE = 30_000; // gra przyjmuje do 32 KB
    private static final int VERSION = 2;
    private static final int SIGNATURE = 32;

    private Wire() {
    }

    static JsonObject message(String type, String id) {
        JsonObject o = new JsonObject();
        o.addProperty("v", VERSION);
        o.addProperty("type", type);
        o.addProperty("id", id);
        return o;
    }

    static byte[] ask(JsonObject o) {
        return o.toString().getBytes(StandardCharsets.UTF_8);
    }

    static byte[] signed(JsonObject o, String key) {
        byte[] body = ask(o);
        byte[] out = Arrays.copyOf(sign(body, key), SIGNATURE + body.length);
        System.arraycopy(body, 0, out, SIGNATURE, body.length);
        return out;
    }

    /** Treść prośby albo null, gdy jest uszkodzona lub z innej wersji pluginu. */
    static JsonObject readAsk(byte[] raw) {
        return parse(raw);
    }

    /** Treść odpowiedzi. Nie wolno jej ufać, dopóki isSigned nie zwróci true. */
    static JsonObject readReply(byte[] raw) {
        return raw.length <= SIGNATURE ? null : parse(Arrays.copyOfRange(raw, SIGNATURE, raw.length));
    }

    static boolean isSigned(byte[] raw, String key) {
        return raw.length > SIGNATURE && MessageDigest.isEqual(Arrays.copyOf(raw, SIGNATURE), sign(Arrays.copyOfRange(raw, SIGNATURE, raw.length), key));
    }

    private static JsonObject parse(byte[] raw) {
        try {
            JsonObject o = JsonParser.parseString(new String(raw, StandardCharsets.UTF_8)).getAsJsonObject();
            return o.get("v").getAsInt() == VERSION && !text(o, "type").isEmpty() ? o : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    static String text(JsonObject o, String key) {
        return o.has(key) && o.get(key).isJsonPrimitive() ? o.get(key).getAsString() : "";
    }

    static byte[] sign(byte[] body, String key) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return mac.doFinal(body);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e); // każda Java ma HmacSHA256
        }
    }

    // --- części wiadomości ---

    static JsonObject json(Answer a) {
        JsonObject o = new JsonObject();
        o.addProperty("result", a.result.name());
        o.addProperty("votedAt", a.votedAt);
        o.addProperty("left", a.left);
        o.addProperty("voteUrl", a.voteUrl);
        return o;
    }

    static Answer answer(JsonObject o) {
        return new Answer(Answer.Result.valueOf(text(o, "result")), o.get("votedAt").getAsLong(), o.get("left").getAsLong(), text(o, "voteUrl"));
    }

    static JsonObject json(LinkCode c) {
        JsonObject o = new JsonObject();
        o.addProperty("result", c.result.name());
        o.addProperty("code", c.code);
        o.addProperty("url", c.url);
        return o;
    }

    static LinkCode link(JsonObject o) {
        return new LinkCode(LinkCode.Result.valueOf(text(o, "result")), text(o, "code"), text(o, "url"));
    }

    /** Różnica zamiast godziny, bo zegary obu maszyn mogą się różnić. */
    static JsonObject json(PlayerInfo p) {
        JsonObject o = new JsonObject();
        o.addProperty("votes", p.votes);
        o.addProperty("left", p.next == 0 ? 0 : Math.max(0, p.next - System.currentTimeMillis() / 1000));
        return o;
    }

    static PlayerInfo player(JsonObject o) {
        long left = o.get("left").getAsLong();
        return new PlayerInfo(o.get("votes").getAsInt(), left == 0 ? 0 : System.currentTimeMillis() / 1000 + left);
    }
}
