package pl.spismc.plugin.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TextTest {
    @Test
    void miniMessageAndCodes() {
        assertEquals("§aHej §c§lty", Text.parse("<green>Hej <red><bold>ty").legacy(true));
        assertEquals("§aHej §c§lty", Text.parse("&aHej §c&lty").legacy(true));
        assertEquals("§x§f§f§8§8§0§0ab", Text.parse("&#ff8800ab").legacy(true));
        assertEquals("§x§f§f§8§8§0§0ab", Text.parse("§x§f§f§8§8§0§0ab").legacy(true));
        assertEquals("§6ab", Text.parse("<#ffaa00>ab").legacy(false));
    }

    @Test
    void ordinaryTextStays() {
        assertEquals("Paczki & kebab 5 > 3", Text.parse("Paczki & kebab 5 > 3").legacy(true));
        assertEquals("SpisMC » <nieznany>", Text.parse("SpisMC » <nieznany>").legacy(true));
    }

    @Test
    void timeLeavesPlaceholders() {
        assertEquals("za: 23godz. 5min. 7s.", Text.time("za: %hgodz. %mmin. %ss.", 23 * 3600 + 5 * 60 + 7));
        assertEquals("%spismc_votes% 1:2:3 %server_name%", Text.time("%spismc_votes% %h:%m:%s %server_name%", 3723));
    }

    @Test
    void clickableLink() {
        String json = Text.parse("<click:open_url:'https://spismc.pl/serwer/12'>tu</click>").json(true);
        assertTrue(json.contains("https://spismc.pl/serwer/12") && json.contains("open_url"), json);
        assertFalse(Text.parse("<#ff8800>a").json(false).contains("#"));
    }
}
