package live.talk.app.services;

import java.util.List;
import live.talk.app.core.Pending;
import live.talk.app.core.RuleException;
import live.talk.app.core.Trace;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** Who is on the list of each talk. A person is only a random id: no name, no email. Written by the Events agent. */
@Service
public class Signups {
    public record Count(String talkId, String title, int people) {}

    private final JdbcClient db;
    private final CompanyService company;
    private final Trace trace;

    public Signups(JdbcClient db, CompanyService company, Trace trace) {
        this.db = db;
        this.company = company;
        this.trace = trace;
    }

    public boolean has(String talkId, String session) {
        return db.sql("SELECT COUNT(*) FROM talk_signup WHERE talk_id = ? AND session_id = ?").params(talkId, session)
                .query(Integer.class).single() > 0;
    }

    /** talkId may be blank when Acme has only one talk. */
    public Pending.SignUp propose(String session, String talkId) {
        List<String> ids = company.talkIds();
        String id = talkId == null || talkId.isBlank() ? (ids.size() == 1 ? ids.get(0) : "") : talkId;
        boolean known = ids.contains(id);
        trace.log("EventService", "propose_sign_up", known);
        if (!known) throw new RuleException("Which talk? Talks: " + String.join(", ", ids) + ".");
        if (has(id, session)) throw new RuleException("You are already on the list for that talk.");
        return new Pending.SignUp(id, company.talk(id).title());
    }

    /** Called by the Events agent only. Adding twice changes nothing. */
    public void add(String talkId, String session) {
        company.talk(talkId);
        db.sql("INSERT OR IGNORE INTO talk_signup (talk_id, session_id, at) VALUES (?,?,?)")
                .params(talkId, session, System.currentTimeMillis()).update();
        trace.log("EventsAgent (A2A)", "sign-up", true);
    }

    public List<Count> counts() {
        return company.talks().talks().stream().map(t -> new Count(t.id(), t.title(),
                db.sql("SELECT COUNT(*) FROM talk_signup WHERE talk_id = ?").param(t.id()).query(Integer.class).single())).toList();
    }
}
