package live.talk.app.services;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import live.talk.app.core.Changes;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * How the room used the companion tonight, for the usage slide before the questions: which features each phone
 * used, how each chat turn ended, and in which language. It keeps no message text, except the asks the companion
 * could not answer, which only the speaker reads and an AI model groups into ideas for the next version.
 */
@Service
public class Usage {
    public static final int MAX_ASK = 200, MAX_ASKS = 60;

    /** How a chat turn ended. */
    public enum Outcome { ANSWERED, UNANSWERED, BLOCKED, FAILED }

    public record Line(String label, int count) {}

    /** stopped: messages the guard stopped before any model read them. passed: rule-breaking messages the guard let
     * through, which reached the model and changed nothing, because code decides. */
    public record Guard(int stopped, int passed) {}

    /**
     * people: phones that used the companion. features: phones per feature, most used first. languages: messages per
     * language. asks: what it could not answer, newest first, for the speaker only.
     */
    public record Facts(int people, int messages, int taps, List<Line> features, List<Line> languages,
                        int unanswered, int blocked, int failed, List<String> asks) {}

    /** Each tool and card action, by the feature it belongs to. The menus, answers to a card and the like count as none. */
    static final Map<String, String> FEATURE = new HashMap<>();

    private static void feature(String label, String... names) {
        for (String n : names) FEATURE.put(n, label);
    }

    static {
        feature("Voting", "vote", "propose_vote", "current_poll", "results");
        feature("Questions to the speakers", "question", "propose_question");
        feature("The open question", "opinion", "propose_opinion");
        feature("Following the slides", "now", "slide", "explain", "catchup", "show_current_slide", "catch_me_up", "get_topic");
        feature("Tic-tac-toe", "game", "ttt", "ttt_new", "play_tic_tac_toe");
        feature("Weather", "weather", "show_weather");
        feature("About Acme", "company", "about", "company_info", "search_company", "contact", "contact_company", "meeting", "request_meeting");
        feature("Careers", "join", "join_company", "apply", "propose_application", "withdraw");
        feature("Programme and talks", "calendar", "show_talks", "sign_up", "propose_sign_up", "programme", "show_programme",
                "reserve", "reserve_workshop", "show_speakers");
        feature("Invoice demo", "invoice", "pay", "dispute", "explain_invoice", "propose_payment", "ask_partner_to_dispute");
        feature("Developer jokes", "dev_humour");
        feature("Demo store", "store", "cart", "cart_add", "cart_set", "checkout", "orders", "track",
                "show_store", "add_to_cart", "show_cart", "propose_order", "track_order");
        feature("Under the hood", "show_my_trace", "mcp");
    }

    private static final Map<String, String> LANGUAGE = Map.of("en", "English", "fr", "French", "ar", "Arabic");

    private final JdbcClient db;
    private final SlideHints hints;
    private final Changes changes;

    public Usage(JdbcClient db, SlideHints hints, Changes changes) {
        this.db = db;
        this.hints = hints;
        this.changes = changes;
    }

    /** A card tapped on a phone. */
    public void tap(String session, String action) {
        if (FEATURE.containsKey(action) || action.equals("welcome") || action.equals("menu"))
            insert(session, "tap", action, null, null);
        hints.record(session, List.of(action));
    }

    /** A chat turn: how it ended, the language of the phone, the tools it used, and the message only if unanswered. */
    public void chat(String session, String lang, Outcome outcome, List<String> tools, String message) {
        String language = lang == null ? null : LANGUAGE.get(lang);
        String ask = outcome == Outcome.UNANSWERED && message != null
                ? message.strip().substring(0, Math.min(MAX_ASK, message.strip().length())) : null;
        insert(session, "chat", outcome.name().toLowerCase(), language, ask);
        for (String tool : new HashSet<>(tools)) if (FEATURE.containsKey(tool)) insert(session, "tool", tool, null, null);
        hints.record(session, tools);
        // the counter on the guardrail slide moves at once
        if (outcome == Outcome.BLOCKED) changes.bump();
    }

    /** A message that tried to break the rules got past the guard: the model read it, and code still decided. */
    public void attempt(String session) {
        insert(session, "attempt", "passed", null, null);
        changes.bump();
    }

    /** The live counter on the guardrail slide. */
    public Guard guard() {
        return new Guard(outcome("blocked"), count("SELECT COUNT(*) FROM usage_log WHERE kind = 'attempt'"));
    }

    private void insert(String session, String kind, String name, String lang, String ask) {
        db.sql("INSERT INTO usage_log (session_id, kind, name, lang, ask, at) VALUES (?, ?, ?, ?, ?, ?)")
                .params(session, kind, name, lang, ask, System.currentTimeMillis()).update();
    }

    public Facts facts() {
        int people = count("SELECT COUNT(DISTINCT session_id) FROM usage_log");
        int messages = count("SELECT COUNT(*) FROM usage_log WHERE kind = 'chat'");
        int taps = count("SELECT COUNT(*) FROM usage_log WHERE kind = 'tap' AND name NOT IN ('welcome', 'menu')");
        // a feature counts each phone once, whether it got there by a tap or by asking
        Map<String, Set<String>> phones = new HashMap<>();
        db.sql("SELECT DISTINCT name, session_id FROM usage_log WHERE kind IN ('tap', 'tool')")
                .query((rs, i) -> new String[] {rs.getString(1), rs.getString(2)}).list()
                .forEach(r -> {
                    String label = FEATURE.get(r[0]);
                    if (label != null) phones.computeIfAbsent(label, k -> new HashSet<>()).add(r[1]);
                });
        List<Line> features = new ArrayList<>();
        phones.forEach((label, who) -> features.add(new Line(label, who.size())));
        features.sort(Comparator.comparingInt(Line::count).reversed().thenComparing(Line::label));
        List<Line> languages = db.sql("SELECT lang, COUNT(*) FROM usage_log WHERE kind = 'chat' AND lang IS NOT NULL "
                        + "GROUP BY lang ORDER BY COUNT(*) DESC, lang")
                .query((rs, i) -> new Line(rs.getString(1), rs.getInt(2))).list();
        List<String> asks = db.sql("SELECT ask FROM usage_log WHERE ask IS NOT NULL ORDER BY id DESC LIMIT ?")
                .param(MAX_ASKS).query(String.class).list();
        return new Facts(people, messages, taps, features, languages, outcome("unanswered"), outcome("blocked"),
                outcome("failed"), asks);
    }

    private int outcome(String name) {
        return db.sql("SELECT COUNT(*) FROM usage_log WHERE kind = 'chat' AND name = ?").param(name).query(Integer.class).single();
    }

    private int count(String sql) {
        return db.sql(sql).query(Integer.class).single();
    }

    /** Forgets the night, for a rehearsal or a new talk. */
    public void clear() {
        db.sql("DELETE FROM usage_log").update();
        hints.clear();
    }
}
