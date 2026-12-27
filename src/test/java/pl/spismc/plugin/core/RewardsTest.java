package pl.spismc.plugin.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class RewardsTest {
    private static final long HOUR = 3600;
    private final long now = System.currentTimeMillis() / 1000;

    @TempDir
    Path dir;

    @Test
    void lostAnswerKeepsTheRequest() throws IOException {
        String request = new Rewards(dir).request("Kubson");
        // awaria i restart: ten sam numer, więc API odda tę samą nagrodę
        Rewards after = new Rewards(dir);
        assertEquals(request, after.request("kubson"));
        assertTrue(after.finish("Kubson", request, now));
    }

    @Test
    void neverTwice() throws IOException {
        Rewards r = new Rewards(dir);
        String request = r.request("Kubson");
        assertTrue(r.finish("Kubson", request, now - HOUR));
        assertFalse(r.finish("Kubson", request, now - HOUR));

        Rewards after = new Rewards(dir);
        assertFalse(after.finish("Kubson", request, now - HOUR), "po restarcie");
        String next = after.request("Kubson");
        assertNotEquals(request, next);
        assertFalse(after.finish("Kubson", next, now - HOUR), "ten sam głos pod nowym numerem");
    }

    @Test
    void nextDayWorks() throws IOException {
        Rewards r = new Rewards(dir);
        assertTrue(r.finish("Kubson", r.request("Kubson"), now - 25 * HOUR));
        assertTrue(r.finish("Kubson", r.request("Kubson"), now));
        assertTrue(r.finish("Zosia_12", r.request("Zosia_12"), now));
    }

    @Test
    void refusesForeignAndStrangeAnswers() throws IOException {
        Rewards r = new Rewards(dir);
        String request = r.request("Kubson");
        assertFalse(r.finish("Zosia_12", request, now));
        assertFalse(r.finish("Kubson", "inny", now));
        assertFalse(r.finish("Kubson", request, now + 48 * HOUR));
    }

    @Test
    void damagedFileDoesNotStopThePlugin() throws IOException {
        Files.write(dir.resolve("nagrody.txt"), "# x\nabc\nKubson - x y\n\n".getBytes());
        assertNotNull(new Rewards(dir).request("Kubson"));
    }
}
