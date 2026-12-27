package pl.spismc.plugin.core;

import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** Ustawienia z config.yml. Brakujące wpisy mają wartości domyślne, a pliku właściciela plugin nie zmienia. */
public final class Config {
    static final String LIVE_API = "https://api.spismc.pl";
    static final String LOCAL_API = "http://127.0.0.1:9000/api";

    public final boolean proxyMode;
    public final boolean oneRewardOnProxy;
    public final boolean placeholders;
    public final List<String> rewards;
    public final boolean asOp;
    public final boolean debug;
    /** Adres API bez ukośnika na końcu. */
    public final String api;

    private final Map<?, ?> messages;
    private final Map<?, ?> defaultMessages;

    private Config(Map<?, ?> own, Map<?, ?> defaults) throws IOException {
        proxyMode = bool(own, "proxy_mode", false);
        oneRewardOnProxy = bool(own, "one_reward_on_proxy", true);
        placeholders = bool(own, "plugin_placeholders", false);
        asOp = bool(own, "use_as_op", true);
        debug = bool(own, "debug", false);
        rewards = commands(own.get("rewards"));
        messages = map(own.get("messages"));
        defaultMessages = map(defaults.get("messages"));

        // Zamiast true można wpisać cały adres, gdy lokalne API ma inny port.
        Object dev = own.get("dev");
        String address = dev == null ? "" : dev.toString().trim();
        if (address.startsWith("http://") || address.startsWith("https://")) {
            api = address.replaceAll("/+$", "");
        } else {
            api = bool(own, "dev", false) ? LOCAL_API : LIVE_API;
        }
    }

    /** Wczytuje plik, a za pierwszym razem najpierw go tworzy. */
    public static Config load(Path dir) throws IOException {
        Path file = dir.resolve("config.yml");
        if (Files.notExists(file)) {
            Files.createDirectories(dir);
            try (InputStream in = resource()) {
                Files.copy(in, file);
            }
        }
        try (InputStream own = Files.newInputStream(file); InputStream defaults = resource()) {
            return new Config(parse(own), parse(defaults));
        }
    }

    public String message(String key) {
        Object text = messages.get(key);
        if (text == null) {
            text = defaultMessages.get(key);
        }
        return text == null ? "" : text.toString();
    }

    public boolean isLive() {
        return api.equals(LIVE_API);
    }

    private static InputStream resource() throws IOException {
        InputStream in = Config.class.getResourceAsStream("/config.yml");
        if (in == null) {
            throw new IOException("w pliku jar brakuje config.yml");
        }
        return in;
    }

    private static Map<?, ?> parse(InputStream in) throws IOException {
        try {
            return map(new Yaml(new SafeConstructor(new LoaderOptions())).load(in));
        } catch (YAMLException e) {
            throw new IOException("błąd w config.yml: " + e.getMessage(), e);
        }
    }

    private static Map<?, ?> map(Object value) {
        return value instanceof Map ? (Map<?, ?>) value : Collections.emptyMap();
    }

    private static boolean bool(Map<?, ?> from, String key, boolean normal) throws IOException {
        Object value = from.get(key);
        if (value == null) {
            return normal;
        }
        if (value instanceof Boolean) {
            return (Boolean) value;
        }
        String text = value.toString().trim();
        if (text.equalsIgnoreCase("true") || text.equalsIgnoreCase("false")) {
            return Boolean.parseBoolean(text);
        }
        throw new IOException("błąd w config.yml: " + key + " musi mieć wartość true albo false, a ma \"" + text + "\"");
    }

    private static List<String> commands(Object value) throws IOException {
        List<String> out = new ArrayList<>();
        if (value == null) {
            return out;
        }
        for (Object item : value instanceof List ? (List<?>) value : Collections.singletonList(value)) {
            if (item == null) {
                continue;
            }
            if (item instanceof Map || item instanceof List) {
                // YAML zamienia np. "- say Brawo: %player%" na mapę i komenda byłaby inna niż wpisana.
                throw new IOException("błąd w config.yml: komendę z nagrody weź w cudzysłów: " + item);
            }
            String command = item.toString().trim();
            while (command.startsWith("/")) {
                command = command.substring(1).trim();
            }
            if (!command.isEmpty()) {
                out.add(command);
            }
        }
        return Collections.unmodifiableList(out);
    }
}
