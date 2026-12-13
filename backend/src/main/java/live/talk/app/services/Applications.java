package live.talk.app.services;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import live.talk.app.core.Pending;
import live.talk.app.core.RuleException;
import live.talk.app.core.Trace;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Applications to Acme's careers: a CV and a few words. They are kept by the Careers agent, for the speaker
 * only, and deleted after thirty days. An application made in the chat (CareersDesk.apply) also goes to Acme's
 * recruiting team, with the person's contact details, through the event's Google Sheet (see SheetOutbox).
 */
@Service
public class Applications {
    public static final int KEEP_DAYS = 30, PER_PERSON = 2, MAX_STORED = 150, MAX_MESSAGE = 500;

    public record Entry(String id, String path, String message, String fileName, long size, long at, long expiresAt) {}

    public record Stored(Entry entry, String mime, byte[] bytes) {}

    private final JdbcClient db;
    private final CvStaging staging;
    private final CompanyService company;
    private final Trace trace;

    public Applications(JdbcClient db, CvStaging staging, CompanyService company, Trace trace) {
        this.db = db;
        this.staging = staging;
        this.company = company;
        this.trace = trace;
    }

    /** The CV this person attached, if they can still apply with it and the career path is known. Throws what is wrong. */
    public CvStaging.Upload ready(String session, String path) {
        String refusal = staging.peek(session).isEmpty() ? "Attach your CV first, with the paperclip next to the message box."
                : mine(session) >= PER_PERSON ? "You already sent " + PER_PERSON + " applications from this phone."
                : path != null && !path.isBlank() && !company.careerPathNames().contains(path) ? "Unknown career path." : null;
        if (refusal != null) throw new RuleException(refusal);
        return staging.peek(session).orElseThrow();
    }

    /** What the person would send, to be shown to them. Nothing is stored or sent yet. */
    public Pending.Application propose(String session, String raw, String path) {
        String message = raw == null ? "" : raw.strip();
        String refusal = message.isEmpty() ? "Write a few words about yourself in the message box first, then send."
                : message.codePointCount(0, message.length()) > MAX_MESSAGE ? "Keep the message under " + MAX_MESSAGE + " characters."
                : staging.peek(session).isEmpty() ? "Attach your CV first, with the paperclip next to the message box."
                : mine(session) >= PER_PERSON ? "You already sent " + PER_PERSON + " applications from this phone." : null;
        String kept = path == null || path.isBlank() ? "" : path;
        if (refusal == null && !kept.isEmpty() && !company.careerPathNames().contains(kept)) refusal = "Unknown career path.";
        trace.log("ApplicationService", "propose_application", refusal == null);
        if (refusal != null) throw new RuleException(refusal);
        CvStaging.Upload upload = staging.peek(session).orElseThrow();
        return new Pending.Application(upload.id(), kept, upload.name(), upload.size(), message);
    }

    /** Called by the Careers agent only. */
    public synchronized String save(String session, String path, String message, String fileName, String mime, byte[] bytes) {
        String name = CvStaging.cleanName(fileName);
        if (!CvStaging.mimeOf(name, bytes).equals(mime)) throw new RuleException("The file type does not match.");
        if (message == null || message.isBlank() || message.length() > MAX_MESSAGE * 2) throw new RuleException("The message is missing.");
        if (mine(session) >= PER_PERSON) throw new RuleException("Too many applications from this person.");
        if (count() >= MAX_STORED) throw new RuleException("The inbox is full.");
        String id = "APP-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        db.sql("INSERT INTO application (id, session_id, path, message, file_name, mime, size, content, at) VALUES (?,?,?,?,?,?,?,?,?)")
                .params(id, session, path == null ? "" : path, message.strip(), name, mime, bytes.length, bytes,
                        System.currentTimeMillis()).update();
        trace.log("CareersAgent (A2A)", "submit-application", true);
        return id;
    }

    /** The person deleting their own application. */
    public boolean withdraw(String session, String id) {
        boolean gone = db.sql("DELETE FROM application WHERE id = ? AND session_id = ?").params(id, session).update() > 0;
        trace.log("CareersAgent (A2A)", "withdraw-application", gone);
        return gone;
    }

    public List<Entry> list() {
        return db.sql("SELECT id, path, message, file_name, size, at FROM application ORDER BY at DESC")
                .query((rs, i) -> entry(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getLong(5), rs.getLong(6)))
                .list();
    }

    public Optional<Stored> file(String id) {
        return db.sql("SELECT id, path, message, file_name, size, at, mime, content FROM application WHERE id = ?").param(id)
                .query((rs, i) -> new Stored(entry(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getLong(5), rs.getLong(6)), rs.getString(7), rs.getBytes(8))).optional();
    }

    /** One of this person's own applications, with its file. */
    public Optional<Stored> mine(String session, String id) {
        return db.sql("SELECT id, path, message, file_name, size, at, mime, content FROM application WHERE id = ? AND session_id = ?")
                .params(id, session)
                .query((rs, i) -> new Stored(entry(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getLong(5), rs.getLong(6)), rs.getString(7), rs.getBytes(8))).optional();
    }

    public boolean delete(String id) {
        return db.sql("DELETE FROM application WHERE id = ?").param(id).update() > 0;
    }

    public int count() {
        return db.sql("SELECT COUNT(*) FROM application").query(Integer.class).single();
    }

    private int mine(String session) {
        return db.sql("SELECT COUNT(*) FROM application WHERE session_id = ?").param(session).query(Integer.class).single();
    }

    private static Entry entry(String id, String path, String message, String name, long size, long at) {
        return new Entry(id, path, message, name, size, at, at + Duration.ofDays(KEEP_DAYS).toMillis());
    }

    @Scheduled(fixedDelay = 3_600_000, initialDelay = 5_000)
    void purge() {
        long cutoff = System.currentTimeMillis() - Duration.ofDays(KEEP_DAYS).toMillis();
        int gone = db.sql("DELETE FROM application WHERE at < ?").param(cutoff).update();
        if (gone > 0) trace.log("CareersAgent (A2A)", "delete-after-30-days", true);
    }
}
