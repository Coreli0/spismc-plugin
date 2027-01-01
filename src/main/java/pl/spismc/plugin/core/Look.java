package pl.spismc.plugin.core;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;

/** Skin i peleryna, z którymi gracz wszedł do gry. Strona porównuje je z ostatnio zapisanymi. */
public final class Look {
    /** Skróty z adresów textures.minecraft.net. Puste: domyślny skin albo brak peleryny. */
    final String skin;
    final String cape;

    private Look(String skin, String cape) {
        this.skin = skin;
        this.cape = cape;
    }

    /** @return null, gdy silnik podał coś, czego nie rozumiemy */
    public static Look of(Object profile) {
        try {
            String textures = textures(profile);
            if (textures.isEmpty()) {
                return new Look("", "");
            }
            String json = new String(Base64.getDecoder().decode(textures), StandardCharsets.UTF_8);
            JsonObject list = JsonParser.parseString(json).getAsJsonObject().getAsJsonObject("textures");
            return new Look(hash(list, "SKIN"), hash(list, "CAPE"));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return null;
        }
    }

    private static String hash(JsonObject list, String name) {
        if (list == null || !list.has(name)) {
            return "";
        }
        String url = list.getAsJsonObject(name).get("url").getAsString();
        return url.substring(url.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
    }

    /**
     * Wyjmuje tekst "textures" z profilu gracza. Każdy silnik ma własną klasę profilu,
     * a jej metody nazywają się getX albo x, zależnie od wersji gry.
     */
    private static String textures(Object profile) throws ReflectiveOperationException {
        Object list = get(profile, "properties");
        if (list == null) {
            return "";
        }
        Iterable<?> properties;
        if (list.getClass().isArray()) {
            List<Object> copy = new ArrayList<>();
            for (int i = 0; i < Array.getLength(list); i++) {
                copy.add(Array.get(list, i));
            }
            properties = copy;
        } else {
            properties = (Iterable<?>) (list instanceof Iterable ? list : list.getClass().getMethod("values").invoke(list));
        }
        for (Object p : properties) {
            if ("textures".equals(get(p, "name"))) {
                return String.valueOf(get(p, "value"));
            }
        }
        return "";
    }

    private static Object get(Object from, String name) throws ReflectiveOperationException {
        Method m;
        try {
            m = from.getClass().getMethod("get" + Character.toUpperCase(name.charAt(0)) + name.substring(1));
        } catch (NoSuchMethodException e) {
            m = from.getClass().getMethod(name);
        }
        return m.invoke(from);
    }
}
