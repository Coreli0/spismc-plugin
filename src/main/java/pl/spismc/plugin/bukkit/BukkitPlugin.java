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
import pl.spismc.plugin.core.Config;
import pl.spismc.plugin.core.Core;
import pl.spismc.plugin.core.Log;
import pl.spismc.plugin.core.Rewards;
import pl.spismc.plugin.core.Wire;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Paper, Spigot, Purpur, Folia i inne pochodne Bukkita. */
public final class BukkitPlugin extends JavaPlugin implements Listener, PluginMessageListener {
    private static final String ADMIN = "spismc.admin";
    private static final long PAUSE = 2_000;       // przerwa między komendami jednego gracza
    private static final int PROXY_TIMEOUT = 20;   // sekundy, dłużej niż proxy czeka na API

    private Core core;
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
            core.load();
        } catch (IOException e) {
            getLogger().severe("Plugin nie wystartował: " + e.getMessage());
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        getServer().getPluginManager().registerEvents(ping, this);
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getMessenger().registerOutgoingPluginChannel(this, Wire.CHANNEL);
        getServer().getMessenger().registerIncomingPluginChannel(this, Wire.CHANNEL, this);
        updatePlaceholders();
    }

    @Override
    public void onDisable() {
        if (placeholders != null) {
            placeholders.unregister();
            placeholders = null;
        }
        if (core != null) {
            core.close();
        }
    }

    private void updatePlaceholders() {
        boolean wanted = core.config().placeholders;
        if (wanted && placeholders == null) {
            if (!getServer().getPluginManager().isPluginEnabled("PlaceholderAPI")) {
                getLogger().warning("plugin_placeholders jest włączone, ale na serwerze nie ma PlaceholderAPI.");
                return;
            }
            Placeholders fresh = new Placeholders(this);
            fresh.register();
            placeholders = fresh;
        } else if (!wanted && placeholders != null) {
            placeholders.unregister();
            placeholders = null;
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        if (placeholders != null) {
            placeholders.prepare(event.getPlayer());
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
        } else if (name.equals("reload") && admin) {
            reload(sender);
        } else if (name.equals("weryfikuj") && admin) {
            verify(sender);
        } else {
            say(sender, admin ? "/spismc zaglosuj, /spismc reload, /spismc weryfikuj" : "/spismc zaglosuj");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            for (String name : sender.hasPermission(ADMIN) ? new String[]{"zaglosuj", "reload", "weryfikuj"} : new String[]{"zaglosuj"}) {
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
        say(sender, core.config().message("reload").replace("%s", (System.nanoTime() - start) / 1_000_000 + " ms"));
    }

    private void verify(CommandSender sender) {
        if (core.config().proxyMode) {
            if (!(sender instanceof Player)) {
                say(sender, "Token jest na proxy. Wpisz tam /spismcproxy weryfikuj.");
            } else if (hasProxy((Player) sender)) {
                ((Player) sender).sendPluginMessage(this, Wire.CHANNEL, Wire.askVerify());
                say(sender, "Przez 10 minut MOTD proxy pokazuje kod dla spismc.pl. Dodaj teraz serwer albo zmień jego adres w panelu.");
            } else {
                say(sender, "&cNa proxy nie ma pluginu SpisMC.");
            }
            return;
        }
        try {
            core.verify();
            say(sender, "Przez 10 minut MOTD pokazuje kod dla spismc.pl. Token jest w pliku " + core.tokenFile().toString().replace('\\', '/'));
        } catch (IOException e) {
            getLogger().warning(e.getMessage());
            say(sender, "&cNie udało się. Szczegóły są w konsoli.");
        }
    }

    // --- odbieranie nagrody ---

    private void vote(Player player) {
        UUID id = player.getUniqueId();
        long now = System.currentTimeMillis();
        Long last = lastUse.get(id);
        if (waiting.containsKey(id) || (last != null && now - last < PAUSE)) {
            say(player, "Poczekaj chwilę.");
            return;
        }
        lastUse.put(id, now);
        String nick = player.getName();
        if (!Core.canVote(nick)) {
            say(player, "Z tym nickiem nie da się głosować na SpisMC.");
            return;
        }
        boolean viaProxy = core.config().proxyMode;
        boolean proxyThere = hasProxy(player);
        if (viaProxy && !proxyThere) {
            getLogger().warning("proxy_mode jest włączone, ale na proxy nie ma pluginu SpisMC. Wrzuć tam ten sam plik jar.");
            say(player, core.config().message("error"));
            return;
        }
        if (!viaProxy && proxyThere) {
            getLogger().warning("Na proxy jest plugin SpisMC, a tutaj proxy_mode ma wartość false. Zmień na true i wpisz /spismc reload.");
        }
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
            tasks.player(player, () -> player.sendPluginMessage(this, Wire.CHANNEL, Wire.askClaim(request)));
            core.later(() -> {
                if (waiting.remove(id, request)) {
                    getLogger().warning("Plugin na proxy nie odpowiedział.");
                    tasks.player(player, () -> say(player, core.config().message("error")));
                }
            }, PROXY_TIMEOUT);
        });
        if (!taken) {
            waiting.remove(id);
            say(player, core.config().message("error"));
        }
    }

    /** Czy proxy zgłosiło nasz kanał. Bez tego wiadomość trafiłaby do klienta gry. */
    private static boolean hasProxy(Player player) {
        return player.getListeningPluginChannels().contains(Wire.CHANNEL);
    }

    @Override
    public void onPluginMessageReceived(String channel, Player player, byte[] raw) {
        // Klient nie podszyje się pod proxy: plugin na proxy zatrzymuje ten kanał od graczy.
        if (!core.config().proxyMode || !channel.equals(Wire.CHANNEL)) {
            return;
        }
        Wire wire = Wire.read(raw);
        if (wire == null) {
            return;
        }
        if (wire.player != null && placeholders != null) {
            placeholders.update(player.getUniqueId(), wire.player);
        }
        if (wire.answer != null) {
            finish(player, wire.request, wire.answer);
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
        Config config = core.config();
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
        Config config = core.config();
        switch (answer.result) {
            case ALREADY:
                say(player, config.message("already_redeemed")
                        .replace("%h", String.valueOf(answer.left / 3600))
                        .replace("%m", String.valueOf(answer.left / 60 % 60))
                        .replace("%s", String.valueOf(answer.left % 60)));
                break;
            case NOT_VOTED:
                say(player, config.message("not_voted").replace("%link%", answer.voteUrl));
                break;
            case UNKNOWN_TOKEN:
                say(player, player.hasPermission(ADMIN)
                        ? "Strona nie zna jeszcze tokenu tego serwera. Token jest w pliku " + (config.proxyMode ? "token.txt w folderze pluginu na proxy" : "plugins/SpisMC/token.txt")
                        + ". Wklej go na spismc.pl, gdy dodajesz serwer."
                        : config.message("error"));
                break;
            default:
                say(player, config.message("error"));
        }
    }

    private void say(CommandSender to, String text) {
        if (text.trim().isEmpty()) {
            return; // pusty tekst w ustawieniach wyłącza wiadomość
        }
        String full = core.config().message("prefix") + text;
        Chat.send(to, to instanceof Player ? fill((Player) to, full) : full);
    }

    private String fill(Player player, String text) {
        return placeholders == null ? text : Placeholders.fill(player, text);
    }

    // --- PlaceholderAPI ---

    /** Prosi o dane gracza. Zwraca false, gdy teraz się nie da i trzeba spróbować później. */
    boolean askInfo(Player player) {
        if (!core.config().proxyMode) {
            String nick = player.getName();
            UUID id = player.getUniqueId();
            return core.submit(() -> {
                Placeholders p = placeholders;
                if (p != null) {
                    p.update(id, core.player(nick));
                }
            });
        }
        if (!hasProxy(player)) {
            return false;
        }
        tasks.player(player, () -> player.sendPluginMessage(this, Wire.CHANNEL, Wire.askPlayer("")));
        return true;
    }
}
