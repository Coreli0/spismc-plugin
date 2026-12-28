package pl.spismc.plugin.bukkit;

import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import org.bukkit.Bukkit;
import pl.spismc.plugin.core.Core;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Odczytuje port z powitania na silnikach, które go nie podają pluginom (Spigot przed 1.19.4,
 * Paper przed 1.12.2). Podgląda pierwszy pakiet połączenia i niczego w nim nie zmienia.
 *
 * <p>Sięga do wnętrza serwera, ale tylko w tych starych wersjach, a one się już nie zmienią.
 * Gdy się nie uda, plugin działa dalej, a serwer może dodać administracja strony.
 */
final class HandshakeReader {
    private static final String NAME = "spismc";
    private static final int MAX_BYTES = 1024;

    private final Core core;
    private final List<Channel> servers = new ArrayList<>();

    HandshakeReader(Core core) {
        this.core = core;
    }

    void start() throws ReflectiveOperationException {
        Object server = Bukkit.getServer().getClass().getMethod("getServer").invoke(Bukkit.getServer());
        Object connection = null;
        for (Class<?> c = server.getClass(); c != null && connection == null; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (f.getType().getSimpleName().equals("ServerConnection")) {
                    f.setAccessible(true);
                    connection = f.get(server);
                }
            }
        }
        if (connection == null) {
            throw new NoSuchFieldException("ServerConnection");
        }
        for (Field f : connection.getClass().getDeclaredFields()) {
            if (!List.class.isAssignableFrom(f.getType())) {
                continue;
            }
            f.setAccessible(true);
            for (Object item : new ArrayList<>((List<?>) f.get(connection))) {
                if (item instanceof ChannelFuture) {
                    Channel channel = ((ChannelFuture) item).channel();
                    if (channel.pipeline().get(NAME) != null) {
                        channel.pipeline().remove(NAME); // po /reload
                    }
                    channel.pipeline().addFirst(NAME, new Acceptor());
                    servers.add(channel);
                }
            }
        }
        if (servers.isEmpty()) {
            throw new NoSuchFieldException("ChannelFuture");
        }
    }

    void stop() {
        for (Channel channel : servers) {
            if (channel.pipeline().get(NAME) != null) {
                channel.pipeline().remove(NAME);
            }
        }
        servers.clear();
    }

    private final class Acceptor extends ChannelInboundHandlerAdapter {
        @Override
        public void channelRead(ChannelHandlerContext ctx, Object message) {
            if (message instanceof Channel) {
                ((Channel) message).pipeline().addFirst(NAME, new Reader());
            }
            ctx.fireChannelRead(message);
        }

        @Override
        public boolean isSharable() {
            return true; // serwer może słuchać na kilku adresach
        }
    }

    private final class Reader extends ChannelInboundHandlerAdapter {
        private byte[] seen = new byte[0];

        @Override
        public void channelRead(ChannelHandlerContext ctx, Object message) {
            boolean done = true;
            if (message instanceof ByteBuf) {
                ByteBuf in = (ByteBuf) message;
                int more = Math.min(in.readableBytes(), MAX_BYTES - seen.length);
                byte[] all = Arrays.copyOf(seen, seen.length + more);
                in.getBytes(in.readerIndex(), all, seen.length, more); // kopia: serwer czyta to samo
                seen = all;
                int port = Handshake.statusPort(all);
                if (port >= 0) {
                    core.ping(port);
                }
                done = port != Handshake.INCOMPLETE || all.length >= MAX_BYTES;
            }
            ctx.fireChannelRead(message);
            if (done && ctx.pipeline().get(NAME) == this) {
                ctx.pipeline().remove(this);
            }
        }
    }
}
