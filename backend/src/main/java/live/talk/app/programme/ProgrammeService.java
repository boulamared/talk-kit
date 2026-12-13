package live.talk.app.programme;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;
import live.talk.app.core.Changes;
import live.talk.app.core.RuleException;
import live.talk.app.core.Trace;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Acme's programme for the day and the workshop reservations. A reservation carries a name, an e-mail and a
 * company, given with consent, and goes to the ops team's sheet. It never passes through the AI model: the form
 * sends it straight here. The model only sees the programme and how many places are left.
 */
@Service
public class ProgrammeService {
    public record Session(String id, String kind, String title, String start, String end, String room, String detail,
                          String with, boolean bookable, Integer seats) {}

    /** seatsLeft is null for a session that takes no reservation. */
    public record Slot(Session session, Integer seats, Integer seatsLeft) {}

    public record Programme(String event, String date, String place, List<Slot> sessions) {}

    /** What the person gets back: where and when, nothing personal. */
    public record Booked(String id, String sessionId, String title, String date, String start, String room) {}

    public record Count(String sessionId, String title, int reserved, int seats) {}

    /** One row for the ops sheet. */
    public record Row(String id, String sessionId, String name, String email, String company, String source, long at) {}

    static final Pattern EMAIL = Pattern.compile("^[^\\s@<>\"]{1,64}@[^\\s@<>\"]{1,190}\\.[^\\s@<>\"]{2,}$");

    private final JdbcClient db;
    private final Trace trace;
    private final Changes changes;
    private final Environment env;
    private final String event, date, place;
    private final List<Session> sessions = new ArrayList<>();

    public ProgrammeService(ObjectMapper json, JdbcClient db, Trace trace, Changes changes, Environment env) throws IOException {
        this.db = db;
        this.trace = trace;
        this.changes = changes;
        this.env = env;
        try (InputStream in = new ClassPathResource("programme.json").getInputStream()) {
            JsonNode tree = json.readTree(in);
            event = tree.path("event").asText();
            date = tree.path("date").asText();
            place = tree.path("place").asText();
            for (JsonNode s : tree.path("sessions"))
                sessions.add(new Session(s.path("id").asText(), s.path("kind").asText(), s.path("title").asText(),
                        s.path("start").asText(), s.path("end").asText(null), s.path("room").asText(), s.path("detail").asText(null),
                        s.path("with").asText(null), s.path("bookable").asBoolean(false),
                        s.hasNonNull("seats") ? s.get("seats").asInt() : null));
        }
    }

    public String date() {
        return date;
    }

    public Programme programme() {
        trace.log("ProgrammeService", "programme", true);
        return new Programme(event, date, place, sessions.stream().map(this::slot).toList());
    }

    public Session session(String id) {
        return sessions.stream().filter(s -> s.id().equals(id)).findFirst()
                .orElseThrow(() -> new RuleException("Unknown session. Sessions: " + String.join(", ", ids()) + "."));
    }

    public List<String> ids() {
        return sessions.stream().map(Session::id).toList();
    }

    public List<String> bookableIds() {
        return sessions.stream().filter(Session::bookable).map(Session::id).toList();
    }

    /** A bookable session with its places left, for the form. */
    public Slot bookable(String id) {
        Session session = session(id);
        if (!session.bookable()) throw new RuleException("No reservation is needed for that one: it is free access.");
        return slot(session);
    }

    private Slot slot(Session session) {
        if (!session.bookable()) return new Slot(session, null, null);
        int seats = seats(session.id());
        return new Slot(session, seats, Math.max(0, seats - reserved(session.id())));
    }

    int seats(String id) {
        Integer own = env.getProperty("app.programme.seats." + id, Integer.class);
        if (own != null) return own;
        Integer planned = session(id).seats();
        return planned != null ? planned : env.getProperty("app.programme.seats-default", Integer.class, 30);
    }

    private int reserved(String id) {
        return db.sql("SELECT COUNT(*) FROM reservation WHERE session_id = ?").param(id).query(Integer.class).single();
    }

