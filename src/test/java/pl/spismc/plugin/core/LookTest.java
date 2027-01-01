package pl.spismc.plugin.core;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collection;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;

class LookTest {
    private static String textures(String skin) {
        return Base64.getEncoder().encodeToString(("{\"timestamp\":1,\"textures\":{\"SKIN\":{\"url\":\"http://textures.minecraft.net/texture/" + skin + "\"}}}").getBytes(StandardCharsets.UTF_8));
    }

    // Trzy kształty profilu: stary Bukkit i BungeeCord (getX), nowy authlib (x), lista z values().
    public static final class Old {
        public String getName() { return "textures"; }
        public String getValue() { return textures("aa"); }
    }

    public static final class New {
        public String name() { return "textures"; }
        public String value() { return textures("BB"); }
    }

    public static final class OldProfile {
        public Object[] getProperties() { return new Object[]{new Old()}; }
    }

    public static final class NewProfile {
        public Map2 properties() { return new Map2(); }
    }

    public static final class Map2 {
        public Collection<Object> values() { return Arrays.asList(new Object[]{new New()}); }
    }

    public static final class NoSkin {
        public Collection<Object> getProperties() { return Collections.emptyList(); }
    }

    @Test
    void everyEngine() {
        assertEquals("aa", Look.of(new OldProfile()).skin);
        assertEquals("bb", Look.of(new NewProfile()).skin);
        assertEquals("", Look.of(new NewProfile()).cape);
        assertEquals("", Look.of(new NoSkin()).skin);
        assertNull(Look.of("coś innego"));
    }
}
