package live.talk.app.services;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import live.talk.app.core.Changes;
import live.talk.app.core.Pending;
import live.talk.app.core.RuleException;
import live.talk.app.core.Trace;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
public class PollService {
    public record Poll(String id, String k, String q, List<String> o, List<String> ins) {}

    /** opened: this round has been opened since the server started, so it may be shown. */
    public record State(String pollId, boolean open, int round, boolean opened) {}

    private final List<Poll> polls;
    private final Set<String> opened = ConcurrentHashMap.newKeySet();
    private final JdbcClient db;
    private final Trace trace;
    private final Changes changes;

    public PollService(ObjectMapper json, JdbcClient db, Trace trace, Changes changes) throws IOException {
        this.db = db;
        this.trace = trace;
        this.changes = changes;
        try (InputStream in = new ClassPathResource("polls.json").getInputStream()) {
            polls = json.readValue(in, new TypeReference<List<Poll>>() {});
        }
    }

    public List<Poll> all() {
        return polls;
    }

    public Optional<Poll> find(String id) {
        return polls.stream().filter(p -> p.id().equals(id)).findFirst();
    }

    public int round(String pollId) {
        return db.sql("SELECT round FROM poll_round WHERE poll_id = ?").param(pollId).query(Integer.class).optional().orElse(1);
    }

    public State state() {
        return db.sql("SELECT poll, is_open FROM app_state WHERE id = 1")
                .query((rs, i) -> {
                    String id = rs.getString(1);
                    return new State(id, rs.getInt(2) == 1, 0, false);
                }).list().stream()
                .map(s -> {
                    int round = s.pollId() == null ? 1 : round(s.pollId());
                    return new State(s.pollId(), s.open(), round, opened.contains(s.pollId() + ":" + round));
                })
                .findFirst().orElseThrow();
    }

    /** True when this poll's current round has been opened since the server started. */
    public boolean wasOpened(String pollId) {
        return opened.contains(pollId + ":" + round(pollId));
    }

    /** Traced read used by the agent. */
    public State current() {
        trace.log("PollService", "current_poll", true);
        return state();
    }

    public Pending.Vote propose(int optionNumber) {
        State s = state();
        Poll poll = s.pollId() == null ? null : find(s.pollId()).orElse(null);
        String refusal = null;
        if (poll == null || !s.open()) refusal = "No vote is open right now.";
        else if (optionNumber < 1 || optionNumber > poll.o().size())
            refusal = "Option number must be between 1 and " + poll.o().size() + ".";
        trace.log("PollService", "propose_vote", refusal == null);
        if (refusal != null) throw new RuleException(refusal);
        return new Pending.Vote(poll.id(), s.round(), optionNumber - 1, poll.o().get(optionNumber - 1), poll.q());
    }

    /** One row per person per round; a person may change it while the poll is open. */
    public synchronized void commit(String sessionId, Pending.Vote vote) {
        State s = state();
        boolean ok = s.open() && vote.pollId().equals(s.pollId()) && s.round() == vote.round();
        if (ok) {
            db.sql("""
                    INSERT INTO vote (poll_id, round, session_id, option_index) VALUES (?, ?, ?, ?)
                    ON CONFLICT (poll_id, round, session_id) DO UPDATE SET option_index = excluded.option_index""")
                    .params(vote.pollId(), vote.round(), sessionId, vote.index()).update();
        }
        trace.log("PollService", "commit_vote", ok);
        if (!ok) throw new RuleException("The vote is closed.");
    }

    public int[] counts(String pollId) {
        int[] counts = new int[find(pollId).orElseThrow(() -> new RuleException("Unknown poll.")).o().size()];
        db.sql("SELECT option_index, COUNT(*) FROM vote WHERE poll_id = ? AND round = ? GROUP BY option_index")
                .params(pollId, round(pollId))
                .query(rs -> {
                    counts[rs.getInt(1)] = rs.getInt(2);
                });
        return counts;
    }

    // Speaker controls

    /**
     * Voting is open only because the speaker opened it while this server was running. An "open" left over in
     * the database (a rehearsal, a restart) is closed on start-up; the votes already cast are kept.
     */
    @EventListener(ApplicationReadyEvent.class)
    public synchronized void closeLeftOpen() {
        if (db.sql("UPDATE app_state SET is_open = 0 WHERE is_open = 1").update() > 0) changes.bump();
    }

    public synchronized void show(String pollId, boolean open) {
        if (pollId != null && find(pollId).isEmpty()) throw new RuleException("Unknown poll.");
        if (open && pollId != null) opened.add(pollId + ":" + round(pollId));
        db.sql("UPDATE app_state SET poll = ?, is_open = ? WHERE id = 1").params(pollId, open ? 1 : 0).update();
        changes.bump();
    }

    /** Back to a room that has voted on nothing: every vote is deleted and no poll is on the screen. */
    public synchronized void resetAll() {
        db.sql("DELETE FROM vote").update();
        db.sql("DELETE FROM poll_round").update();
        db.sql("UPDATE app_state SET poll = NULL, is_open = 0 WHERE id = 1").update();
        opened.clear();
        changes.bump();
    }

    /** Starts a new round; earlier votes are kept but no longer counted. */
    public synchronized void reset(String pollId) {
        if (find(pollId).isEmpty()) throw new RuleException("Unknown poll.");
        db.sql("""
                INSERT INTO poll_round (poll_id, round) VALUES (?, 2)
                ON CONFLICT (poll_id) DO UPDATE SET round = round + 1""").param(pollId).update();
        changes.bump();
    }
}
