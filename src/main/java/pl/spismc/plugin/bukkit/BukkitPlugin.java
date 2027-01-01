package pl.spismc.plugin.bukkit;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.plugin.messaging.PluginMessageListener;
import pl.spismc.plugin.core.Answer;
import pl.spismc.plugin.core.Core;
import pl.spismc.plugin.core.LinkCode;
import pl.spismc.plugin.core.Log;
import pl.spismc.plugin.core.Look;
import pl.spismc.plugin.core.ProxyLink;
import pl.spismc.plugin.core.Rewards;
import pl.spismc.plugin.core.Settings;
import pl.spismc.plugin.core.Text;
import pl.spismc.plugin.core.Wire;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/** Paper, Spigot, Purpur, Folia i inne pochodne Bukkita. */
public final class BukkitPlugin extends JavaPlugin implements Listener, PluginMessageListener {
    private static final String ADMIN = "spismc.admin";
    private static final long PAUSE = 2_000;       // przerwa między komendami jednego gracza
    private static final int PROXY_TIMEOUT = 20;   // sekundy, dłużej niż proxy czeka na API

    private Core core;
    private ProxyLink link;
    private HandshakeReader handshakes;
    private Rewards rewards;
    private Tasks tasks;
    private volatile Placeholders placeholders;

    /** Prośby bez odpowiedzi: gracz i numer prośby. */
    private final Map<UUID, String> waiting = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastUse = new ConcurrentHashMap<>();

