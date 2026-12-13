package live.talk.app.services;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import live.talk.app.core.Changes;
import live.talk.app.core.Pending;
import live.talk.app.core.RuleException;
import live.talk.app.core.Trace;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
public class QuestionService {
    public static final int MIN = 8, MAX = 280, PER_PERSON = 3;

    public record Question(long id, String text, long at, boolean answered, boolean picked) {}

    private final JdbcClient db;
    private final Trace trace;
    private final Changes changes;

    public QuestionService(JdbcClient db, Trace trace, Changes changes) {
        this.db = db;
        this.trace = trace;
        this.changes = changes;
    }

    public Pending.Question propose(String sessionId, String raw) {
        String text = raw == null ? "" : raw.strip();
        String refusal = refusal(sessionId, text);
        trace.log("QuestionService", "propose_question", refusal == null);
        if (refusal != null) throw new RuleException(refusal);
        return new Pending.Question(text);
    }

    public synchronized void commit(String sessionId, Pending.Question question) {
        String refusal = refusal(sessionId, question.text());
        if (refusal == null) {
            db.sql("INSERT INTO question (session_id, text, at) VALUES (?, ?, ?)")
                    .params(sessionId, question.text(), System.currentTimeMillis()).update();
        }
        trace.log("QuestionService", "commit_question", refusal == null);
        if (refusal != null) throw new RuleException(refusal);
    }

    private String refusal(String sessionId, String text) {
        int length = text.codePointCount(0, text.length());
        if (length < MIN) return "The question is too short (min " + MIN + " characters).";
        if (length > MAX) return "The question is too long (max " + MAX + " characters).";
        int mine = db.sql("SELECT COUNT(*) FROM question WHERE session_id = ?").param(sessionId).query(Integer.class).single();
        if (mine >= PER_PERSON) return "Limit reached: " + PER_PERSON + " questions per person.";
        Set<String> words = words(text);
        for (String other : db.sql("SELECT text FROM question").query(String.class).list()) {
            if (other.equalsIgnoreCase(text) || similar(words, words(other))) return "A very similar question was already sent.";
        }
        return null;
    }

    static boolean similar(Set<String> a, Set<String> b) {
        if (a.isEmpty()) return false;
        long common = a.stream().filter(b::contains).count();
        return (double) common / Math.max(a.size(), b.size()) > 0.7;
    }

    /** Words of 3+ letters; combining marks are kept so Arabic with diacritics is not split apart. */
    static Set<String> words(String text) {
        return Arrays.stream(text.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{M}\\p{N} ]", " ").split("\\s+"))
                .filter(w -> w.length() > 2).collect(Collectors.toSet());
    }

    public int count() {
        return db.sql("SELECT COUNT(*) FROM question").query(Integer.class).single();
    }

    public Question find(long id) {
        return inbox().stream().filter(q -> q.id() == id).findFirst()
                .orElseThrow(() -> new RuleException("That question is no longer there."));
    }

    public List<Question> inbox() {
        return db.sql("SELECT q.id, q.text, q.at, q.answered, p.question_id IS NOT NULL FROM question q "
                        + "LEFT JOIN question_pick p ON p.question_id = q.id ORDER BY q.at DESC, q.id DESC")
                .query((rs, i) -> new Question(rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getInt(4) == 1, rs.getInt(5) == 1)).list();
    }

    /** The speaker chooses which questions the room sees. Nothing else from the inbox is ever published. */
    public void pick(long id, boolean on) {
        find(id);
        if (on) db.sql("INSERT OR IGNORE INTO question_pick (question_id, at) VALUES (?, ?)").params(id, System.currentTimeMillis()).update();
        else db.sql("DELETE FROM question_pick WHERE question_id = ?").param(id).update();
        trace.log("QuestionService", on ? "show_question" : "hide_question", true);
        changes.bump();
    }

    /** Empties the inbox and takes every question off the screen. */
    public synchronized void clearAll() {
        db.sql("DELETE FROM question_pick").update();
        db.sql("DELETE FROM question").update();
        trace.log("QuestionService", "clear_questions", true);
        changes.bump();
    }

    /** The words of the chosen questions only, oldest choice first. */
    public List<String> picked() {
        return db.sql("SELECT q.text FROM question_pick p JOIN question q ON q.id = p.question_id ORDER BY p.at, p.question_id")
                .query(String.class).list();
    }
}
