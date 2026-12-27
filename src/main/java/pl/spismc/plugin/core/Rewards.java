package pl.spismc.plugin.core;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Pilnuje, żeby nagroda nie zginęła i nie wypadła dwa razy, także po awarii i restarcie.
 *
 * <p>Każdy gracz ma numer prośby zapisany w pliku, zanim plugin zapyta API. Gdy odpowiedź
 * nie dojdzie, następna próba idzie z tym samym numerem i API oddaje tę samą nagrodę.
 * Numer znika z pliku tuż przed wykonaniem komend, więc drugi raz już się nie wykonają.
 */
public final class Rewards {
    private static final long KEEP = 8 * 24 * 3600;     // nagrodę można odebrać przez 7 dni od głosu
    private static final long MIN_GAP = 20 * 3600;      // głosy tego samego gracza dzielą 24 godziny
    private static final long MAX_FUTURE = 24 * 3600;   // zapas na źle ustawiony zegar

    private static final class Row {
        String request = "-";
        long rewarded; // data ostatniego nagrodzonego głosu
        long touched;
    }

    private final Path file;
    private final Map<String, Row> rows = new HashMap<>();

    public Rewards(Path dir) throws IOException {
        file = dir.resolve("nagrody.txt");
        if (Files.notExists(file)) {
            return;
        }
        long now = now();
        for (String line : new String(Files.readAllBytes(file), StandardCharsets.UTF_8).split("\n")) {
            String[] f = line.trim().split(" ");
            if (f.length != 4 || line.startsWith("#")) {
                continue;
            }
            try {
                Row r = new Row();
                r.request = f[1];
                r.rewarded = Long.parseLong(f[2]);
                r.touched = Long.parseLong(f[3]);
                if (now - r.touched < KEEP) {
                    rows.put(f[0], r);
                }
            } catch (NumberFormatException ignored) {
                // uszkodzona linia dotyczy jednego gracza
            }
        }
    }

    /** Numer prośby gracza: niedokończony z poprzedniej próby albo nowy. */
    public synchronized String request(String nick) throws IOException {
        Row r = rows.computeIfAbsent(key(nick), k -> new Row());
        boolean fresh = r.request.equals("-");
        if (fresh) {
            r.request = UUID.randomUUID().toString();
        }
        if (fresh || now() - r.touched > KEEP / 8) { // używana prośba nie może wypaść z pliku
            r.touched = now();
            save();
        }
        return r.request;
    }

    /**
     * Kończy prośbę. Zwraca true dokładnie raz i dopiero po zapisie na dysk:
     * wtedy, i tylko wtedy, wolno wykonać komendy.
     */
    public synchronized boolean finish(String nick, String request, long votedAt) throws IOException {
        Row r = rows.get(key(nick));
        if (r == null || !r.request.equals(request)) {
            return false;
        }
        boolean fresh = votedAt >= r.rewarded + MIN_GAP && votedAt <= now() + MAX_FUTURE;
        String oldRequest = r.request;
        long oldRewarded = r.rewarded;
        long oldTouched = r.touched;
        r.request = "-";
        r.touched = now();
        if (fresh) {
            r.rewarded = votedAt;
        }
        try {
            save();
        } catch (IOException e) {
            r.request = oldRequest;
            r.rewarded = oldRewarded;
            r.touched = oldTouched;
            throw e;
        }
        return fresh;
    }

    private void save() throws IOException {
        long now = now();
        List<String> lines = new ArrayList<>(rows.size() + 1);
        lines.add("# Nie zmieniaj: dzięki temu nagroda nie wypadnie dwa razy.");
        rows.entrySet().removeIf(e -> now - e.getValue().touched >= KEEP);
        rows.forEach((nick, r) -> lines.add(nick + " " + r.request + " " + r.rewarded + " " + r.touched));
        Path fresh = file.resolveSibling(file.getFileName() + ".tmp");
        Files.createDirectories(file.getParent());
        ByteBuffer data = ByteBuffer.wrap((String.join("\n", lines) + "\n").getBytes(StandardCharsets.UTF_8));
        try (FileChannel out = FileChannel.open(fresh, StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
            while (data.hasRemaining()) {
                out.write(data);
            }
            out.force(true); // naprawdę na dysku, a nie w pamięci systemu: chroni przed zanikiem prądu
        }
        try {
            Files.move(fresh, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(fresh, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static String key(String nick) {
        return nick.toLowerCase(Locale.ROOT);
    }

    private static long now() {
        return System.currentTimeMillis() / 1000;
    }
}
