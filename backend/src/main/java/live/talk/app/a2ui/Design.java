package live.talk.app.a2ui;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Map;

/**
 * One design language for every card on the phone, whoever made it: this server's own cards, the screens the
 * model designs, and cards embedded in them. Every button and option gets an icon from what it does, and an
 * emoji at the start of a label becomes that icon instead. The phone draws the icon names from one icon set.
 */
final class Design {
    private Design() {}

    /** The icon for each action a button or an option can send. */
    static final Map<String, String> ICONS = Map.ofEntries(
            Map.entry("about", "mic"), Map.entry("menu", "menu"), Map.entry("now", "pin"), Map.entry("slide", "slide"),
            Map.entry("explain", "spark"), Map.entry("catchup", "history"), Map.entry("weather", "sun"),
            Map.entry("calendar", "calendar"), Map.entry("programme", "calendar"), Map.entry("reserve", "reserve"),
            Map.entry("company", "building"), Map.entry("join", "work"), Map.entry("contact", "mail"), Map.entry("mcp", "plug"),
            Map.entry("invoice", "invoice"), Map.entry("results", "chart"), Map.entry("pay", "pay"),
            Map.entry("question", "chat"), Map.entry("opinion", "chat"), Map.entry("ask", "chat"), Map.entry("compose", "chat"),
            Map.entry("apply", "send"), Map.entry("attach", "clip"), Map.entry("sign_up", "ticket"), Map.entry("withdraw", "cancel"),
            Map.entry("meeting", "mail"), Map.entry("store", "bag"), Map.entry("cart", "bag"), Map.entry("checkout", "pay"),
            Map.entry("orders", "box"), Map.entry("track", "truck"),
            Map.entry("dispute", "dispute"), Map.entry("game", "game"), Map.entry("ttt_new", "retry"), Map.entry("tovote", "vote"),
            Map.entry("confirm", "check"), Map.entry("decline", "cancel"), Map.entry("cancel", "cancel"));

    /** Marks the server's older labels started with, and the icon each one stands for. */
    private static final Map<String, String> MARKS = Map.of("⏪", "history", "✨", "spark", "📍", "pin", "✦", "spark");

    static void dress(ObjectNode component) {
        String type = component.path("component").asText();
        if (!type.equals("Button") && !type.equals("VoteOption")) return;
        if (component.path("label").isTextual()) {
            String label = component.path("label").asText();
            for (Map.Entry<String, String> mark : MARKS.entrySet())
                if (label.startsWith(mark.getKey())) {
                    component.put("label", label.substring(mark.getKey().length()).replaceFirst("^[\\uFE0F\\s]+", ""));
                    if (!component.has("icon")) component.put("icon", mark.getValue());
                }
        }
        if (component.has("icon")) return;
        String icon = ICONS.get(component.path("action").path("event").path("name").asText());
        // a vote's options keep their own marks (the model's emoji or the option's number)
        if (icon != null && !(type.equals("VoteOption") && "vote".equals(component.path("action").path("event").path("name").asText())))
            component.put("icon", icon);
    }
}
