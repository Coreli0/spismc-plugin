package pl.spismc.plugin.bukkit;

import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.function.Consumer;

/** Główny wątek serwera. Folia ma ich wiele, więc tam komendy konsoli i gracza idą osobno. */
final class Tasks {
    private final Plugin plugin;
    private final boolean folia;

    Tasks(Plugin plugin) {
        this.plugin = plugin;
        boolean found;
        try {
            Class.forName("io.papermc.paper.threadedregions.RegionizedServer");
            found = true;
        } catch (ClassNotFoundException e) {
            found = false;
        }
        folia = found;
    }

    void console(Runnable job) {
        if (!plugin.isEnabled()) {
            return;
        }
        if (!folia) {
            Bukkit.getScheduler().runTask(plugin, job);
            return;
        }
        try {
            Object scheduler = Server.class.getMethod("getGlobalRegionScheduler").invoke(Bukkit.getServer());
            method(scheduler, "org.bukkit.plugin.Plugin", "execute", 2).invoke(scheduler, plugin, job);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Wątek gracza. Gdy gracz już wyszedł, zadanie się nie wykona. */
    void player(Player player, Runnable job) {
        if (!plugin.isEnabled()) {
            return;
        }
        if (!folia) {
            Bukkit.getScheduler().runTask(plugin, job);
            return;
        }
        try {
            Object scheduler = Player.class.getMethod("getScheduler").invoke(player);
            Consumer<Object> task = ignored -> job.run();
            method(scheduler, "org.bukkit.plugin.Plugin", "run", 3).invoke(scheduler, plugin, task, null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Szuka metody w publicznym interfejsie, bo klasa z implementacją bywa niedostępna. */
    private static Method method(Object target, String first, String name, int count) throws NoSuchMethodException {
        for (Class<?> c = target.getClass(); c != null; c = c.getSuperclass()) {
            for (Class<?> type : c.getInterfaces()) {
                for (Method m : type.getMethods()) {
                    if (m.getName().equals(name) && m.getParameterCount() == count && m.getParameterTypes()[0].getName().equals(first)) {
                        return m;
                    }
                }
            }
        }
        throw new NoSuchMethodException(name);
    }
}
