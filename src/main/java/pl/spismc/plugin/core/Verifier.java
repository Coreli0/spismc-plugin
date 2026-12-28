package pl.spismc.plugin.core;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Potwierdza stronie, że ten serwer naprawdę stoi pod podanym adresem.
 *
 * <p>Strona pinguje adres i w powitaniu, w polu portu, wpisuje losowe liczby. Zna je tylko ten,
 * do kogo ping dotarł, więc plugin odsyła je do API razem z tokenem. Ping z portem 0 jest znakiem
 * startu, bo żaden klient gry go nie wysyła. Odpowiedzi na ping plugin nie zmienia.
 */
final class Verifier {
    private static final long SESSION = 15_000;
    private static final int MAX_PORTS = 8;
    private static final int MAX_SENDS = 5;
    private static final int SENDS_PER_MINUTE = 20; // ktoś obcy też może wysyłać port 0

    private final Core core;
    private final Set<Integer> ports = new LinkedHashSet<>();
    private long until;
    private int sends;
    private boolean planned;
    private long minute;
    private int sentThisMinute;

    Verifier(Core core) {
        this.core = core;
    }

    synchronized void ping(int port) {
        long now = System.currentTimeMillis();
        if (port == 0) {
            until = now + SESSION;
            sends = 0;
            ports.clear();
        } else if (port > 0 && now < until && ports.size() < MAX_PORTS && ports.add(port)) {
            plan();
        }
    }

    private void plan() {
        if (!planned) {
            planned = true;
            core.laterMillis(() -> core.submit(this::send), 300);
        }
    }

    private void send() {
        List<Integer> list;
        synchronized (this) {
            planned = false;
            long now = System.currentTimeMillis();
            if (now / 60_000 != minute) {
                minute = now / 60_000;
                sentThisMinute = 0;
            }
            if (now >= until || ports.isEmpty() || ++sends > MAX_SENDS || ++sentThisMinute > SENDS_PER_MINUTE) {
                return;
            }
            list = new ArrayList<>(ports);
        }
        String result;
        try {
            result = core.sendPorts(list);
        } catch (IOException e) {
            core.log.warn("Nie udało się potwierdzić adresu serwera na stronie: " + e.getMessage());
            result = "";
        }
        if (result.equals("ok")) {
            core.log.info("Strona potwierdziła adres tego serwera.");
            core.watchLink();
        }
        synchronized (this) {
            if (!result.equals("waiting")) {
                until = 0;
            } else if (ports.size() > list.size()) {
                plan();
            }
        }
    }
}
