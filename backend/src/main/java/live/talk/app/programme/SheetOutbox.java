package live.talk.app.programme;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import live.talk.app.core.RuleException;
import live.talk.app.core.Trace;
import live.talk.app.services.Applications;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Meeting requests and CVs on their way to the event's Google Sheet (the Apps Script in the aem-programme repo,
 * apps-script/API.md). Each one is checked here, kept until the Sheet accepts it, then deleted from this server.
 * What is typed reaches this class from the phone's own form: the AI model never sees it.
 */
@Service
public class SheetOutbox {
    /** What a meeting can be about, with the words the Sheet shows. */
    public static final Map<String, String> TOPICS = Map.of(
            "business", "Projet ou collaboration", "jobs", "Carrière chez Acme", "partnership", "Partenariat", "other", "Autre");
    public static final int PER_PERSON = 3, MAX_WAITING = 500, MAX_MESSAGE = 1000, KEEP_DAYS = 30;

    public record Item(String id, String kind, String body) {}

    private final JdbcClient db;
    private final ObjectMapper json;
    private final Applications applications;
    private final Trace trace;

    public SheetOutbox(JdbcClient db, ObjectMapper json, Applications applications, Trace trace) {
        this.db = db;
        this.json = json;
        this.applications = applications;
        this.trace = trace;
    }

    /** A meeting request: checked in code, then kept until the Sheet has it. Returns its reference. */
    public synchronized String contact(String session, String name, String email, String company, String topic, String message, boolean consent) {
        String who = line(name), mail = line(email).toLowerCase(Locale.ROOT), firm = line(company), words = clean(message);
        boolean ok = false;
        try {
            if (who.length() < 2 || who.length() > 80) throw new RuleException("Give your full name.");
            if (mail.length() > 120 || !ProgrammeService.EMAIL.matcher(mail).matches()) throw new RuleException("Check the e-mail address.");
            if (firm.isEmpty() || firm.length() > 80) throw new RuleException("Give your company.");
            if (words.length() < 2 || words.length() > MAX_MESSAGE) throw new RuleException("Say in a few words what you would like to talk about.");
            if (!TOPICS.containsKey(topic)) throw new RuleException("Unknown topic.");
            if (!consent) throw new RuleException("Your consent is needed to send this.");
            room(session);
            String id = "M-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("type", "contact");
            body.put("id", id);
            body.put("receivedAt", Instant.now().toString());
            body.put("name", who);
            body.put("company", firm);
            body.put("role", "");
            body.put("email", mail);
            body.put("phone", "");
            body.put("topic", TOPICS.get(topic) + " (via le companion)");
            body.put("message", words);
            keep(id, "contact", session, body);
            ok = true;
            return id;
        } finally {
            // the trace shown on screen carries no personal data, only that a request was tried
            trace.log("ContactService", "request_meeting", ok);
        }
    }

    /** Checks how to reach the person before anything of an application is kept. Throws what is wrong. */
    public void checkApplicant(String session, String name, String email, String phone, String linkedin, boolean consent) {
        String who = line(name), mail = line(email).toLowerCase(Locale.ROOT), tel = line(phone), link = line(linkedin);
        if (who.length() < 2 || who.length() > 80) throw new RuleException("Give your full name.");
        if (mail.length() > 120 || !ProgrammeService.EMAIL.matcher(mail).matches()) throw new RuleException("Check the e-mail address.");
        if (tel.length() > 30 || !tel.matches("[+0-9 ().-]*")) throw new RuleException("Check the phone number, or leave it empty.");
        if (!link.isEmpty() && (link.length() > 200 || !link.matches("(?i)(https://)?([a-z]{2,3}\\.)?linkedin\\.com/\\S+")))
            throw new RuleException("Give a LinkedIn address, or leave it empty.");
        if (!consent) throw new RuleException("Your consent is needed to send this.");
        room(session);
    }

    /** Queues one of the person's own applications (CV and message) for Acme's recruiting team, with how to reach them. */
    public synchronized void resume(String session, String applicationId, String name, String email, String phone, String linkedin, boolean consent) {
        String who = line(name), mail = line(email).toLowerCase(Locale.ROOT), tel = line(phone), link = line(linkedin);
        boolean ok = false;
        try {
            Applications.Stored stored = applications.mine(session, applicationId == null ? "" : applicationId)
                    .orElseThrow(() -> new RuleException("That application is no longer on this server."));
            checkApplicant(session, name, email, phone, linkedin, consent);
            String id = "CV-" + stored.entry().id();
            if (db.sql("SELECT COUNT(*) FROM sheet_outbox WHERE id = ?").param(id).query(Integer.class).single() > 0)
                throw new RuleException("This application was already sent.");
            Applications.Entry entry = stored.entry();
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("type", "resume");
            body.put("id", id);
            body.put("receivedAt", Instant.ofEpochMilli(entry.at()).toString());
            body.put("name", who);
            body.put("email", mail);
            body.put("phone", tel);
            body.put("profile", (entry.path().isBlank() ? "" : entry.path() + " · ") + entry.message());
            body.put("experience", "");
            body.put("linkedin", link);
            body.put("mimeType", stored.mime());
            body.put("base64", Base64.getEncoder().encodeToString(stored.bytes()));
            keep(id, "resume", session, body);
            ok = true;
        } finally {
            trace.log("ApplicationService", "send_application", ok);
        }
    }

    private void room(String session) {
        if (db.sql("SELECT COUNT(*) FROM sheet_outbox WHERE session_id = ?").param(session).query(Integer.class).single() >= PER_PERSON)
            throw new RuleException("You already sent " + PER_PERSON + " requests from this phone. The team will get back to you.");
        if (waiting() >= MAX_WAITING) throw new RuleException("Too many requests are waiting. Try again later, or visit the Acme stand.");
    }

    private void keep(String id, String kind, String session, Map<String, Object> body) {
        try {
            db.sql("INSERT INTO sheet_outbox (id, kind, session_id, body, at) VALUES (?,?,?,?,?)")
                    .params(id, kind, session, json.writeValueAsString(body), System.currentTimeMillis()).update();
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    public List<Item> waitingItems() {
        return db.sql("SELECT id, kind, body FROM sheet_outbox WHERE sent = 0 ORDER BY at LIMIT 20")
                .query((rs, i) -> new Item(rs.getString(1), rs.getString(2), rs.getString(3))).list();
    }

    public int waiting() {
        return db.sql("SELECT COUNT(*) FROM sheet_outbox WHERE sent = 0").query(Integer.class).single();
    }

    /** The Sheet has it, or refused it for good: the copy here goes, keeping only that it was handled (for the per-phone limit). */
    void done(String id) {
        db.sql("UPDATE sheet_outbox SET sent = 1, body = '' WHERE id = ?").param(id).update();
    }

    @Scheduled(fixedDelay = 3_600_000, initialDelay = 60_000)
    void purge() {
        db.sql("DELETE FROM sheet_outbox WHERE at < ?").param(System.currentTimeMillis() - Duration.ofDays(KEEP_DAYS).toMillis()).update();
    }

    private static String line(String value) {
        return value == null ? "" : value.strip().replaceAll("[\\p{Cc}]", " ").replaceAll("\\s+", " ");
    }

    private static String clean(String value) {
        return value == null ? "" : value.strip().replaceAll("[\\p{Cc}&&[^\\n]]", "").replaceAll("[ \\t]+", " ");
    }
}
