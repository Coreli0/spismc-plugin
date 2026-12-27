package pl.spismc.plugin.core;

import java.io.IOException;
import java.nio.file.Path;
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
    private static final long VERIFY_FOR = TimeUnit.MINUTES.toMillis(10);
    private static final long WAIT_FOR_SITE = TimeUnit.HOURS.toMillis(1);
    private static final int LOOKUPS_PER_MINUTE = 300; // reszta limitu API zostaje na nagrody

    public final Path dir;
    public final Log log;
    private final boolean proxy;
    private final String version;
    private final ThreadPoolExecutor network;
    private final ScheduledExecutorService timer;

    private volatile Config config;
    private volatile Token token;
    private volatile Api api;

    /** Do kiedy dowód widać w zwykłym MOTD. */
    private volatile long showUntil;
    private volatile long waitUntil;
    private volatile boolean linked;
    private volatile boolean pingHasPort = true;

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
        Config fresh = Config.load(dir);
        Token saved = null;
        if (proxy || !fresh.proxyMode) {
            saved = Token.read(dir);
        }
        config = fresh;
        use(saved);
        if (!fresh.isLive()) {
            log.warn("dev jest włączone: plugin łączy się z " + fresh.api + ", a nie z api.spismc.pl.");
        }
    }

    private void use(Token t) {
        token = t;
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
        try {
            timer.schedule(job, seconds, TimeUnit.SECONDS);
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
                saved = Token.create(dir);
                log.info("Utworzono token w pliku " + tokenFile().toAbsolutePath() + ". Wklej go w panelu na spismc.pl, gdy dodajesz serwer. Nikomu go nie pokazuj.");
            }
            use(saved);
        }
        return api;
    }

    /** Silnik nie mówi, na jaki port był ping, więc nie rozpozna pinga od strony. */
    public void pingWithoutPort() {
        pingHasPort = false;
    }

    /** Pokazuje dowód w MOTD przez 10 minut. Strona sprawdza go przy dodaniu serwera i zmianie adresu. */
    public void verify() throws IOException {
        ready();
        showUntil = System.currentTimeMillis() + VERIFY_FOR;
        log.info("Przez 10 minut MOTD pokazuje kod dla spismc.pl. Dodaj teraz serwer albo zmień jego adres w panelu.");
    }

    /**
     * Tekst, którym trzeba zastąpić MOTD, albo null.
     *
     * @param port port z zapytania. Strona wpisuje tam 0, czego nie robi żaden klient gry.
     */
    public String proof(int port) {
        Token t = token;
        Api a = api;
        if (t == null || a == null) {
            return null;
        }
        long now = System.currentTimeMillis();
        boolean waiting = !pingHasPort && !linked && now < waitUntil;
        return port == 0 || now < showUntil || waiting ? t.proof(a.now()) : null;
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
    public void answer(byte[] raw, String nick, String server, Consumer<byte[]> reply) {
        Wire ask = Wire.read(raw);
        if (ask == null || ask.answer != null || ask.player != null) {
            return;
        }
        boolean taken = true;
        if (ask.type == Wire.CLAIM) {
            String scope = config.oneRewardOnProxy ? "" : server.substring(0, Math.min(64, server.length()));
            taken = submit(() -> reply.accept(Wire.reply(ask.request, claim(nick, scope, ask.request))));
        } else if (ask.type == Wire.PLAYER) {
            submit(() -> {
                PlayerInfo info = player(nick);
                if (info != null) {
                    reply.accept(Wire.reply(ask.request, info));
                }
            });
        } else if (ask.type == Wire.VERIFY) {
            submit(() -> {
                try {
                    verify();
                } catch (IOException e) {
                    log.warn(e.getMessage());
                }
            });
        }
        if (!taken) {
            reply.accept(Wire.reply(ask.request, Answer.of(Answer.Result.ERROR)));
        }
    }

    /** Komenda proxy: reload albo weryfikuj. Zwraca odpowiedź zwykłym tekstem. */
    public String proxyCommand(String[] args) {
        String name = args.length == 0 ? "" : args[0].toLowerCase(java.util.Locale.ROOT);
        try {
            if (name.equals("reload")) {
                long start = System.nanoTime();
                load();
                return "SpisMC: przeładowano w " + (System.nanoTime() - start) / 1_000_000 + " ms";
            }
            if (name.equals("weryfikuj")) {
                verify();
                return "SpisMC: przez 10 minut MOTD pokazuje kod dla spismc.pl. Token jest w pliku " + tokenFile();
            }
        } catch (IOException e) {
            log.warn(e.getMessage());
            return "SpisMC: nie udało się. Szczegóły są w konsoli proxy.";
        }
        return "SpisMC: /spismcproxy reload albo /spismcproxy weryfikuj";
    }
}
