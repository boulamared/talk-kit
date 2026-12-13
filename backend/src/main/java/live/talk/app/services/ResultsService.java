package live.talk.app.services;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.stream.IntStream;
import live.talk.app.core.RuleException;
import live.talk.app.core.Trace;
import org.springframework.stereotype.Service;

@Service
public class ResultsService {
    public record Line(String option, int votes, int percent) {}

    public record Results(String pollId, String kicker, String question, int total, List<Line> results, String summary) {}

    private final PollService polls;
    private final Trace trace;

    public ResultsService(PollService polls, Trace trace) {
        this.polls = polls;
        this.trace = trace;
    }

    /** Traced read used by the agent. */
    public Results results(String pollId) {
        String id = pollId == null || pollId.isBlank() ? polls.state().pollId() : pollId;
        boolean ok = id != null && polls.find(id).isPresent();
        trace.log("ResultsService", "results", ok);
        if (!ok) throw new RuleException("Unknown poll.");
        return compute(id);
    }

    public Results compute(String pollId) {
        PollService.Poll poll = polls.find(pollId).orElseThrow(() -> new RuleException("Unknown poll."));
        int[] counts = polls.counts(pollId);
        int total = Arrays.stream(counts).sum();
        List<Line> lines = new ArrayList<>();
        for (int i = 0; i < counts.length; i++) lines.add(new Line(poll.o().get(i), counts[i], percent(counts[i], total)));
        return new Results(pollId, poll.k(), poll.q(), total, lines, summary(poll, counts, total));
    }

    static String summary(PollService.Poll poll, int[] counts, int total) {
        if (total == 0) return "Waiting for votes…";
        List<Integer> rank = IntStream.range(0, counts.length).boxed()
                .sorted(Comparator.comparingInt((Integer i) -> counts[i]).reversed()).toList();
        int first = rank.get(0), second = rank.get(1), top = percent(counts[first], total);
        StringBuilder out = new StringBuilder().append(total).append(total == 1 ? " vote" : " votes")
                .append(". Most common: “").append(poll.o().get(first)).append("” (").append(top).append("%)");
        if (counts[second] > 0)
            out.append(", then “").append(poll.o().get(second)).append("” (").append(percent(counts[second], total)).append("%)");
        out.append(". ").append(poll.ins().get(first)).append(' ');
        if (top >= 60) out.append("A strong consensus.");
        else if (top < 40) out.append("The room is split, which is itself the finding.");
        return out.toString().strip();
    }

    private static int percent(int n, int total) {
        return total == 0 ? 0 : (int) Math.round(n * 100.0 / total);
    }
}
