package pl.spismc.plugin.bukkit;

import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HandshakeTest {
    /** Powitanie z adresem "a.pl", wersją -1 i podanym zamiarem. */
    private static byte[] hello(int port, int next) {
        return new byte[]{14, 0, -1, -1, -1, -1, 15, 4, 'a', '.', 'p', 'l', (byte) (port >> 8), (byte) port, (byte) next, 1, 0};
    }

    @Test
    void readsPortOfStatusOnly() {
        assertEquals(0, Handshake.statusPort(hello(0, 1)));
        assertEquals(51234, Handshake.statusPort(hello(51234, 1)));
        assertEquals(-1, Handshake.statusPort(hello(25565, 2)), "wejście do gry");
        assertEquals(-1, Handshake.statusPort(new byte[]{(byte) 0xFE, 1, (byte) 0xFA, 0, 11}), "ping sprzed 1.7");
        assertEquals(-1, Handshake.statusPort("GET / HTTP/1.1\r\n".getBytes()));
    }

    @Test
    void waitsForTheRest() {
        byte[] all = hello(51234, 1);
        for (int n = 0; n < 15; n++) {
            assertEquals(Handshake.INCOMPLETE, Handshake.statusPort(Arrays.copyOf(all, n)), "" + n);
        }
    }
}
