package pl.spismc.plugin.core;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

/** Tekst z config.yml: MiniMessage i zwykłe kody &a. */
public final class Text {
    private static final String CODES = "0123456789abcdefklmnor";
    private static final String NOT_PLACEHOLDER = "(?![a-zA-Z0-9]*_[^%\\s]*%)";
    private static final String[] TAGS = {"black", "dark_blue", "dark_green", "dark_aqua", "dark_red", "dark_purple", "gold", "gray",
            "dark_gray", "blue", "green", "aqua", "red", "light_purple", "yellow", "white",
            "obfuscated", "bold", "strikethrough", "underlined", "italic", "reset"};

    private final Component component;

    private Text(Component component) {
        this.component = component;
    }

    public static Text parse(String text) {
        String tags = codes(text);
        try {
            return new Text(MiniMessage.miniMessage().deserialize(tags));
        } catch (RuntimeException e) {
            return new Text(Component.text(text)); // lepiej pokazać surowy tekst niż nic
        }
    }

    /** Wstawia godziny, minuty i sekundy za %h, %m i %s. Omija placeholdery, np. %spismc_votes%. */
    public static String time(String text, long seconds) {
        return text.replaceAll("%h" + NOT_PLACEHOLDER, String.valueOf(seconds / 3600))
                .replaceAll("%m" + NOT_PLACEHOLDER, String.valueOf(seconds / 60 % 60))
                .replaceAll("%s" + NOT_PLACEHOLDER, String.valueOf(seconds % 60));
    }

    /** JSON, który rozumie gra. rgb = false zamienia kolory na 16 podstawowych (przed 1.16). */
    public String json(boolean rgb) {
        return (rgb ? GsonComponentSerializer.gson() : GsonComponentSerializer.colorDownsamplingGson()).serialize(component);
    }

    /** Stary zapis z §, bez klikania. */
    public String legacy(boolean rgb) {
        LegacyComponentSerializer.Builder b = LegacyComponentSerializer.builder();
        if (rgb) {
            b.hexColors().useUnusualXRepeatedCharacterHexFormat();
        }
        return b.build().serialize(component);
    }

    /** Zamienia &a, §a i &#ff8800 na tagi MiniMessage. */
    private static String codes(String text) {
        // PlaceholderAPI zapisuje kolory RGB jako §x§f§f§8§8§0§0.
        text = text.replaceAll("(?i)[&§]x[&§]([0-9a-f])[&§]([0-9a-f])[&§]([0-9a-f])[&§]([0-9a-f])[&§]([0-9a-f])[&§]([0-9a-f])", "<#$1$2$3$4$5$6>")
                .replaceAll("[&§]#([0-9a-fA-F]{6})", "<#$1>");
        StringBuilder out = new StringBuilder(text.length() + 16);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '&' || c == '§') {
                int code = i + 1 < text.length() ? CODES.indexOf(Character.toLowerCase(text.charAt(i + 1))) : -1;
                if (code >= 0) {
                    out.append('<').append(TAGS[code]).append('>');
                    i++;
                    continue;
                }
                if (c == '§') {
                    continue; // MiniMessage nie przyjmuje tego znaku
                }
            }
            out.append(c);
        }
        return out.toString();
    }
}