    /**
     * Checks everything in code, then keeps the reservation. source says where it came from: the chat or the stand
     * page. One place per e-mail per session, and no two sessions at the same time for one e-mail.
     */
    public synchronized Row reserve(String sessionId, String name, String email, String company, boolean consent, String source) {
        Session session = session(sessionId == null ? "" : sessionId);
        String who = clean(name), mail = clean(email).toLowerCase(Locale.ROOT), firm = clean(company);
        boolean ok = false;
        try {
            if (!session.bookable()) throw new RuleException("No reservation is needed for that one: it is free access.");
            if (who.length() < 2 || who.length() > 80) throw new RuleException("Give your full name.");
            if (mail.length() > 120 || !EMAIL.matcher(mail).matches()) throw new RuleException("Check the e-mail address.");
            if (firm.isEmpty() || firm.length() > 80) throw new RuleException("Give your company.");
            if (!consent) throw new RuleException("Tick the consent box to reserve.");
            if (reserved(session.id()) >= seats(session.id())) throw new RuleException("That session is full.");
            for (String other : db.sql("SELECT session_id FROM reservation WHERE email = ?").param(mail).query(String.class).list()) {
                if (other.equals(session.id())) throw new RuleException("That e-mail already has a place in this session.");
                Session taken = session(other);
                if (overlap(taken, session)) throw new RuleException("That e-mail already has " + shortTitle(taken) + " at the same time.");
            }
            Row row = new Row("R-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT), session.id(), who, mail, firm,
                    "landing".equals(source) ? "landing" : "chat", System.currentTimeMillis());
            try {
                db.sql("INSERT INTO reservation (id, session_id, name, email, company, source, at) VALUES (?,?,?,?,?,?,?)")
                        .params(row.id(), row.sessionId(), row.name(), row.email(), row.company(), row.source(), row.at()).update();
            } catch (DuplicateKeyException e) {
                throw new RuleException("That e-mail already has a place in this session.");
            }
            ok = true;
            changes.bump();
            return row;
        } finally {
            // the trace shown on screen carries no personal data, only that a reservation was tried
            trace.log("ProgrammeService", "reserve", ok);
        }
    }

    public Booked booked(Row row) {
        Session s = session(row.sessionId());
        return new Booked(row.id(), s.id(), s.title(), date, s.start(), s.room());
    }

    static String shortTitle(Session s) {
        int colon = s.title().indexOf(" :");
        return colon > 0 ? s.title().substring(0, colon) : s.title();
    }

    static boolean overlap(Session a, Session b) {
        LocalTime aStart = LocalTime.parse(a.start()), bStart = LocalTime.parse(b.start());
        LocalTime aEnd = a.end() == null ? aStart.plusMinutes(30) : LocalTime.parse(a.end());
        LocalTime bEnd = b.end() == null ? bStart.plusMinutes(30) : LocalTime.parse(b.end());
        return aStart.isBefore(bEnd) && bStart.isBefore(aEnd);
    }

    private static String clean(String value) {
        return value == null ? "" : value.strip().replaceAll("\\s+", " ").replaceAll("[\\p{Cc}]", "");
    }

    public List<Count> counts() {
        return sessions.stream().filter(Session::bookable)
                .map(s -> new Count(s.id(), shortTitle(s), reserved(s.id()), seats(s.id()))).toList();
    }

    public List<Row> unsynced() {
        return db.sql("SELECT id, session_id, name, email, company, source, at FROM reservation WHERE synced = 0 ORDER BY at LIMIT 50")
                .query((rs, i) -> new Row(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getString(6), rs.getLong(7))).list();
    }

    public int waiting() {
        return db.sql("SELECT COUNT(*) FROM reservation WHERE synced = 0").query(Integer.class).single();
    }

    void markSynced(String id) {
        db.sql("UPDATE reservation SET synced = 1 WHERE id = ?").param(id).update();
    }
}
