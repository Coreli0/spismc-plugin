package pl.spismc.plugin.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;

class ConfigTest {
    @TempDir
    Path dir;

    private Config with(String yaml) throws IOException {
        Files.write(dir.resolve("config.yml"), yaml.getBytes("UTF-8"));
        return Config.load(dir);
    }

    @Test
    void firstStartCreatesTheFile() throws IOException {
        Config c = Config.load(dir);
        assertTrue(Files.exists(dir.resolve("config.yml")));
        assertFalse(c.proxyMode);
        assertTrue(c.oneRewardOnProxy);
        assertTrue(c.asOp);
        assertEquals("https://api.spismc.pl", c.api);
        assertEquals(Collections.singletonList("give %player% diamond 1"), c.rewards);
        assertEquals("SpisMC » ", c.message("prefix"));
    }

    @Test
    void missingEntriesHaveDefaults() throws IOException {
        Config c = with("messages:\n  redeemed: Brawo\n");
        assertEquals("Brawo", c.message("redeemed"));
        assertEquals("Przeładowano w %s", c.message("reload"));
        assertTrue(c.rewards.isEmpty());
        assertTrue(with("").oneRewardOnProxy);
    }

    @Test
    void rewards() throws IOException {
        assertEquals(Arrays.asList("say hej", "give %player% stone 2"), with("rewards:\n- /say hej\n-  give %player% stone 2\n-\n").rewards);
        assertThrows(IOException.class, () -> with("rewards:\n- say Brawo: %player%\n")); // "%" nie może zaczynać wartości
        assertThrows(IOException.class, () -> with("rewards:\n- say Brawo: gracz\n"));   // YAML zrobiłby z tego mapę
    }

    @Test
    void mistakesAreReported() {
        assertThrows(IOException.class, () -> with("proxy_mode: tak\n"));
        assertThrows(IOException.class, () -> with("rewards: [\n"));
    }

    @Test
    void devAddress() throws IOException {
        assertEquals("http://127.0.0.1:9000/api", with("dev: true").api);
        assertEquals("http://localhost:8123/api", with("dev: http://localhost:8123/api/").api);
    }
}
