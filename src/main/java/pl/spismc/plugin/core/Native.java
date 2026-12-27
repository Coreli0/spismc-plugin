package pl.spismc.plugin.core;

import java.lang.reflect.Method;

/**
 * Teksty Adventure wbudowane w Papera i Velocity. Przez refleksję, bo Spigot ich nie ma,
 * a własna kopia biblioteki w tym pluginie to dla Javy zupełnie inne klasy.
 */
public final class Native {
    // Sklejone w trakcie działania: pakowanie jara zmienia nazwy pakietów także w stałych tekstowych.
    private static final String PACKAGE = String.join(".", "net", "kyori", "adventure") + ".";

    private Native() {
    }

    /** Wysyła tekst graczowi. Zwraca false, gdy ten silnik tego nie potrafi. */
    public static boolean send(Object player, String json) {
        try {
            Class<?> audience = Class.forName(PACKAGE + "audience.Audience", false, player.getClass().getClassLoader());
            if (!audience.isInstance(player)) {
                return false;
            }
            ClassLoader loader = audience.getClassLoader();
            Method send = audience.getMethod("sendMessage", Class.forName(PACKAGE + "text.Component", false, loader));
            send.invoke(player, component(loader, json));
            return true;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            return false;
        }
    }

    /** Woła builder.name(Component). */
    public static void set(Object builder, Class<?> type, String name, String plain) throws ReflectiveOperationException {
        ClassLoader loader = type.getClassLoader();
        Class<?> component = Class.forName(PACKAGE + "text.Component", false, loader);
        Object text = component.getMethod("text", String.class).invoke(null, plain);
        type.getMethod(name, component).invoke(builder, text);
    }

    private static Object component(ClassLoader loader, String json) throws ReflectiveOperationException {
        Class<?> type = Class.forName(PACKAGE + "text.serializer.gson.GsonComponentSerializer", true, loader);
        Object serializer = type.getMethod("gson").invoke(null);
        for (Method m : type.getMethods()) {
            if (m.getName().equals("deserialize") && m.getParameterCount() == 1 && m.getParameterTypes()[0].isInstance(json)) {
                return m.invoke(serializer, json);
            }
        }
        throw new NoSuchMethodException("deserialize");
    }
}
