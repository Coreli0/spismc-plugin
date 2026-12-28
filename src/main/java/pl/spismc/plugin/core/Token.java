package pl.spismc.plugin.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.regex.Pattern;

/** Tajny token z token.txt. Łączy ten serwer z jego wpisem na spismc.pl. */
final class Token {
    static final String FILE = "token.txt";
    private static final Pattern FORMAT = Pattern.compile("spismc_[A-Za-z0-9_-]{43}");

    final String value;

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
        saveSecret(dir.resolve(FILE), value);
        return new Token(value);
    }

    /**
     * Klucz, którym proxy podpisuje odpowiedzi dla swoich serwerów. Wynika z tokenu, więc nie wymaga
     * osobnego pliku, a tokenu nie da się z niego odczytać.
     */
    String serverKey() {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(Wire.sign("klucz serwerów za proxy".getBytes(StandardCharsets.UTF_8), value));
    }

    /** Zapisuje plik, który na Linuksie może odczytać tylko konto serwera. */
    static void saveSecret(Path file, String value) throws IOException {
        Files.createDirectories(file.getParent());
        Files.deleteIfExists(file);
        try {
            Files.createFile(file, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        } catch (UnsupportedOperationException windows) {
            Files.createFile(file);
        }
        Files.write(file, value.getBytes(StandardCharsets.UTF_8), StandardOpenOption.WRITE);
    }
}
