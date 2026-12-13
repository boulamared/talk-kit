package live.talk.app.agent;

import com.fasterxml.jackson.databind.JsonNode;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;
import live.talk.app.core.Changes;
import live.talk.app.services.PollService;
import live.talk.app.services.ResultsService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The companion bets on each vote. When the speaker opens voting, a model reads only the question and its options, never
 * a vote, and picks the answer it thinks the room will choose, with a short reason. The bet stays sealed while the
 * room votes: the snapshot every phone receives does not carry it. It is revealed with the results, right or wrong.
 * A bet still being made when voting closes is dropped, so the companion never bets after the votes are in.
 */
@Component
public class LionPredictor {
    /**
     * status: thinking, sealed (made, not shown yet) or revealed. pick: the option's index, reason: the companion's words,
     * both only once revealed. right: whether its pick was among the most voted, once revealed with votes.
     */
    public record Bet(String pollId, int round, String status, Integer pick, String option, String reason, Boolean right,
                      String source) {}

    private record Made(int pick, String reason, String source) {}

    private static final Logger log = LoggerFactory.getLogger(LionPredictor.class);
    static final int MAX_REASON = 90;
    private static final Pattern MARKUP = Pattern.compile("[<>{}\\[\\]`*#]|https?:|www\\.");

    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private final Map<String, Made> made = new ConcurrentHashMap<>();
    private final java.util.Set<String> thinking = ConcurrentHashMap.newKeySet();
    private final PollService polls;
    private final ScreenDirector director;
    private final AgentService agent;
    private final Changes changes;
    private final boolean ai;

    public LionPredictor(PollService polls, ScreenDirector director, AgentService agent, Changes changes,
                         @Value("${app.screens.ai}") boolean ai) {
        this.polls = polls;
        this.director = director;
        this.agent = agent;
        this.changes = changes;
        this.ai = ai;
    }

    /**
     * The companion's bet as everyone may see it for this state: starts it when voting has just opened, keeps it sealed
     * while voting is open, and reveals it with the results.
     */
    public Bet bet(PollService.State state, ResultsService.Results results) {
        if (state.pollId() == null || !state.opened()) return null;
        String key = state.pollId() + ":" + state.round();
        Made m = made.get(key);
        if (state.open()) {
            if (m == null && thinking.add(key)) start(state, key);
            return new Bet(state.pollId(), state.round(), m == null ? "thinking" : "sealed", null, null, null, null, null);
        }
        if (m == null) return null; // voting closed before the companion had decided: no bet this round
        PollService.Poll poll = polls.find(state.pollId()).orElse(null);
        if (poll == null) return null;
        Boolean right = null;
        if (results != null && results.total() > 0) {
            int most = results.results().stream().mapToInt(ResultsService.Line::votes).max().orElse(0);
            right = results.results().get(m.pick()).votes() == most;
        }
        return new Bet(state.pollId(), state.round(), "revealed", m.pick(), poll.o().get(m.pick()), m.reason(), right, m.source());
    }

    /** Forgets every bet, with the votes. */
    public void clear() {
        made.clear();
        thinking.clear();
        changes.bump();
    }

    private void start(PollService.State state, String key) {
        PollService.Poll poll = polls.find(state.pollId()).orElse(null);
        if (poll == null) return;
        workers.execute(() -> {
            Made bet = null;
            try {
                if (ai && agent.model() != null) bet = ask(poll);
            } catch (RuntimeException e) {
                log.warn("The companion's bet failed: {}", ModelFailure.describe(e));
            }
            if (bet == null) bet = hunch(poll, state.round());
            // only a bet made while voting is still open counts
            PollService.State now = polls.state();
            if (now.open() && poll.id().equals(now.pollId()) && now.round() == state.round()) {
                made.put(key, bet);
                changes.bump();
            }
            thinking.remove(key);
        });
    }

    private Made ask(PollService.Poll poll) {
        StringBuilder brief = new StringBuilder("""
                You are the companion, the playful AI companion of a live talk about AI agents. The room is voting right now on \
                its phones. Before the result is shown, bet on the answer you think most people will choose. You do not \
                see any vote.
                Question: """).append(poll.q()).append("\nAnswers:\n");
        for (int i = 0; i < poll.o().size(); i++) brief.append(i + 1).append(". ").append(poll.o().get(i)).append('\n');
        brief.append("""
                Call bet with:
                option: the number of the answer you bet on.
                reason: why, in at most twelve words, with a light touch of humour. Write no digits.""")
                .append("\nWrite the reason in ").append(director.language()).append('.');
        JsonObjectSchema schema = JsonObjectSchema.builder().addIntegerProperty("option").addStringProperty("reason")
                .required("option", "reason").build();
        JsonNode written = director.ask("You are the companion, a conference talk's companion, betting on a live vote.", "bet",
                schema, brief.toString(), w -> problem(w, poll.o().size()));
        if (written == null) return null;
        return new Made(written.path("option").asInt() - 1, written.path("reason").asText().replaceAll("\\p{Cntrl}", " ").strip(), "ai");
    }

    /** What is wrong with the model's bet, or null. */
    static String problem(JsonNode written, int options) {
        int option = written.path("option").asInt(0);
        if (!written.path("option").isIntegralNumber() || option < 1 || option > options)
            return "option is a number from 1 to " + options;
        String reason = written.path("reason").asText("").strip();
        if (reason.length() < 5 || reason.length() > MAX_REASON) return "reason is 5 to " + MAX_REASON + " characters";
        if (reason.chars().anyMatch(Character::isDigit)) return "reason has a digit: write none";
        if (MARKUP.matcher(reason).find()) return "reason must be plain words, with no markup or links";
        return null;
    }

    /** Without a model the companion still bets, on a hunch: the same pick for the same round. */
    static Made hunch(PollService.Poll poll, int round) {
        int pick = Math.floorMod((poll.id() + ":" + round).hashCode(), poll.o().size());
        return new Made(pick, "A hunch. Lions trust their gut.", "standard");
    }
}
