package pl.spismc.plugin.core;

import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Ustawienia z config.yml. Brakujące wpisy mają wartości domyślne. W pliku właściciela plugin zmienia
 * tylko raz teksty, które zostały takie jak w wersjach 1.0 i 1.1.
 * Gdy serwer stoi za proxy, liczy się tu tylko proxy_mode: reszta jest w takim samym pliku na proxy.
 */
public final class Config {
    static final String LIVE_API = "https://api.spismc.pl";
    static final String LOCAL_API = "http://127.0.0.1:9000/api";

    /** Ten opis jest tylko w config.yml sprzed wersji 1.2. */
    private static final String OLD_NOTE = "# Teksty obsługują MiniMessage (https://docs.papermc.io/adventure/minimessage/format/) i kody &a.";
    private static final String[] OLD_MESSAGES = {
            "  prefix: \"SpisMC » \"",
            "  redeemed: \"Odebrano nagrode za głos na SpisMC!\"",
            "  already_redeemed: \"Odebrałeś już dziś nagrode za głosy, następną możesz odebrac za: %hgodz. %mmin. %ss.\"",
            "  not_voted: \"Nie masz głosu do odebrania. Zagłosuj tutaj: <click:open_url:'%link%'><u>%link%</u></click>\"",
            "  error: \"Wystąpił błąd podczas pobierania informacji z API\"",
            "  reload: \"Przeładowano w %s\"",
    };

    /** Ten serwer bierze wszystko z proxy. */
    public final boolean behindProxy;
    public final Settings settings;
    final boolean oneRewardOnProxy;
    final boolean debug;
    /** Adres API bez ukośnika na końcu. */
    final String api;
    private final Map<String, List<String>> serverRewards = new HashMap<>();

    private Config(Map<?, ?> own, Map<?, ?> defaults, boolean proxy) throws IOException {
        behindProxy = !proxy && bool(own, "proxy_mode", false);
        if (behindProxy) {
            own = Collections.singletonMap("rewards", null); // reszta pliku jest wyłączona
        }
        oneRewardOnProxy = bool(own, "one_reward_on_proxy", true);
        debug = bool(own, "debug", false);

        Map<String, String> messages = new HashMap<>();
        for (Map<?, ?> source : Arrays.asList(map(defaults.get("messages")), map(own.get("messages")))) {
            source.forEach((key, text) -> {
                if (text != null) {
                    messages.put(String.valueOf(key), text.toString());
                }
            });
        }
        settings = new Settings(messages, commands(own.get("rewards")), bool(own, "use_as_op", true), bool(own, "plugin_placeholders", false));
        for (Map.Entry<?, ?> e : map(own.get("server_rewards")).entrySet()) {
            serverRewards.put(String.valueOf(e.getKey()).toLowerCase(Locale.ROOT), commands(e.getValue()));
        }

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
    static Config load(Path dir, boolean proxy) throws IOException {
        Path file = dir.resolve("config.yml");
        if (Files.notExists(file)) {
            Files.createDirectories(dir);
            try (InputStream in = resource()) {
                Files.copy(in, file);
            }
        }
        try (InputStream own = Files.newInputStream(file); InputStream defaults = resource()) {
            return new Config(parse(own), parse(defaults), proxy);
        }
    }

    /**
     * Wstawia nowe teksty w miejsce starych domyślnych. Zmienione przez właściciela i cała reszta pliku
     * zostają. Opis nad tekstami też się zmienia, więc drugi raz plugin już tego nie robi.
     */
    static boolean refreshMessages(Path dir) throws IOException {
        Path file = dir.resolve("config.yml");
        if (Files.notExists(file)) {
            return false;
        }
        byte[] raw = Files.readAllBytes(file);
        String text = new String(raw, StandardCharsets.UTF_8);
        if (!text.contains(OLD_NOTE) || !Arrays.equals(raw, text.getBytes(StandardCharsets.UTF_8))) {
            return false; // nowy plik albo inne kodowanie, którego zapis by nie zachował
        }
        List<String> fresh = new ArrayList<>();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(resource(), StandardCharsets.UTF_8))) {
            for (String line = in.readLine(); line != null; line = in.readLine()) {
                fresh.add(line);
            }
        }
        String[] lines = text.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String end = lines[i].endsWith("\r") ? "\r" : "";
            String line = lines[i].substring(0, lines[i].length() - end.length());
            if (line.equals(OLD_NOTE)) {
                lines[i] = starting(fresh, "# Teksty ") + end;
            } else if (Arrays.asList(OLD_MESSAGES).contains(line)) {
                lines[i] = starting(fresh, line.substring(0, line.indexOf(':') + 1)) + end;
            }
        }
        Path temporary = dir.resolve("config.yml.tmp");
        Files.write(temporary, String.join("\n", lines).getBytes(StandardCharsets.UTF_8));
        Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
        return true;
    }

    private static String starting(List<String> lines, String start) throws IOException {
        for (String line : lines) {
            if (line.startsWith(start)) {
                return line;
            }
        }
        throw new IOException("w config.yml z pliku jar brakuje wpisu " + start);
    }

    /** Ustawienia dla serwera za proxy, z jego własnymi nagrodami, jeśli je ma. */
    Settings settingsFor(String server) {
        List<String> own = serverRewards.get(server.toLowerCase(Locale.ROOT));
        return own == null ? settings : settings.withRewards(own);
    }

    boolean isLive() {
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
