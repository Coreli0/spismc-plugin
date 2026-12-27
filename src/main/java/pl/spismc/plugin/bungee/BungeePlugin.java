package pl.spismc.plugin.bungee;

import net.md_5.bungee.api.CommandSender;
import net.md_5.bungee.api.ServerPing;
import net.md_5.bungee.api.chat.TextComponent;
import net.md_5.bungee.api.connection.ProxiedPlayer;
import net.md_5.bungee.api.connection.Server;
import net.md_5.bungee.api.event.PluginMessageEvent;
import net.md_5.bungee.api.event.ProxyPingEvent;
import net.md_5.bungee.api.plugin.Command;
import net.md_5.bungee.api.plugin.Listener;
import net.md_5.bungee.api.plugin.Plugin;
import net.md_5.bungee.event.EventHandler;
import net.md_5.bungee.event.EventPriority;
import pl.spismc.plugin.core.Core;
import pl.spismc.plugin.core.Log;
import pl.spismc.plugin.core.Wire;

import java.io.IOException;
import java.net.InetSocketAddress;

/** BungeeCord i Waterfall. */
public final class BungeePlugin extends Plugin implements Listener {
    private Core core;

    @Override
    public void onEnable() {
        core = new Core(getDataFolder().toPath(), new Log() {
            @Override
            public void info(String text) {
                getLogger().info(text);
            }

            @Override
            public void warn(String text) {
                getLogger().warning(text);
            }
        }, getDescription().getVersion(), true);
        // Kanał rejestrujemy zawsze, także po błędzie: gracze nie mogą nim pisać do serwerów.
        getProxy().registerChannel(Wire.CHANNEL);
        getProxy().getPluginManager().registerListener(this, this);
        try {
            core.load();
        } catch (IOException e) {
            getLogger().severe("Popraw to i wpisz /spismcproxy reload: " + e.getMessage());
        }
        getProxy().getPluginManager().registerCommand(this, new Command("spismcproxy", "spismc.admin") {
            @Override
            public void execute(CommandSender sender, String[] args) {
                sender.sendMessage(new TextComponent(core.proxyCommand(args)));
            }
        });
    }

    @Override
    public void onDisable() {
        core.close();
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPing(ProxyPingEvent event) {
        InetSocketAddress host = event.getConnection().getVirtualHost();
        String proof = core.proof(host == null ? -1 : host.getPort());
        ServerPing ping = event.getResponse();
        if (proof != null && ping != null) {
            ping.setDescriptionComponent(new TextComponent(proof));
            event.setResponse(ping);
        }
    }

    @EventHandler
    public void onMessage(PluginMessageEvent event) {
        if (!event.getTag().equals(Wire.CHANNEL)) {
            return;
        }
        event.setCancelled(true); // ani gracz do serwera, ani serwer do gracza
        if (event.getSender() instanceof Server && event.getReceiver() instanceof ProxiedPlayer) {
            Server server = (Server) event.getSender();
            String nick = ((ProxiedPlayer) event.getReceiver()).getName();
            core.answer(event.getData(), nick, server.getInfo().getName(), raw -> server.sendData(Wire.CHANNEL, raw));
        }
    }
}
