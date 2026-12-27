package pl.spismc.plugin.bukkit;

import me.clip.placeholderapi.PlaceholderAPI;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import pl.spismc.plugin.core.PlayerInfo;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Placeholdery %spismc_...%. Klasa ładuje się tylko, gdy jest PlaceholderAPI. */
public final class Placeholders extends PlaceholderExpansion {
    private static final class Entry {
        volatile PlayerInfo info;
        volatile long asked;
    }

    private final BukkitPlugin plugin;
    private final Map<UUID, Entry> cache = new ConcurrentHashMap<>();

    Placeholders(BukkitPlugin plugin) {
        this.plugin = plugin;
    }

    static String fill(Player player, String text) {
        return PlaceholderAPI.setPlaceholders(player, text);
    }

    @Override
    public String getIdentifier() {
        return "spismc";
    }

    @Override
    public String getAuthor() {
        return "SpisMC";
    }

    @Override
    public String getVersion() {
        return plugin.getDescription().getVersion();
    }

    @Override
    public boolean persist() {
        return true; // zostaje po /papi reload
    }

    @Override
    public String onPlaceholderRequest(Player player, String name) {
        if (player == null) {
            return "";
        }
        PlayerInfo info = info(player);
        long left = info == null ? 0 : Math.max(0, info.next - System.currentTimeMillis() / 1000);
        switch (name) {
            case "votes":
                return info == null ? "0" : String.valueOf(info.votes);
            case "voted":
                return left > 0 ? "tak" : "nie";
            case "next":
                return String.format("%02d:%02d:%02d", left / 3600, left / 60 % 60, left % 60);
            default:
                return null;
        }
    }

    /** Zwraca ostatnie znane dane i w razie potrzeby prosi w tle o świeże. */
    private PlayerInfo info(Player player) {
        Entry e = cache.computeIfAbsent(player.getUniqueId(), id -> new Entry());
        long now = System.currentTimeMillis();
        long keep = Math.max(60, Bukkit.getOnlinePlayers().size() / 4) * 1000L;
        if (now - e.asked > keep && plugin.askInfo(player)) {
            e.asked = now;
        }
        return e.info;
    }

    /** Pobiera dane zaraz po wejściu, żeby były gotowe, zanim ktoś ich użyje. */
    void prepare(Player player) {
        info(player);
    }

    void update(UUID player, PlayerInfo info) {
        Entry e = cache.get(player);
        if (e != null && info != null) {
            e.info = info;
        }
    }

    /** Gracz właśnie odebrał nagrodę: czas znamy od razu, a liczbę głosów trzeba odświeżyć. */
    void voted(UUID player, long left) {
        Entry e = cache.computeIfAbsent(player, id -> new Entry());
        e.info = new PlayerInfo(e.info == null ? 1 : e.info.votes, System.currentTimeMillis() / 1000 + left);
        e.asked = 0;
    }

    void forget(UUID player) {
        cache.remove(player);
    }
}
