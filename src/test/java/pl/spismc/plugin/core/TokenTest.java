package pl.spismc.plugin.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class TokenTest {
    @TempDir
    Path dir;

    @Test
    void proofMatchesTheSite() { // przykład z umowy z serwerem strony
        Token t = new Token("spismc_AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA");
        assertEquals("SpisMC-a4644c18dac79acdb05a96abba2141f3", t.proof(6000000L * 300));
        assertEquals("SpisMC-a4644c18dac79acdb05a96abba2141f3", t.proof(6000000L * 300 + 299));
        assertNotEquals("SpisMC-a4644c18dac79acdb05a96abba2141f3", t.proof(6000000L * 300 + 300));
    }

    @Test
    void createdTokenIsReadBack() throws IOException {
        assertNull(Token.read(dir));
        Token t = Token.create(dir);
        assertTrue(t.value.matches("spismc_[A-Za-z0-9_-]{43}"));
        assertEquals(t.value, Token.read(dir).value);
    }

    @Test
    void damagedTokenIsNotReplaced() throws IOException {
        Files.write(dir.resolve("token.txt"), "spismc_urwany".getBytes());
        assertThrows(IOException.class, () -> Token.read(dir));
        assertEquals("spismc_urwany", new String(Files.readAllBytes(dir.resolve("token.txt"))));
    }

    @Test
    void acceptsNotepadLineEnd() throws IOException {
        Token t = Token.create(dir);
        Files.write(dir.resolve("token.txt"), ("\uFEFF" + t.value + "\r\n").getBytes("UTF-8"));
        assertEquals(t.value, Token.read(dir).value);
    }
}
