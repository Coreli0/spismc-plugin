package pl.spismc.plugin.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;

/** Wiadomości między pluginem na serwerze a pluginem na proxy. */
public final class Wire {
    public static final String CHANNEL = "spismc:main";

    static final int CLAIM = 1;
    static final int PLAYER = 2;
    static final int VERIFY = 3;
    private static final int VERSION = 1;
    private static final Answer.Result[] RESULTS = Answer.Result.values();

    public final int type;
    /** Numer prośby: odpowiedź ma ten sam. */
    public final String request;
    /** Odpowiedź proxy. W prośbie serwera jest null. */
    public final Answer answer;
    public final PlayerInfo player;

    private Wire(int type, String request, Answer answer, PlayerInfo player) {
        this.type = type;
        this.request = request;
        this.answer = answer;
        this.player = player;
    }

    public static byte[] askClaim(String request) {
        return write(new Wire(CLAIM, request, null, null));
    }

    public static byte[] askPlayer(String request) {
        return write(new Wire(PLAYER, request, null, null));
    }

    public static byte[] askVerify() {
        return write(new Wire(VERIFY, "", null, null));
    }

    static byte[] reply(String request, Answer answer) {
        return write(new Wire(CLAIM, request, answer, null));
    }

    static byte[] reply(String request, PlayerInfo player) {
        return write(new Wire(PLAYER, request, null, player));
    }

    private static byte[] write(Wire w) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(VERSION);
            out.writeByte(w.type);
            out.writeUTF(w.request);
            out.writeBoolean(w.answer != null || w.player != null);
            if (w.answer != null) {
                out.writeByte(w.answer.result.ordinal());
                out.writeLong(w.answer.votedAt);
                out.writeLong(w.answer.left);
                out.writeUTF(w.answer.voteUrl);
            }
            if (w.player != null) {
                out.writeInt(w.player.votes);
                // Różnica zamiast godziny, bo zegary obu maszyn mogą się różnić.
                out.writeLong(w.player.next == 0 ? 0 : Math.max(0, w.player.next - System.currentTimeMillis() / 1000));
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e); // zapis do pamięci
        }
        return bytes.toByteArray();
    }

    /** Zwraca null, gdy wiadomość jest uszkodzona albo z nowszej wersji pluginu. */
    public static Wire read(byte[] raw) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(raw))) {
            if (in.readByte() != VERSION) {
                return null;
            }
            int type = in.readByte();
            String request = in.readUTF();
            if (!in.readBoolean()) {
                return new Wire(type, request, null, null);
            }
            if (type == CLAIM) {
                int result = in.readByte();
                if (result < 0 || result >= RESULTS.length) {
                    return null;
                }
                return new Wire(type, request, new Answer(RESULTS[result], in.readLong(), in.readLong(), in.readUTF()), null);
            }
            if (type == PLAYER) {
                int votes = in.readInt();
                long left = in.readLong();
                return new Wire(type, request, null, new PlayerInfo(votes, left == 0 ? 0 : System.currentTimeMillis() / 1000 + left));
            }
            return null;
        } catch (IOException e) {
            return null;
        }
    }
}
