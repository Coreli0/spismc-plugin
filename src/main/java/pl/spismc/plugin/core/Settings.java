package pl.spismc.plugin.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** To, czego potrzebuje serwer z graczami: teksty i nagrody. Za proxy przychodzi stamtąd. */
public final class Settings {
    public final List<String> rewards;
    public final boolean asOp;
    public final boolean placeholders;
    private final Map<String, String> messages;

    Settings(Map<String, String> messages, List<String> rewards, boolean asOp, boolean placeholders) {
        this.messages = Collections.unmodifiableMap(new HashMap<>(messages));
        this.rewards = Collections.unmodifiableList(new ArrayList<>(rewards));
        this.asOp = asOp;
        this.placeholders = placeholders;
    }

    public String message(String key) {
        return messages.getOrDefault(key, "");
    }

    Settings withRewards(List<String> other) {
        return new Settings(messages, other, asOp, placeholders);
    }

    JsonObject json() {
        JsonObject texts = new JsonObject();
        messages.forEach(texts::addProperty);
        JsonArray commands = new JsonArray();
        rewards.forEach(commands::add);
        JsonObject o = new JsonObject();
        o.add("messages", texts);
        o.add("rewards", commands);
        o.addProperty("asOp", asOp);
        o.addProperty("placeholders", placeholders);
        return o;
    }

    static Settings of(JsonObject o) {
        Map<String, String> messages = new HashMap<>();
        for (Map.Entry<String, JsonElement> e : o.getAsJsonObject("messages").entrySet()) {
            messages.put(e.getKey(), e.getValue().getAsString());
        }
        List<String> rewards = new ArrayList<>();
        for (JsonElement e : o.getAsJsonArray("rewards")) {
            rewards.add(e.getAsString());
        }
        return new Settings(messages, rewards, o.get("asOp").getAsBoolean(), o.get("placeholders").getAsBoolean());
    }
}
