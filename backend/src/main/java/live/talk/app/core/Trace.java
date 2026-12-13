package live.talk.app.core;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Service call trace. Holds no personal data: service, tool, outcome and time only. */
@Component
public class Trace {
    public record Event(String svc, String tool, boolean ok, long at) {}

    private final JdbcClient db;
    private final Changes changes;

    public Trace(JdbcClient db, Changes changes) {
        this.db = db;
        this.changes = changes;
    }

    public void log(String svc, String tool, boolean ok) {
        db.sql("INSERT INTO event (svc, tool, ok, at) VALUES (?, ?, ?, ?)")
                .params(svc, tool, ok ? 1 : 0, System.currentTimeMillis()).update();
        changes.bump();
    }

    public List<Event> last(int n) {
        return db.sql("SELECT svc, tool, ok, at FROM event ORDER BY id DESC LIMIT ?").param(n)
                .query((rs, i) -> new Event(rs.getString(1), rs.getString(2), rs.getInt(3) == 1, rs.getLong(4))).list();
    }
}
