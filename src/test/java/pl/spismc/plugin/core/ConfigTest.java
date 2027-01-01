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
        return Config.load(dir, false);
    }

    @Test
    void firstStartCreatesTheFile() throws IOException {
        Config c = Config.load(dir, false);
        assertTrue(Files.exists(dir.resolve("config.yml")));
        assertFalse(c.behindProxy);
        assertTrue(c.oneRewardOnProxy);
        assertTrue(c.settings.asOp);
        assertEquals("https://api.spismc.pl", c.api);
        assertEquals(Collections.singletonList("give %player% diamond 1"), c.settings.rewards);
        assertEquals("SpisMC » ", Text.parse(c.settings.message("prefix")).legacy(false).replaceAll("§.", ""));
    }

    @Test
    void codeIsVisibleAndClickable() throws IOException {
        // "link" to tekst z próbnej wersji, w której kod był ukryty. Ma nie wrócić ze starego pliku.
        Text text = Text.parse(with("messages: {link: Najedź}").settings.message("code").replace("%code%", "ABCD-EFGH").replace("%link%", "https://spismc.pl/logowanie#kod=ABCDEFGH"));
        assertTrue(text.legacy(false).replaceAll("§.", "").contains("Twój kod: ABCD-EFGH."), text.legacy(false));
        assertTrue(text.json(true).contains("#kod=ABCDEFGH"), text.json(true));
    }

    @Test
    void missingEntriesHaveDefaults() throws IOException {
        Config c = with("messages:\n  redeemed: Brawo\n");
        assertEquals("Brawo", c.settings.message("redeemed"));
        assertTrue(c.settings.message("reload").contains("%s"));
        assertTrue(c.settings.rewards.isEmpty());
        assertTrue(with("").oneRewardOnProxy);
    }

    @Test
    void oldDefaultTextsAreReplacedOnceAndOwnStay() throws IOException {
        String old = "proxy_mode: false\r\n# Teksty obsługują MiniMessage (https://docs.papermc.io/adventure/minimessage/format/) i kody &a.\r\nmessages:\r\n"
                + "  prefix: \"SpisMC » \"\r\n  redeemed: \"&aMój tekst\"\r\n  reload: \"Przeładowano w %s\"\r\n# moja notatka\r\nrewards:\r\n  - \"say moje\"\r\n";
        with(old);
        assertTrue(Config.refreshMessages(dir));
        Config fresh = Config.load(dir, false);
        assertTrue(fresh.settings.message("prefix").contains("gradient"));
        assertTrue(fresh.settings.message("reload").contains("<green>"));
        assertEquals("&aMój tekst", fresh.settings.message("redeemed"));
        assertEquals(Collections.singletonList("say moje"), fresh.settings.rewards);
        String after = new String(Files.readAllBytes(dir.resolve("config.yml")), "UTF-8");
        assertTrue(after.startsWith("proxy_mode: false\r\n# Teksty ") && after.contains("\r\n# moja notatka\r\n"), after);
        assertEquals(old.split("\r\n").length, after.split("\r\n").length);
        // kto wróci do starego tekstu, temu już zostaje
        with(after.replace(fresh.settings.message("reload"), "Przeładowano w %s"));
        assertFalse(Config.refreshMessages(dir));
        Files.delete(dir.resolve("config.yml"));
        Config.load(dir, false);
        assertFalse(Config.refreshMessages(dir), "nowy plik nie wymaga zmian");
    }

    @Test
    void rewards() throws IOException {
        assertEquals(Arrays.asList("say hej", "give %player% stone 2"), with("rewards:\n- /say hej\n-  give %player% stone 2\n-\n").settings.rewards);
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

    @Test
    void proxyModeTurnsOffTheRest() throws IOException {
        String yaml = "proxy_mode: true\nuse_as_op: tak\ndev: true\nrewards: [say z serwera]\nmessages: {prefix: Moj}\n";
        Config c = with(yaml);
        assertTrue(c.behindProxy);
        assertTrue(c.settings.rewards.isEmpty());
        assertEquals("SpisMC » ", Text.parse(c.settings.message("prefix")).legacy(false).replaceAll("§.", ""));
        assertTrue(c.isLive());
        // na samym proxy ta opcja nic nie zmienia
        Files.write(dir.resolve("config.yml"), yaml.replace("tak", "true").getBytes("UTF-8"));
        c = Config.load(dir, true);
        assertFalse(c.behindProxy);
        assertEquals("Moj", c.settings.message("prefix"));
    }

    @Test
    void serverCanHaveOwnRewards() throws IOException {
        Files.write(dir.resolve("config.yml"), "rewards: [say wszyscy]\nserver_rewards:\n  SkyBlock:\n    - say sky\n  puste:\n".getBytes("UTF-8"));
        Config c = Config.load(dir, true);
        assertEquals(Collections.singletonList("say sky"), c.settingsFor("skyblock").rewards);
        assertEquals(Collections.singletonList("say wszyscy"), c.settingsFor("survival").rewards);
        assertTrue(c.settingsFor("puste").rewards.isEmpty());
        Settings copy = Settings.of(c.settingsFor("skyblock").json());
        assertEquals(c.settings.message("error"), copy.message("error"));
        assertEquals(Collections.singletonList("say sky"), copy.rewards);
    }
}
