package pl.spismc.plugin.core;

import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Locale;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Wspólna część wszystkich silników: ustawienia, token i rozmowa z API.
 * Token ma tylko ten program, który gracze widzą z zewnątrz: proxy albo pojedynczy serwer.
 */
public final class Core {
    /** Taki sam nick przyjmuje strona. Kropka: gracze Bedrock przez Geyser. */
    private static final Pattern NICK = Pattern.compile("\\.?[A-Za-z0-9_]{3,16}");
    private static final long WAIT_FOR_SITE = TimeUnit.HOURS.toMillis(1);
    private static final int LOOKUPS_PER_MINUTE = 300; // reszta limitu API zostaje na nagrody

    public final Path dir;
    public final Log log;
    private final boolean proxy;
    private final String version;
    private final ThreadPoolExecutor network;
    private final ScheduledExecutorService timer;
    private final Verifier verifier = new Verifier(this);

    private volatile Config config;
    private volatile Api api;
    /** Klucz, którym proxy podpisuje odpowiedzi dla swoich serwerów. */
    private volatile String serverKey;

    private volatile long waitUntil;
    private volatile boolean linked;

    private long warnedAt;
    /** Do kiedy nie pytamy o graczy, bo strona nie zna tokenu. */
    private volatile long lookupsPausedUntil;
    private long lookupMinute;
    private int lookups;

    public Core(Path dir, Log log, String version, boolean proxy) {
        this.dir = dir;
        this.log = log;
        this.version = version;
        this.proxy = proxy;
        network = new ThreadPoolExecutor(4, 4, 30, TimeUnit.SECONDS, new LinkedBlockingQueue<>(2_000), threads("SpisMC-api"));
        network.allowCoreThreadTimeOut(true);
        ScheduledThreadPoolExecutor t = new ScheduledThreadPoolExecutor(1, threads("SpisMC-zegar"));
        t.setRemoveOnCancelPolicy(true);
        timer = t;
        timer.scheduleWithFixedDelay(this::checkLink, 60, 60, TimeUnit.SECONDS);
    }

