package pl.spismc.plugin.bukkit;

/** Pierwszy pakiet gry: wersja, adres, port i zamiar. Jego budowa nie zmieniła się od 1.7. */
final class Handshake {
    static final int INCOMPLETE = -2;
    private static final int OTHER = -1;

    private final byte[] data;
    private int at;

    private Handshake(byte[] data) {
        this.data = data;
    }

    /** Port z pytania o status, OTHER dla innych połączeń albo INCOMPLETE, gdy brakuje danych. */
    static int statusPort(byte[] data) {
        try {
            Handshake h = new Handshake(data);
            int length = h.varInt();
            if (length < 1 || length > 1024 || h.varInt() != 0) {
                return OTHER;
            }
            h.varInt(); // wersja gry
            int host = h.varInt();
            if (host < 0 || host > 1024) {
                return OTHER;
            }
            h.at += host;
            int port = h.octet() << 8 | h.octet();
            return h.varInt() == 1 ? port : OTHER;
        } catch (ArrayIndexOutOfBoundsException e) {
            return INCOMPLETE;
        } catch (IllegalStateException e) {
            return OTHER;
        }
    }

    private int octet() {
        return data[at++] & 255;
    }

    private int varInt() {
        int value = 0;
        for (int shift = 0; shift < 35; shift += 7) {
            int b = octet();
            value |= (b & 127) << shift;
            if (b < 128) {
                return value;
            }
        }
        throw new IllegalStateException();
    }
}
