package live.talk.app.services;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import live.talk.app.core.Changes;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * A live hint on the big screen when several phones ask the companion about the same thing during one slide: "4 of
 * you asked the companion to explain this slide". It counts phones by what they used (a card's action or the
 * agent's tool), never by what they typed, so no message text is kept and nothing anyone wrote reaches the screen.
 * The counts start again on every new slide.
 */
@Service
public class SlideHints {
    /** slide: the slide this hint belongs to. people: phones that asked. line: the words on the screen. */
    public record Hint(int slide, String topic, int people, String line) {}

    private static final String EXPLAIN = "explain", CATCHUP = "catchup";
    private static final Map<String, String> TOPIC = new HashMap<>();

    static {
        for (String n : new String[] {"explain", "get_topic", "show_current_slide"}) TOPIC.put(n, EXPLAIN);
        for (String n : new String[] {"catchup", "catch_me_up"}) TOPIC.put(n, CATCHUP);
        // looking at a slide on the phone is following the talk, not asking about it
        for (String n : new String[] {"now", "slide"}) TOPIC.put(n, null);
    }

    private final DeckService deck;
    private final Changes changes;
    private final int least;
    private int slide = -1;
    private final Map<String, Set<String>> asked = new HashMap<>();
    private Hint hint;

    public SlideHints(DeckService deck, Changes changes, @Value("${app.hints.least:3}") int least) {
        this.deck = deck;
        this.changes = changes;
        this.least = Math.max(2, least);
    }

    /** A phone used these cards or tools: counted once per topic on the slide on screen now. */
    public synchronized void record(String session, Collection<String> names) {
        follow();
        boolean grew = false;
        for (String name : new HashSet<>(names)) {
            String topic = TOPIC.containsKey(name) ? TOPIC.get(name) : Usage.FEATURE.get(name);
            if ("Under the hood".equals(topic)) topic = null; // the trace is about the app, not the slide
            if (topic != null) grew |= asked.computeIfAbsent(topic, k -> new HashSet<>()).add(session);
        }
        if (grew) update();
    }

    /** The hint for the slide on screen, or null when fewer than a few phones asked about the same thing. */
    public synchronized Hint hint() {
        follow();
        return hint;
    }

    public synchronized void clear() {
        asked.clear();
        hint = null;
        changes.bump();
    }

    /** A new slide starts its own count. */
    private void follow() {
        int now = deck.position().slide();
        if (now == slide) return;
        slide = now;
        asked.clear();
        hint = null;
    }

    private void update() {
        String top = null;
        int people = 0;
        for (var e : asked.entrySet()) {
            // explaining this slide wins a tie: it is the hint most worth the speaker's attention
            if (e.getValue().size() > people || (e.getValue().size() == people && EXPLAIN.equals(e.getKey()))) {
                top = e.getKey();
                people = e.getValue().size();
            }
        }
        Hint next = people < least ? null : new Hint(slide, top, people, line(top, people));
        if (next == null ? hint != null : !next.equals(hint)) {
            hint = next;
            changes.bump();
        }
    }

    static String line(String topic, int people) {
        return switch (topic) {
            case EXPLAIN -> people + " of you asked the companion to explain this slide";
            case CATCHUP -> people + " of you asked the companion to catch you up";
            default -> people + " of you are asking the companion about: " + topic;
        };
    }
}