    @Override
    public void onEnable() {
        tasks = new Tasks(this);
        core = new Core(getDataFolder().toPath(), new Log() {
            @Override
            public void info(String text) {
                getLogger().info(text);
            }

            @Override
            public void warn(String text) {
                getLogger().warning(text);
            }
        }, getDescription().getVersion(), false);
        PingListener ping = new PingListener(core);
        try {
            rewards = new Rewards(getDataFolder().toPath());
            link = new ProxyLink(getDataFolder().toPath(), core.log);
            core.load();
        } catch (IOException e) {
            getLogger().severe("Plugin nie wystartował: " + e.getMessage());
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        if (ping.works()) {
            getServer().getPluginManager().registerEvents(ping, this);
        } else {
            tasks.console(this::readHandshakes); // po starcie, gdy serwer już słucha
        }
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getMessenger().registerOutgoingPluginChannel(this, Wire.CHANNEL);
        getServer().getMessenger().registerIncomingPluginChannel(this, Wire.CHANNEL, this);
        updatePlaceholders();
        if (core.config().behindProxy) {
            getLogger().info("proxy_mode jest włączone: teksty i nagrody ustawiasz w config.yml na proxy, a reszta tego pliku nie działa.");
            if (!link.paired()) {
                explainPairing();
            }
        }
    }

    private void readHandshakes() {
        HandshakeReader reader = new HandshakeReader(core);
        try {
            reader.start();
            handshakes = reader;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            getLogger().warning("Na tym silniku strona nie potwierdzi adresu serwera. Napisz do administracji spismc.pl. (" + e + ")");
        }
    }

    private void explainPairing() {
        getLogger().warning("Ten serwer nie zna jeszcze proxy. Wejdź na niego przez proxy jako operator, a połączenie ustawi się samo. To potrzebne tylko raz.");
    }

    /** Teksty i nagrody: z tego serwera albo z proxy. */
    private Settings settings() {
        Settings remote = core.config().behindProxy ? link.settings() : null;
        return remote == null ? core.config().settings : remote;
    }

    @Override
    public void onDisable() {
        if (handshakes != null) {
            handshakes.stop();
        }
        if (placeholders != null) {
            placeholders.unregister();
            placeholders = null;
        }
        if (core != null) {
            core.close();
        }
    }

    private void updatePlaceholders() {
        boolean wanted = settings().placeholders;
        if (wanted && placeholders == null) {
            if (!getServer().getPluginManager().isPluginEnabled("PlaceholderAPI")) {
                getLogger().warning("plugin_placeholders jest włączone, ale na serwerze nie ma PlaceholderAPI.");
                return;
            }
            Placeholders fresh = new Placeholders(this);
            fresh.register();
            placeholders = fresh;
            getServer().getOnlinePlayers().forEach(fresh::prepare);
        } else if (!wanted && placeholders != null) {
            placeholders.unregister();
            placeholders = null;
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (placeholders != null) {
            placeholders.prepare(player);
        }
        if (core.config().behindProxy) {
            core.later(() -> tasks.player(player, () -> greet(player)), 2); // kanał z proxy otwiera się chwilę po wejściu
        } else {
            core.joined(player.getUniqueId(), player.getName(), getServer().getOnlineMode(), look(player));
        }
    }

    /** Bukkit od 1.8 nie ma na to wspólnego API, ale każdy serwer ma tę metodę w swojej klasie gracza. */
    private static Look look(Player player) {
        try {
            return Look.of(player.getClass().getMethod("getProfile").invoke(player));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return null;
        }
    }

    /** Pobiera ustawienia z proxy, a przy administratorze także klucz. */
    private void greet(Player player) {
        if (placeholders != null && player.isOnline()) {
            placeholders.prepare(player);
        }
        boolean admin = player.hasPermission(ADMIN);
        if (player.isOnline() && hasProxy(player) && (admin || (link.paired() && link.settingsOld()))) {
            player.sendPluginMessage(this, Wire.CHANNEL, link.hello(player.getUniqueId(), admin));
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        waiting.remove(id);
        lastUse.remove(id);
        if (placeholders != null) {
            placeholders.forget(id);
        }
    }

    // --- komenda ---

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String name = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        boolean admin = sender.hasPermission(ADMIN);
        if (name.equals("zaglosuj") || name.equals("zagłosuj")) {
            if (sender instanceof Player) {
                vote((Player) sender);
            } else {
                sender.sendMessage("Tej komendy może użyć tylko gracz.");
            }
        } else if (name.equals("polacz") || name.equals("połącz")) {
            if (sender instanceof Player) {
                connect((Player) sender);
            } else {
                sender.sendMessage("Tej komendy może użyć tylko gracz.");
            }
        } else if (name.equals("reload") && admin) {
            reload(sender);
        } else if (name.equals("token") && admin) {
            token(sender);
        } else {
            say(sender, "<gray>" + "/spismc zaglosuj, /spismc polacz" + (admin ? ", /spismc reload, /spismc token" : ""));
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            for (String name : sender.hasPermission(ADMIN) ? new String[]{"zaglosuj", "polacz", "reload", "token"} : new String[]{"zaglosuj", "polacz"}) {
                if (name.startsWith(args[0].toLowerCase(Locale.ROOT))) {
                    out.add(name);
                }
            }
        }
        return out;
    }

    private void reload(CommandSender sender) {
        long start = System.nanoTime();
        try {
            core.load();
        } catch (IOException e) {
            getLogger().warning(e.getMessage());
            say(sender, "&cNie przeładowano, zostały poprzednie ustawienia. Szczegóły są w konsoli.");
            return;
        }
        updatePlaceholders();
        if (!core.config().behindProxy) {
            reloaded(sender, (System.nanoTime() - start) / 1_000_000);
        } else if (sender instanceof Player && hasProxy((Player) sender)) {
            ((Player) sender).sendPluginMessage(this, Wire.CHANNEL, link.reload(((Player) sender).getUniqueId()));
        } else {
            say(sender, "<gray>Ustawienia są na proxy. Wpisz tam /spismcproxy reload.");
        }
    }

    private void reloaded(CommandSender sender, long millis) {
        say(sender, settings().message("reload").replace("%s", millis + " ms"));
    }

    private void token(CommandSender sender) {
        if (core.config().behindProxy) {
            say(sender, "<gray>Token jest na proxy. Wpisz tam /spismcproxy token.");
            return;
        }
        try {
            say(sender, "<gray>" + core.token());
        } catch (IOException e) {
            getLogger().warning(e.getMessage());
            say(sender, "&cNie udało się. Szczegóły są w konsoli.");
        }
    }

    // --- pytanie strony ---

    /** Czy można teraz zapytać stronę w imieniu gracza. Gdy nie, gracz dostaje odpowiedź. */
    private boolean canAsk(Player player) {
        UUID id = player.getUniqueId();
        long now = System.currentTimeMillis();
        Long last = lastUse.get(id);
        if (waiting.containsKey(id) || (last != null && now - last < PAUSE)) {
            say(player, "<gray>Poczekaj chwilę.");
            return false;
        }
        lastUse.put(id, now);
        boolean viaProxy = core.config().behindProxy;
        boolean proxyThere = hasProxy(player);
        if (viaProxy && !proxyThere) {
            getLogger().warning("proxy_mode jest włączone, ale na proxy nie ma pluginu SpisMC. Wrzuć tam ten sam plik jar.");
            say(player, settings().message("error"));
            return false;
        }
        if (viaProxy && !player.hasPermission(ADMIN) && !link.paired()) {
            explainPairing();
            say(player, settings().message("error"));
            return false;
        }
        if (!viaProxy && proxyThere) {
            getLogger().warning("Na proxy jest plugin SpisMC, a tutaj proxy_mode ma wartość false. Zmień na true i wpisz /spismc reload.");
        }
        return true;
    }

    private void askProxy(Player player, String request, Supplier<byte[]> message) {
        tasks.player(player, () -> player.sendPluginMessage(this, Wire.CHANNEL, message.get()));
        core.later(() -> {
            if (waiting.remove(player.getUniqueId(), request)) {
                getLogger().warning("Plugin na proxy nie odpowiedział. Na proxy i na serwerach musi być ta sama wersja.");
                tasks.player(player, () -> say(player, settings().message("error")));
            }
        }, PROXY_TIMEOUT);
    }

    // --- kod do logowania na stronie ---

    private void connect(Player player) {
        if (!canAsk(player)) {
            return;
        }
        UUID id = player.getUniqueId();
        String nick = player.getName();
        String request = UUID.randomUUID().toString();
        boolean premium = getServer().getOnlineMode(); // za proxy rozstrzyga proxy
        waiting.put(id, request);
        if (core.config().behindProxy) {
            boolean admin = player.hasPermission(ADMIN);
            askProxy(player, request, () -> link.link(id, request, admin));
        } else if (!core.submit(() -> connected(player, request, core.link(id, nick, premium)))) {
            waiting.remove(id);
            say(player, settings().message("error"));
        }
    }

    private void connected(Player player, String request, LinkCode answer) {
        if (waiting.remove(player.getUniqueId(), request)) {
            tasks.player(player, () -> tell(player, answer));
        }
    }

    private void tell(Player player, LinkCode answer) {
        switch (answer.result) {
            case CODE:
                say(player, settings().message("code").replace("%code%", answer.code).replace("%link%", answer.url));
                break;
            case NOT_PREMIUM:
                say(player, settings().message("code_not_premium"));
                break;
            case BEDROCK:
                say(player, "<gray>Konto na SpisMC połączysz tylko z Minecraftem Java.");
                break;
            case BAD_PLAYER:
                say(player, "<gray>Tego gracza nie da się połączyć, bo jego UUID nie pasuje do nicku.");
                break;
            case NOT_APPROVED:
                say(player, "<gray>Ten serwer czeka jeszcze na zatwierdzenie na SpisMC. Spróbuj później.");
                break;
            case UNKNOWN_TOKEN:
                unknownToken(player);
                break;
            default:
                say(player, settings().message("error"));
        }
    }

    // --- odbieranie nagrody ---

    private void vote(Player player) {
        String nick = player.getName();
        if (!Core.canVote(nick)) {
            say(player, "<gray>Z tym nickiem nie da się głosować na SpisMC.");
            return;
        }
        if (!canAsk(player)) {
            return;
        }
        UUID id = player.getUniqueId();
        boolean viaProxy = core.config().behindProxy;
        boolean admin = player.hasPermission(ADMIN);
        waiting.put(id, "");
        boolean taken = core.submit(() -> {
            String request;
            try {
                request = rewards.request(nick);
            } catch (IOException e) {
                getLogger().severe("Nie można zapisać pliku z nagrodami: " + e);
                finish(player, "", Answer.of(Answer.Result.ERROR));
                return;
            }
            if (waiting.replace(id, request) == null) {
                return; // gracz już wyszedł
            }
            if (!viaProxy) {
                finish(player, request, core.claim(nick, "", request));
                return;
            }
            askProxy(player, request, () -> link.claim(id, request, admin));
        });
        if (!taken) {
            waiting.remove(id);
            say(player, settings().message("error"));
        }
    }

    /** Czy proxy zgłosiło nasz kanał. Bez tego wiadomość trafiłaby do klienta gry. */
    private static boolean hasProxy(Player player) {
        return player.getListeningPluginChannels().contains(Wire.CHANNEL);
    }

    @Override
    public void onPluginMessageReceived(String channel, Player player, byte[] raw) {
        if (!core.config().behindProxy || !channel.equals(Wire.CHANNEL)) {
            return;
        }
        ProxyLink.Reply reply = link.read(raw, player.getUniqueId());
        if (reply == null) {
            return;
        }
        if (reply.trusted) {
            tasks.console(this::updatePlaceholders);
        }
        switch (reply.type) {
            case "claim":
                finish(player, reply.request, reply.answer == null ? Answer.of(Answer.Result.ERROR) : reply.answer);
                break;
            case "link":
                connected(player, reply.request, reply.link == null ? LinkCode.of(LinkCode.Result.ERROR) : reply.link);
                break;
            case "player":
                if (placeholders != null) {
                    placeholders.update(player.getUniqueId(), reply.player);
                }
                break;
            case "reload":
                if (reply.trusted && reply.error.isEmpty()) {
                    reloaded(player, reply.took);
                } else {
                    say(player, "&cProxy nie przeładowało ustawień, zostały poprzednie. Szczegóły są w konsoli proxy.");
                }
                break;
            default:
                // "hello" przyniosło same ustawienia
        }
    }

    private void finish(Player player, String request, Answer answer) {
        UUID id = player.getUniqueId();
        if (!waiting.remove(id, request)) {
            return; // nikt już na to nie czeka
        }
        if (answer.result == Answer.Result.REDEEMED) {
            tasks.console(() -> reward(player, request, answer));
        } else {
            tasks.player(player, () -> tell(player, answer));
        }
    }

    /** Wątek konsoli. Gracza, który wyszedł, nagroda poczeka do następnej próby. */
    private void reward(Player player, String request, Answer answer) {
        if (!player.isOnline()) {
            return;
        }
        Settings config = settings();
        try {
            if (!rewards.finish(player.getName(), request, answer.votedAt)) {
                tell(player, new Answer(Answer.Result.ALREADY, answer.votedAt, answer.left, ""));
                return;
            }
        } catch (IOException e) {
            getLogger().severe("Nie można zapisać pliku z nagrodami: " + e);
            say(player, config.message("error"));
            return;
        }
        getLogger().info(player.getName() + " odbiera nagrodę za głos.");
        if (config.asOp) {
            run(config.rewards, player, Bukkit.getConsoleSender());
        } else {
            tasks.player(player, () -> run(config.rewards, player, player));
        }
        if (placeholders != null) {
            placeholders.voted(player.getUniqueId(), answer.left);
        }
        say(player, config.message("redeemed"));
    }

    private void run(List<String> commands, Player player, CommandSender as) {
        for (String command : commands) {
            String line = fill(player, command.replace("%player%", player.getName()));
            try {
                if (!Bukkit.dispatchCommand(as, line)) {
                    getLogger().warning("Serwer nie zna komendy z nagrody: " + line);
                }
            } catch (RuntimeException e) {
                getLogger().warning("Komenda z nagrody nie zadziałała: " + line + " (" + e + ")");
            }
        }
    }

    private void tell(Player player, Answer answer) {
        Settings config = settings();
        switch (answer.result) {
            case ALREADY:
                say(player, Text.time(config.message("already_redeemed"), answer.left));
                break;
            case NOT_VOTED:
                say(player, config.message("not_voted").replace("%link%", answer.voteUrl));
                break;
            case UNKNOWN_TOKEN:
                unknownToken(player);
                break;
            default:
                say(player, config.message("error"));
        }
    }

    private void unknownToken(Player player) {
        say(player, player.hasPermission(ADMIN)
                ? "<gray>Strona nie zna jeszcze tokenu tego serwera. Token jest w pliku " + (core.config().behindProxy ? "token.txt w folderze pluginu na proxy" : "plugins/SpisMC/token.txt")
                + ". Wklej go na spismc.pl, gdy dodajesz serwer."
                : settings().message("error"));
    }

    private void say(CommandSender to, String text) {
        if (text.trim().isEmpty()) {
            return; // pusty tekst w ustawieniach wyłącza wiadomość
        }
        String full = settings().message("prefix") + text;
        Chat.send(to, to instanceof Player ? fill((Player) to, full) : full);
    }

    private String fill(Player player, String text) {
        return placeholders == null ? text : Placeholders.fill(player, text);
    }

    // --- PlaceholderAPI ---

    /** Prosi o dane gracza. Zwraca false, gdy teraz się nie da i trzeba spróbować później. */
    boolean askInfo(Player player) {
        if (!core.config().behindProxy) {
            String nick = player.getName();
            UUID id = player.getUniqueId();
            return core.submit(() -> {
                Placeholders p = placeholders;
                if (p != null) {
                    p.update(id, core.player(nick));
                }
            });
        }
        if (!hasProxy(player) || !link.paired()) {
            return false;
        }
        tasks.player(player, () -> player.sendPluginMessage(this, Wire.CHANNEL, link.player(player.getUniqueId(), false)));
        return true;
    }
}
