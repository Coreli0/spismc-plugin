package pl.spismc.plugin.core;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.regex.Pattern;

/** Tajny token z token.txt. Łączy ten serwer z jego wpisem na spismc.pl. */
final class Token {
    static final String FILE = "token.txt";
    private static final Pattern FORMAT = Pattern.compile("spismc_[A-Za-z0-9_-]{43}");
    private static final long WINDOW = 300;

    final String value;
    private volatile Proof last;

    Token(String value) {
        this.value = value;
    }

    /** Zwraca zapisany token albo null, gdy jeszcze go nie ma. */
    static Token read(Path dir) throws IOException {
        Path file = dir.resolve(FILE);
        if (Files.notExists(file)) {
            return null;
        }
        String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8).replace("\uFEFF", "").trim();
        if (text.isEmpty()) {
            return null;
        }
        if (!FORMAT.matcher(text).matches()) {
            // Nie nadpisujemy: ktoś mógł tylko uszkodzić token, który jest już podany na stronie.
            throw new IOException("w pliku " + file + " nie ma poprawnego tokenu. Wklej go ponownie albo usuń plik, a powstanie nowy");
        }
        return new Token(text);
    }

    static Token create(Path dir) throws IOException {
        byte[] secret = new byte[32];
        new SecureRandom().nextBytes(secret);
        String value = "spismc_" + Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
        Files.createDirectories(dir);
        Path file = dir.resolve(FILE);
        Files.deleteIfExists(file); // pusty plik
        try {
            Files.createFile(file, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        } catch (UnsupportedOperationException windows) {
            Files.createFile(file);
        }
        Files.write(file, value.getBytes(StandardCharsets.UTF_8), StandardOpenOption.WRITE);
        return new Token(value);
    }

    /**
     * Dowód, że ten serwer zna token, do pokazania w MOTD. Zmienia się co 5 minut
     * i nie da się z niego odczytać tokenu.
     */
    String proof(long unixSeconds) {
        long window = Math.floorDiv(unixSeconds, WINDOW);
        Proof p = last;
        if (p == null || p.window != window) {
            last = p = new Proof(window, "SpisMC-" + sign("spismc-verify:" + window));
        }
        return p.text;
    }

    private String sign(String text) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(value.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] full = mac.doFinal(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(32);
            for (int i = 0; i < 16; i++) {
                hex.append(Character.forDigit(full[i] >> 4 & 15, 16)).append(Character.forDigit(full[i] & 15, 16));
            }
            return hex.toString();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e); // każda Java ma HmacSHA256
        }
    }

    private static final class Proof {
        final long window;
        final String text;

        Proof(long window, String text) {
            this.window = window;
            this.text = text;
        }
    }
}
