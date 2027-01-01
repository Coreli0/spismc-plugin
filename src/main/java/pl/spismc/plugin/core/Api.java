package pl.spismc.plugin.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.UUID;

/**
 * Klient API SpisMC. Używa tylko tego, co jest w każdej Javie od 8 w górę.
 * Wszystkie metody czekają na sieć, więc nie wolno ich wołać z głównego wątku.
 */
final class Api {
    private static final int MAX_BODY = 64 << 10;
    private static final String LINK = "/plugin/v1/link";

    private final String base;
    private final String token;
    private final String agent;
    private final Log debug; // null: wyłączone
    /** O ile sekund zegar strony wyprzedza nasz. */
    private volatile long clockOffset;

    Api(String base, String token, String version, Log debug) {
        this.base = base;
        this.token = token;
        this.agent = "SpisMC-Plugin/" + version;
        this.debug = debug;
    }

    /** API nie zna tokenu, bo serwera nie dodano jeszcze na stronie. */
    static final class UnknownToken extends IOException {
        UnknownToken() {
            super("strona nie zna jeszcze tego tokenu");
        }
    }

    private long now() {
        return System.currentTimeMillis() / 1000 + clockOffset;
    }

    /** Adres serwera, do którego należy token. */
    String server() throws IOException {
        JsonObject server = call("GET", "/plugin/v1/info", null).getAsJsonObject("server");
        return server == null ? "" : text(server, "address");
    }

    Answer claim(String nick, String scope, String request) throws IOException {
        JsonObject body = new JsonObject();
        body.addProperty("nick", nick);
        body.addProperty("scope", scope);
        body.addProperty("request", request);
        JsonObject o = call("POST", "/plugin/v1/claim", body.toString());
        String result = text(o, "result");
        Answer.Result kind;
        switch (result) {
            case "redeemed":
                kind = Answer.Result.REDEEMED;
                break;
            case "already":
                kind = Answer.Result.ALREADY;
                break;
            case "not_voted":
                kind = Answer.Result.NOT_VOTED;
                break;
            default:
                throw new IOException("nieznana odpowiedź: " + result);
        }
        return new Answer(kind, number(o, "votedAt"), number(o, "next") - now(), text(o, "voteUrl"));
    }

    /** Prosi o kod do logowania na stronie. Tylko dla gracza, którego sesję sprawdził Mojang. */
    LinkCode link(UUID player, String nick) throws IOException {
        JsonObject body = new JsonObject();
        body.addProperty("uuid", player.toString());
        body.addProperty("nick", nick);
        body.addProperty("premium", true);
        JsonObject o = call("POST", LINK, body.toString());
        String result = text(o, "result");
        switch (result) {
            case "code":
                return new LinkCode(LinkCode.Result.CODE, text(o, "code"), text(o, "url"));
            case "not_premium":
                return LinkCode.of(LinkCode.Result.NOT_PREMIUM);
            case "bedrock":
                return LinkCode.of(LinkCode.Result.BEDROCK);
            case "bad_player":
                return LinkCode.of(LinkCode.Result.BAD_PLAYER);
            case "not_approved":
                return LinkCode.of(LinkCode.Result.NOT_APPROVED);
            default:
                throw new IOException("nieznana odpowiedź: " + result);
        }
    }

    /** Odsyła stronie porty, które przyszły w jej pingach. Zwraca ok, waiting albo coś innego. */
    String verify(Collection<Integer> ports) throws IOException {
        JsonArray list = new JsonArray();
        ports.forEach(list::add);
        JsonObject body = new JsonObject();
        body.add("ports", list);
        return text(call("POST", "/plugin/v1/verify", body.toString()), "result");
    }

    /** Podaje stronie, jak gracz teraz wygląda. Gdy ma zapisane coś innego, pobierze nowe dane z Mojanga. */
    void refresh(UUID player, String nick, Look look) throws IOException {
        JsonObject body = new JsonObject();
        body.addProperty("uuid", player.toString());
        body.addProperty("nick", nick);
        body.addProperty("skin", look.skin);
        body.addProperty("cape", look.cape);
        call("POST", "/plugin/v1/refresh", body.toString());
    }

    PlayerInfo player(String nick) throws IOException {
        JsonObject o = call("GET", "/plugin/v1/players/" + nick, null);
        long next = number(o, "next");
        return new PlayerInfo((int) number(o, "votes"), next == 0 ? 0 : next - clockOffset);
    }

    private JsonObject call(String method, String path, String body) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(base + path).openConnection();
        try {
            c.setRequestMethod(method);
            c.setConnectTimeout(5_000);
            c.setReadTimeout(10_000);
            c.setUseCaches(false);
            c.setInstanceFollowRedirects(false); // token nie może polecieć pod inny adres
            c.setRequestProperty("Authorization", "Bearer " + token);
            c.setRequestProperty("Accept", "application/json");
            c.setRequestProperty("User-Agent", agent);
            if (body != null) {
                byte[] raw = body.getBytes(StandardCharsets.UTF_8);
                c.setDoOutput(true); // bez trybu strumieniowego: w nim Java zamienia odpowiedź 401 w błąd połączenia
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                try (OutputStream out = c.getOutputStream()) {
                    out.write(raw);
                }
            }
            int code = c.getResponseCode();
            String text = read(code < 400 ? c.getInputStream() : c.getErrorStream());
            if (c.getDate() > 0) {
                clockOffset = c.getDate() / 1000 - System.currentTimeMillis() / 1000;
            }
            if (debug != null) {
                debug.info("[debug] " + method + " " + path + (body == null ? "" : " " + body) + " -> " + code + " "
                        + (path.equals(LINK) && code == 200 ? "(ukryte, bo może tu być kod do logowania)" : text.trim()));
            }
            JsonObject json = parse(text);
            if (code == 401 && json != null && "unknown_token".equals(text(json, "code"))) {
                throw new UnknownToken();
            }
            if (code != 200 || json == null) {
                String error = json == null ? "" : text(json, "error");
                throw new IOException("API odpowiedziało kodem " + code + (error.isEmpty() ? "" : ": " + error));
            }
            return json;
        } catch (IOException e) {
            c.disconnect();
            throw e;
        }
    }

    private static String read(InputStream in) throws IOException {
        if (in == null) {
            return "";
        }
        try (InputStream stream = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            for (int n; (n = stream.read(buffer)) > 0; ) {
                out.write(buffer, 0, n);
                if (out.size() > MAX_BODY) {
                    throw new IOException("za długa odpowiedź API");
                }
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static JsonObject parse(String text) {
        try {
            return JsonParser.parseString(text).getAsJsonObject();
        } catch (JsonParseException | IllegalStateException e) {
            return null; // np. strona błędu z nginx albo Cloudflare
        }
    }

    private static String text(JsonObject o, String key) {
        return o.has(key) && o.get(key).isJsonPrimitive() ? o.get(key).getAsString() : "";
    }

    private static long number(JsonObject o, String key) {
        try {
            return o.has(key) && o.get(key).isJsonPrimitive() ? o.get(key).getAsLong() : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
