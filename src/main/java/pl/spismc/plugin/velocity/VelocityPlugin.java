package pl.spismc.plugin.velocity;

import com.google.inject.Inject;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.PostOrder;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.event.proxy.ProxyPingEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.plugin.PluginContainer;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import com.velocitypowered.api.proxy.server.ServerPing;
import org.slf4j.Logger;
import pl.spismc.plugin.core.Core;
import pl.spismc.plugin.core.Log;
import pl.spismc.plugin.core.Native;
import pl.spismc.plugin.core.Wire;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Path;

/** Velocity. Opis pluginu jest w velocity-plugin.json. */
public final class VelocityPlugin {
    private static final MinecraftChannelIdentifier CHANNEL = MinecraftChannelIdentifier.from(Wire.CHANNEL);

    private final ProxyServer proxy;
    private final Logger logger;
    private final Core core;

    @Inject
    public VelocityPlugin(ProxyServer proxy, Logger logger, PluginContainer container, @DataDirectory Path dir) {
        this.proxy = proxy;
        this.logger = logger;
        core = new Core(dir, new Log() {
            @Override
            public void info(String text) {
                logger.info(text);
            }

            @Override
            public void warn(String text) {
                logger.warn(text);
            }
        }, container.getDescription().getVersion().orElse("?"), true);
    }

    @Subscribe
    public void onStart(ProxyInitializeEvent event) {
        // Kanał rejestrujemy zawsze, także po błędzie: gracze nie mogą nim pisać do serwerów.
        proxy.getChannelRegistrar().register(CHANNEL);
        try {
            core.load();
        } catch (IOException e) {
            logger.error("Popraw to i wpisz /spismcproxy reload: {}", e.getMessage());
        }
        proxy.getCommandManager().register("spismcproxy", new SimpleCommand() {
            @Override
            public void execute(Invocation invocation) {
                invocation.source().sendPlainMessage(core.proxyCommand(invocation.arguments()));
            }

            @Override
            public boolean hasPermission(Invocation invocation) {
                return invocation.source().hasPermission("spismc.admin");
            }
        });
    }

    @Subscribe
    public void onStop(ProxyShutdownEvent event) {
        core.close();
    }

    @Subscribe(order = PostOrder.LAST)
    public void onPing(ProxyPingEvent event) {
        String proof = core.proof(event.getConnection().getVirtualHost().map(InetSocketAddress::getPort).orElse(-1));
        if (proof == null) {
            return;
        }
        ServerPing.Builder ping = event.getPing().asBuilder();
        try {
            Native.set(ping, ServerPing.Builder.class, "description", proof);
            event.setPing(ping.build());
        } catch (ReflectiveOperationException e) {
            logger.warn("Nie udało się pokazać kodu w MOTD", e);
        }
    }

    @Subscribe
    public void onMessage(PluginMessageEvent event) {
        if (!event.getIdentifier().getId().equals(Wire.CHANNEL)) {
            return;
        }
        event.setResult(PluginMessageEvent.ForwardResult.handled()); // ani gracz do serwera, ani serwer do gracza
        if (event.getSource() instanceof ServerConnection) {
            ServerConnection server = (ServerConnection) event.getSource();
            core.answer(event.getData(), server.getPlayer().getUsername(), server.getServerInfo().getName(),
                    raw -> server.sendPluginMessage(CHANNEL, raw));
        }
    }
}
