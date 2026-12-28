package pl.spismc.plugin.bukkit;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.server.ServerListPingEvent;
import pl.spismc.plugin.core.Core;

import java.lang.reflect.Method;
import java.net.InetSocketAddress;

/** Odczytuje port z powitania. Samej odpowiedzi na ping nie zmienia. */
final class PingListener implements Listener {
    private static final int UNKNOWN = -1;

    private final Core core;
    private final Method client;      // Paper od 1.12.2
    private final Method virtualHost;
    private final Method hostname;    // Spigot od 1.19.4

    PingListener(Core core) {
        this.core = core;
        client = find("com.destroystokyo.paper.event.server.PaperServerListPingEvent", "getClient");
        virtualHost = find("com.destroystokyo.paper.network.NetworkClient", "getVirtualHost");
        hostname = find(ServerListPingEvent.class.getName(), "getHostname");
    }

    /** Czy ten silnik w ogóle podaje port. */
    boolean works() {
        return (client != null && virtualHost != null) || hostname != null;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPing(ServerListPingEvent event) {
        core.ping(port(event));
    }

    private int port(ServerListPingEvent event) {
        try {
            if (client != null && virtualHost != null && client.getDeclaringClass().isInstance(event)) {
                InetSocketAddress host = (InetSocketAddress) virtualHost.invoke(client.invoke(event));
                if (host != null) {
                    return host.getPort();
                }
            }
            if (hostname != null) {
                String host = (String) hostname.invoke(event); // "adres:port"
                return host == null ? UNKNOWN : Integer.parseInt(host.substring(host.lastIndexOf(':') + 1));
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            // traktujemy jak zwykły ping
        }
        return UNKNOWN;
    }

    private static Method find(String type, String method) {
        try {
            return Class.forName(type).getMethod(method);
        } catch (ReflectiveOperationException | LinkageError e) {
            return null;
        }
    }
}
