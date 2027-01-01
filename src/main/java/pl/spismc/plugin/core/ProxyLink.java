package pl.spismc.plugin.core;

import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Rozmowa serwera z pluginem na proxy.
 *
 * <p>Odpowiedzi muszą być podpisane kluczem proxy. Serwer dostaje go sam, ale tylko przez połączenie
 * administratora: zwykły gracz nie może więc podłożyć swojego klucza, a administrator i tak może wszystko.
 */
public final class ProxyLink {
    private static final long FORGET = 60_000;
    private static final String NOTE = "# Ten plik tworzy plugin SpisMC. Dzięki niemu serwer wie, że nagrody zleca Twoje proxy, a nie gracz,\n"
            + "# który się pod nie podszywa. Nie zmieniaj go i nikomu nie pokazuj. Gdy zniknie, wejdź przez proxy jako operator.\n";

    private static final class Ask {
        final UUID player;
        final String type;
        final String request;
        final boolean admin;
        final long at = System.currentTimeMillis();

        Ask(UUID player, String type, String request, boolean admin) {
            this.player = player;
            this.type = type;
            this.request = request;
            this.admin = admin;
        }
    }

    /** Odpowiedź proxy. trusted = false: podpis się nie zgadza i nic poza request nie jest ustawione. */
    public static final class Reply {
        public final boolean trusted;
        public final String type;
        public final String request;
        /** Wynik claim albo null, gdy się nie udało. */
        public Answer answer;
        /** Wynik link albo null, gdy się nie udało. */
        public LinkCode link;
        public PlayerInfo player;
        /** Wynik przeładowania ustawień na proxy. */
        public String error = "";
        public long took;

        private Reply(boolean trusted, String type, String request) {
            this.trusted = trusted;
            this.type = type;
            this.request = request;
        }
    }

    private final Path file;
    private final Log log;
    private final Map<String, Ask> asks = new HashMap<>();
    private String key;
    private volatile Settings settings;
    private volatile long settingsAt;

    public ProxyLink(Path dir, Log log) throws IOException {
        this.file = dir.resolve("klucz-proxy.txt");
        this.log = log;
        if (Files.exists(file)) {
            for (String line : new String(Files.readAllBytes(file), StandardCharsets.UTF_8).split("\\R")) {
                if (!line.trim().isEmpty() && !line.startsWith("#")) {
                    key = line.trim();
                }
            }
        }
    }

    public synchronized boolean paired() {
        return key != null;
    }

    /** Ostatnie ustawienia z proxy albo null. */
    public Settings settings() {
        return settings;
    }

    public boolean settingsOld() {
        return settings == null || System.currentTimeMillis() - settingsAt > 60_000;
    }

    public byte[] claim(UUID player, String request, boolean admin) {
        return ask(player, "claim", request, admin);
    }

    /** Prosi o kod do logowania na stronie. */
    public byte[] link(UUID player, String request, boolean admin) {
        return ask(player, "link", request, admin);
    }

    public byte[] player(UUID player, boolean admin) {
        return ask(player, "player", "", admin);
    }

    /** Prosi o ustawienia. */
    public byte[] hello(UUID player, boolean admin) {
        return ask(player, "hello", "", admin);
    }

    /** Każe proxy wczytać plik od nowa. Tylko dla administratora. */
    public byte[] reload(UUID player) {
        return ask(player, "reload", "", true);
    }

    private synchronized byte[] ask(UUID player, String type, String request, boolean admin) {
        long now = System.currentTimeMillis();
        asks.values().removeIf(a -> now - a.at > FORGET);
        String id = UUID.randomUUID().toString();
        asks.put(id, new Ask(player, type, request, admin));
        JsonObject o = Wire.message(type, id);
        o.addProperty("request", request);
        o.addProperty("pair", admin);
        return Wire.ask(o);
    }

    /** Sprawdza odpowiedź. Zwraca null, gdy nikt o nią nie prosił. */
    public synchronized Reply read(byte[] raw, UUID player) {
        JsonObject o = Wire.readReply(raw);
        Ask ask = o == null ? null : asks.get(Wire.text(o, "id"));
        if (ask == null || !ask.player.equals(player) || !ask.type.equals(Wire.text(o, "type"))) {
            return null;
        }
        String offered = ask.admin ? Wire.text(o, "key") : "";
        String expected = offered.length() >= 32 ? offered : key;
        if (expected == null || !Wire.isSigned(raw, expected)) {
            log.warn("Odpowiedź proxy ma zły podpis. Wejdź na ten serwer jako operator, a klucz ustawi się sam.");
            asks.remove(Wire.text(o, "id"));
            return new Reply(false, ask.type, ask.request);
        }
        asks.remove(Wire.text(o, "id"));
        try {
            if (!expected.equals(key)) {
                Token.saveSecret(file, NOTE + expected + "\n");
                key = expected;
                log.info("Połączono z pluginem na proxy.");
            }
            Reply r = new Reply(true, ask.type, ask.request);
            if (o.has("settings")) {
                settings = Settings.of(o.getAsJsonObject("settings"));
                settingsAt = System.currentTimeMillis();
            }
            if (o.has("answer")) {
                r.answer = Wire.answer(o.getAsJsonObject("answer"));
            }
            if (o.has("link")) {
                r.link = Wire.link(o.getAsJsonObject("link"));
            }
            if (o.has("player")) {
                r.player = Wire.player(o.getAsJsonObject("player"));
            }
            r.error = Wire.text(o, "error");
            r.took = o.has("took") ? o.get("took").getAsLong() : 0;
            return r;
        } catch (IOException | RuntimeException e) {
            log.warn("Nie udało się odczytać odpowiedzi proxy. Na proxy i na serwerze musi być ta sama wersja pluginu (" + e + ")");
            return new Reply(false, ask.type, ask.request);
        }
    }
}
