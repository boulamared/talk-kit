package live.talk.app.services;

import java.util.List;
import live.talk.app.core.Changes;
import live.talk.app.core.Pending;
import live.talk.app.core.RuleException;
import live.talk.app.core.Trace;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * The one open question at the end of the first part: short answers from the room, kept until the speaker
 * decides what to do with them. Raw answers are never published; only what the speaker approves is.
 */
@Service
public class Opinions {
    public static final int MIN = 8, MAX = 200, PER_PERSON = 2;
    public static final String ID = "o1";
    public static final String KICKER = "Your turn · Agile teams";
    public static final String QUESTION = "Coding agents and AI agents are joining the team. What should change in how agile teams work? Answer in one sentence.";

    public record State(String id, String k, String q, boolean open, int count) {}

    public record Entry(long id, String text) {}

    private final JdbcClient db;
    private final Trace trace;
    private final Changes changes;
    private volatile boolean open;

    public Opinions(JdbcClient db, Trace trace, Changes changes) {
        this.db = db;
        this.trace = trace;
        this.changes = changes;
    }

    public State state() {
        return new State(ID, KICKER, QUESTION, open, count());
    }

    public void setOpen(boolean on) {
        open = on;
        trace.log("OpinionService", on ? "open_question" : "close_question", true);
        changes.bump();
    }

    public Pending.Opinion propose(String sessionId, String raw) {
        String text = raw == null ? "" : raw.strip().replaceAll("\\s+", " ");
        String refusal = refusal(sessionId, text);
        trace.log("OpinionService", "propose_opinion", refusal == null);
        if (refusal != null) throw new RuleException(refusal);
        return new Pending.Opinion(text);
    }

    public synchronized void commit(String sessionId, Pending.Opinion opinion) {
        String refusal = refusal(sessionId, opinion.text());
        if (refusal == null) {
            db.sql("INSERT INTO opinion (session_id, text, at) VALUES (?, ?, ?)")
                    .params(sessionId, opinion.text(), System.currentTimeMillis()).update();
            changes.bump();
        }
        trace.log("OpinionService", "commit_opinion", refusal == null);
        if (refusal != null) throw new RuleException(refusal);
    }

    private String refusal(String sessionId, String text) {
        if (!open) return "The question is not open right now.";
        int length = text.codePointCount(0, text.length());
        if (length < MIN) return "Say a little more (min " + MIN + " characters).";
        if (length > MAX) return "Keep it to one sentence (max " + MAX + " characters).";
        int mine = db.sql("SELECT COUNT(*) FROM opinion WHERE session_id = ?").param(sessionId).query(Integer.class).single();
        if (mine >= PER_PERSON) return "You already answered. Thank you.";
        return null;
    }

    public int count() {
        return db.sql("SELECT COUNT(*) FROM opinion").query(Integer.class).single();
    }

    /** Oldest first. For the speaker and the analysis only. */
    public List<Entry> all() {
        return db.sql("SELECT id, text FROM opinion ORDER BY at, id").query((rs, i) -> new Entry(rs.getLong(1), rs.getString(2))).list();
    }

    public void clear() {
        db.sql("DELETE FROM opinion").update();
        trace.log("OpinionService", "clear_answers", true);
        changes.bump();
    }
}