    private static ThreadFactory threads(String name) {
        AtomicInteger n = new AtomicInteger();
        return job -> {
            Thread t = new Thread(job, name + "-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        };
    }

    // --- start, przeładowanie, koniec ---

    public Config config() {
        return config;
    }

    /** Wczytuje ustawienia i token. Przy błędzie zostają poprzednie ustawienia. */
    public synchronized void load() throws IOException {
        try {
            if (Config.refreshMessages(dir)) {
                log.info("Nowe domyślne teksty są w config.yml. Twoje własne teksty zostały bez zmian.");
            }
        } catch (IOException e) {
            log.warn("Nie udało się wpisać nowych tekstów do config.yml, zostają poprzednie: " + e.getMessage());
        }
        Config fresh = Config.load(dir, proxy);
        Token saved = fresh.behindProxy ? null : Token.read(dir);
        if (proxy) {
            if (saved == null) {
                saved = createToken();
            }
            serverKey = saved.serverKey();
            Files.deleteIfExists(dir.resolve("klucz-serwerow.txt")); // plik z wersji 1.1, dziś klucz wynika z tokenu
        }
        config = fresh;
        use(saved);
        if (!fresh.behindProxy && !fresh.isLive()) {
            log.warn("dev jest włączone: plugin łączy się z " + fresh.api + ", a nie z api.spismc.pl.");
        }
    }

    private void use(Token t) {
        linked = false;
        lookupsPausedUntil = 0;
        waitUntil = System.currentTimeMillis() + WAIT_FOR_SITE;
        api = t == null ? null : new Api(config.api, t.value, version, config.debug ? log : null);
        if (t != null) {
            submit(this::checkLink);
        }
    }

    public void close() {
        timer.shutdownNow();
        network.shutdownNow();
    }

    /** Uruchamia zadanie poza głównym wątkiem. Zwraca false, gdy kolejka jest pełna. */
    public boolean submit(Runnable job) {
        try {
            network.execute(() -> {
                try {
                    job.run();
                } catch (RuntimeException e) {
                    log.warn("Nieoczekiwany błąd: " + e);
                }
            });
            return true;
        } catch (RejectedExecutionException e) {
            return false;
        }
    }

    public void later(Runnable job, long seconds) {
        laterMillis(job, seconds * 1000);
    }

    void laterMillis(Runnable job, long millis) {
        try {
            timer.schedule(job, millis, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException ignored) {
            // plugin właśnie się wyłącza
        }
    }

    // --- token i weryfikacja adresu ---

    public Path tokenFile() {
        return dir.resolve(Token.FILE);
    }

    /** Tworzy token, jeśli jeszcze go nie ma. */
    private synchronized Api ready() throws IOException {
        if (api == null) {
            Token saved = Token.read(dir);
            if (saved == null) {
                saved = createToken();
            }
            use(saved);
        }
        return api;
    }

    private Token createToken() throws IOException {
        Token t = Token.create(dir);
        log.info("Utworzono token w pliku " + tokenFile().toAbsolutePath() + ". Wklej go w panelu na spismc.pl, gdy dodajesz serwer. Nikomu go nie pokazuj.");
        return t;
    }

    /** Tworzy token, jeśli go nie ma, i zwraca zdanie dla administratora. */
    public String token() throws IOException {
        ready();
        return "Token jest w pliku " + tokenFile().toString().replace('\\', '/') + ". Wklej go na spismc.pl, gdy dodajesz serwer.";
    }

    /**
     * Ktoś zapytał o status serwera.
     *
     * @param port port wpisany w powitaniu. Strona przesyła nim liczby, którymi sprawdza adres.
     */
    public void ping(int port) {
        if (api != null) {
            verifier.ping(port);
        }
    }

    String sendPorts(Collection<Integer> ports) throws IOException {
        Api a = api;
        return a == null ? "" : a.verify(ports);
    }

    /** Serwer zaraz pojawi się na stronie, więc znowu sprawdzamy, czy token już działa. */
    void watchLink() {
        waitUntil = System.currentTimeMillis() + WAIT_FOR_SITE;
    }

    /** Sprawdza, czy serwer z tym tokenem jest już na stronie. Po godzinie czekania przestaje pytać. */
    private void checkLink() {
        Api a = api;
        if (a == null || linked || System.currentTimeMillis() > waitUntil) {
            return;
        }
        try {
            String address = a.server();
            if (api == a && !linked) {
                linked = true;
                log.info("Połączono ze SpisMC, serwer " + address + ".");
            }
        } catch (IOException e) {
            if (config.debug) {
                log.info("[debug] " + e);
            }
        }
    }

    // --- nagrody ---

    public static boolean canVote(String nick) {
        return NICK.matcher(nick).matches();
    }

    /** Pyta API o nagrodę. Czeka na sieć. */
    public Answer claim(String nick, String scope, String request) {
        try {
            Answer answer = ready().claim(nick, scope, request);
            linked = true;
            return answer;
        } catch (Api.UnknownToken e) {
            warn("Strona nie zna jeszcze tokenu z pliku " + tokenFile().toAbsolutePath() + ". Wklej go w panelu na spismc.pl, gdy dodajesz serwer.");
            return Answer.of(Answer.Result.UNKNOWN_TOKEN);
        } catch (IOException e) {
            warn("Nie udało się połączyć z API: " + e.getMessage() + " (" + e.getClass().getSimpleName() + ")");
            return Answer.of(Answer.Result.ERROR);
        }
    }

    /** Dane gracza dla PlaceholderAPI albo null. Czeka na sieć. */
    public PlayerInfo player(String nick) {
        Api a = api;
        if (a == null || !canVote(nick) || System.currentTimeMillis() < lookupsPausedUntil || !allowLookup()) {
            return null;
        }
        try {
            return a.player(nick);
        } catch (Api.UnknownToken e) {
            // Nieznany token ma na stronie wspólny limit z całą maszyną. Bez przerwy placeholdery
            // na pełnym serwerze zablokowałyby też odbieranie nagród.
            lookupsPausedUntil = System.currentTimeMillis() + 60_000;
            return null;
        } catch (IOException e) {
            return null; // placeholder zostaje przy starej wartości
        }
    }

    private synchronized boolean allowLookup() {
        long minute = System.nanoTime() / TimeUnit.MINUTES.toNanos(1);
        if (minute != lookupMinute) {
            lookupMinute = minute;
            lookups = 0;
        }
        return ++lookups <= LOOKUPS_PER_MINUTE;
    }

    /** Ostrzega najwyżej raz na minutę, żeby przerwa w API nie zalała konsoli. */
    private synchronized void warn(String text) {
        long now = System.currentTimeMillis();
        if (now - warnedAt > 60_000) {
            warnedAt = now;
            log.warn(text);
        }
    }

    // --- proxy ---

    /**
     * Obsługuje prośbę serwera za proxy.
     *
     * @param nick   nick z połączenia gracza, a nie z wiadomości
     * @param server nazwa serwera z ustawień proxy
     */
    public void answer(byte[] raw, String nick, String server, Consumer<byte[]> send) {
        JsonObject ask = Wire.readAsk(raw);
        if (ask == null || config == null) {
            return;
        }
        String type = Wire.text(ask, "type");
        JsonObject reply = Wire.message(type, Wire.text(ask, "id"));
        if (ask.has("pair") && ask.get("pair").getAsBoolean()) {
            reply.addProperty("key", serverKey);
        }
        boolean taken = true;
        switch (type) {
            case "claim":
                taken = submit(() -> {
                    String scope = config.oneRewardOnProxy ? "" : server.substring(0, Math.min(64, server.length()));
                    reply.add("answer", Wire.json(claim(nick, scope, Wire.text(ask, "request"))));
                    send(reply, server, send);
                });
                break;
            case "player":
                submit(() -> {
                    PlayerInfo info = player(nick);
                    if (info != null) {
                        reply.add("player", Wire.json(info));
                        send(reply, null, send);
                    }
                });
                break;
            case "hello":
                submit(() -> send(reply, server, send));
                break;
            case "reload":
                submit(() -> {
                    long start = System.nanoTime();
                    try {
                        load();
                    } catch (IOException e) {
                        log.warn(e.getMessage());
                        reply.addProperty("error", String.valueOf(e.getMessage()));
                    }
                    reply.addProperty("took", (System.nanoTime() - start) / 1_000_000);
                    send(reply, server, send);
                });
                break;
            default:
                // nowsza wersja pluginu na serwerze
        }
        if (!taken) {
            reply.add("answer", Wire.json(Answer.of(Answer.Result.ERROR)));
            send(reply, server, send);
        }
    }

    /** server: do odpowiedzi dołączamy ustawienia dla tego serwera. */
    private void send(JsonObject reply, String server, Consumer<byte[]> send) {
        if (server != null) {
            reply.add("settings", config.settingsFor(server).json());
        }
        byte[] raw = Wire.signed(reply, serverKey);
        if (raw.length > Wire.MAX_SIZE) {
            log.warn("Teksty i nagrody w config.yml są za długie, żeby wysłać je do serwera " + server + ".");
            return;
        }
        send.accept(raw);
    }

    /** Komenda proxy: reload albo token. Zwraca odpowiedź zwykłym tekstem. */
    public String proxyCommand(String[] args) {
        String name = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        try {
            if (name.equals("reload")) {
                long start = System.nanoTime();
                load();
                return "SpisMC: przeładowano w " + (System.nanoTime() - start) / 1_000_000 + " ms";
            }
            if (name.equals("token")) {
                return "SpisMC: " + token();
            }
        } catch (IOException e) {
            log.warn(e.getMessage());
            return "SpisMC: nie udało się. Szczegóły są w konsoli proxy.";
        }
        return "SpisMC: /spismcproxy reload albo /spismcproxy token";
    }
}
