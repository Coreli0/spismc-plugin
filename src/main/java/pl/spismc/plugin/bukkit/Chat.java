package pl.spismc.plugin.bukkit;

import net.md_5.bungee.chat.ComponentSerializer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import pl.spismc.plugin.core.Native;
import pl.spismc.plugin.core.Text;

/**
 * Wysyła tekst najlepszym sposobem, jaki ma dany silnik: Adventure z Papera, czat Spigota,
 * a na końcu zwykły tekst, który działa zawsze. Gdy któryś kiedyś zniknie, zadziała następny.
 */
final class Chat {
    private static final boolean RGB = supportsRgb();

    private Chat() {
    }

    static void send(CommandSender to, String message) {
        if (message.trim().isEmpty()) {
            return;
        }
        Text text = Text.parse(message);
        if (to instanceof Player && (Native.send(to, text.json(RGB)) || spigot((Player) to, text.json(RGB)))) {
            return;
        }
        to.sendMessage(text.legacy(RGB && to instanceof Player));
    }

    private static boolean spigot(Player to, String json) {
        try {
            to.spigot().sendMessage(ComponentSerializer.parse(json));
            return true;
        } catch (RuntimeException | LinkageError e) {
            return false;
        }
    }

    private static boolean supportsRgb() {
        try {
            net.md_5.bungee.api.ChatColor.class.getMethod("of", String.class); // od 1.16
            return true;
        } catch (NoSuchMethodException e) {
            return false;
        } catch (LinkageError e) {
            return true; // czat Spigota zniknął, czyli to nowy Paper
        }
    }
}
