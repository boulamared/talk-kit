package live.talk.app.services;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import live.talk.app.core.RuleException;
import live.talk.app.core.Trace;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

/**
 * What the room has seen of the talk, for the phones' live view and catch-up, the agent and MCP. One rule
 * runs through it: nothing is told before the big screen showed it. Only slides that were on screen, only
 * the points revealed on them, a vote's question once it was opened and its figures once it closed.
 * The words come from deck.json, copied from the slides without the speaker's notes.
 */
@Service
public class TalkService {
    public static final String WAITING = "waiting", LIVE = "live";

    public record VoteLine(String option, int percent) {}

    /** state: coming, open or closed. question and results stay null until they may be shown. */
    public record VoteInfo(String pollId, String state, String question, Integer total, List<VoteLine> results) {}

    /**
     * One slide as the room has seen it. complete: all its points have been revealed (or the talk moved on).
     * number counts from 1.
     */
    public record Slide(int number, int total, String type, String chapter, String title, List<String> points,
                        boolean complete, String takeaway, List<ContentService.Topic> notes, VoteInfo vote) {}

    /** status: waiting before the speaker's first move, then live. slide is null while waiting. */
    public record Now(String status, Slide slide) {}

    public record Item(int number, String chapter, String title, String takeaway, boolean highlight, boolean current) {}

    public record CatchUp(String status, int current, int total, List<Item> covered, List<VoteInfo> votes) {}

    private record Source(String type, String chapter, String title, List<String> shown, List<String> steps,
                          String takeaway, boolean highlight, String pollId, List<String> topics) {}

    private record Deck(String source, List<Source> slides) {}

    private final List<Source> slides;
    private final String sourceHash;
    private final DeckService deck;
    private final PollService polls;
    private final ResultsService results;
    private final ContentService content;
    private final Trace trace;

    public TalkService(ObjectMapper json, DeckService deck, PollService polls, ResultsService results,
                       ContentService content, Trace trace) throws IOException {
        this.deck = deck;
        this.polls = polls;
        this.results = results;
        this.content = content;
        this.trace = trace;
        try (InputStream in = new ClassPathResource("deck.json").getInputStream()) {
            JsonNode tree = json.readTree(in);
            ((com.fasterxml.jackson.databind.node.ObjectNode) tree).remove("$comment");
            Deck read = json.treeToValue(tree, Deck.class);
            this.slides = read.slides();
            this.sourceHash = read.source();
        }
    }

    /** The hash of the slides.html this copy was made from. */
    public String sourceHash() {
        return sourceHash;
    }

    public Now now() {
        DeckService.Position at = deck.position();
        if (at.rev() == 0 || at.slide() >= slides.size()) return new Now(WAITING, null);
        return new Now(LIVE, view(at.slide(), at));
    }

    /** A slide by its number (from 1), only if it has been on the big screen. */
    public Slide slide(int number) {
        DeckService.Position at = deck.position();
        boolean seen = number >= 1 && number <= slides.size() && deck.reached(number - 1) >= 0;
        trace.log("TalkService", "slide", seen);
        if (!seen) throw new RuleException("That slide has not been on the big screen.");
        return view(number - 1, at);
    }

    /**
     * The talk's prepared notes on one topic, once a slide that carries it has been shown in full. A topic that
     * no slide carries is not tied to the talk's order, so it stays available.
     */
    public ContentService.Topic topic(String name) {
        boolean carried = false, shown = false;
        for (int i = 0; i < slides.size(); i++) {
            Source source = slides.get(i);
            if (!source.topics().contains(name)) continue;
            carried = true;
            if (deck.reached(i) >= source.steps().size()) shown = true;
        }
        if (carried && !shown) {
            trace.log("ContentService", "get_topic", false);
            throw new RuleException("That part of the talk has not been shown yet.");
        }
        return content.topic(name);
    }

    public Now tracedNow() {
        trace.log("TalkService", "talk_now", true);
        return now();
    }

    public CatchUp catchUp() {
        trace.log("TalkService", "talk_catch_up", true);
        DeckService.Position at = deck.position();
        if (at.rev() == 0) return new CatchUp(WAITING, 0, slides.size(), List.of(), List.of());
        List<Item> covered = new ArrayList<>();
        List<VoteInfo> votes = new ArrayList<>();
        for (int i = 0; i < slides.size(); i++) {
            if (deck.reached(i) < 0) continue;
            Source source = slides.get(i);
            if (source.type().equals("vote")) {
                VoteInfo vote = vote(source.pollId());
                if (vote.results() != null) votes.add(vote);
                continue;
            }
            if (!source.type().equals("slide")) continue;
            Slide seen = view(i, at);
            // a slide flipped past with nothing revealed on it told the room nothing yet
            if (seen.points().isEmpty() && !source.steps().isEmpty()) continue;
            covered.add(new Item(i + 1, source.chapter(), source.title(), seen.takeaway(), source.highlight(),
                    i == at.slide()));
        }
        return new CatchUp(LIVE, at.slide() + 1, slides.size(), covered, votes);
    }

    private Slide view(int index, DeckService.Position at) {
        Source source = slides.get(index);
        boolean current = index == at.slide();
        int revealed = Math.max(0, deck.reached(index));
        boolean complete = !current || revealed >= source.steps().size();
        List<String> points = new ArrayList<>(source.shown());
        // a slide the talk left early keeps its unshown points to itself
        source.steps().stream().limit(revealed).filter(p -> !p.isEmpty()).forEach(points::add);
        boolean allSeen = revealed >= source.steps().size();
        String takeaway = complete && !source.takeaway().isEmpty() && (allSeen || revealed > 0) ? source.takeaway() : null;
        List<ContentService.Topic> notes = allSeen
                ? source.topics().stream().map(name -> content.lookup(name)).toList() : List.of();
        VoteInfo vote = source.type().equals("vote") ? vote(source.pollId()) : null;
        String title = vote == null ? source.title() : vote.question() == null ? "A vote is coming up" : vote.question();
        String chapter = vote == null ? source.chapter() : "Live vote";
        return new Slide(index + 1, slides.size(), source.type(), chapter, title, points, complete, takeaway, notes, vote);
    }

    private VoteInfo vote(String pollId) {
        PollService.Poll poll = polls.find(pollId).orElse(null);
        if (poll == null || !polls.wasOpened(pollId)) return new VoteInfo(pollId, "coming", null, null, null);
        PollService.State state = polls.state();
        if (state.open() && pollId.equals(state.pollId())) return new VoteInfo(pollId, "open", poll.q(), null, null);
        ResultsService.Results r = results.compute(pollId);
        if (r.total() == 0) return new VoteInfo(pollId, "closed", poll.q(), 0, null);
        return new VoteInfo(pollId, "closed", poll.q(), r.total(),
                r.results().stream().map(l -> new VoteLine(l.option(), l.percent())).toList());
    }
}
