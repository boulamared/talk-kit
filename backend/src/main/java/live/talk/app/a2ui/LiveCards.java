package live.talk.app.a2ui;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import live.talk.app.agent.AskTheDeck;
import live.talk.app.agent.OpinionDesk;
import live.talk.app.agent.ScreenDirector;
import live.talk.app.agent.UsageDesk;
import live.talk.app.services.PollService;
import live.talk.app.services.ResultsService;
import live.talk.app.services.TalkService;
import org.springframework.stereotype.Component;

/**
 * The shared cards that belong in every phone's chat right now. Each carries the A2UI message that creates
 * it and the ones that update it; a phone uses whichever it needs.
 */
@Component
public class LiveCards {
    public record Card(String id, String kind, JsonNode create, List<JsonNode> update) {}

    private final Cards cards;
    private final PollService polls;

    public LiveCards(Cards cards, PollService polls) {
        this.cards = cards;
        this.polls = polls;
    }

    public List<Card> now(PollService.State state, ResultsService.Results results, ScreenDirector.Screen voteScreen,
                          ScreenDirector.Screen resultScreen, ScreenDirector.Recap recap) {
        List<Card> live = new ArrayList<>();
        PollService.Poll poll = state.pollId() == null ? null : polls.find(state.pollId()).orElse(null);
        if (poll != null) {
            String round = poll.id() + "-" + state.round();
            if (state.open()) {
                if (recap == null) live.add(card("vote", cards.vote("vote-" + round, poll, voteScreen)));
            } else if (state.opened() && results != null && results.total() > 0) {
                // it stays listed during the recap, so a design that arrives late still reaches the phones
                live.add(card("result", cards.result("result-" + round, results, resultScreen)));
            }
        }
        if (recap != null) live.add(card("recap", cards.recap("recap", recap)));
        return live;
    }

    /** The live bar on every phone. */
    public Card bar(TalkService.Now now) {
        return card("now", cards.nowBar(now));
    }

    /**
     * What the big screen draws with A2UI right now: the count of an open vote or a closed vote's result,
     * the recap, or a slide drafted for the room.
     */
    public List<Card> stage(PollService.State state, ResultsService.Results results, ScreenDirector.Screen voteScreen,
                            ScreenDirector.Screen resultScreen, ScreenDirector.Recap recap, AskTheDeck.Draft asked) {
        List<Card> live = new ArrayList<>();
        if (state.open() && results != null)
            live.add(card("tally", cards.stageTally("stage-tally-" + state.pollId() + "-r" + state.round(), results, voteScreen)));
        if (state.opened() && !state.open() && results != null && results.total() > 0)
            live.add(card("result", cards.stageResult("stage-result-" + state.pollId() + "-r" + state.round(), results, resultScreen)));
        if (recap != null) live.add(card("recap", cards.stageRecap("stage-recap", recap)));
        if (asked != null) live.add(card("asked", cards.askedSlide(asked)));
        return live;
    }

    /** The sorted answers the speaker chose to show, as a card for the big screen. */
    public Card opinions(OpinionDesk.Board board) {
        return card("opinions", cards.stageOpinions("stage-opinions-" + Integer.toHexString(board.hashCode()), board));
    }

    /** How the room used the companion, once the speaker chose to show it. */
    public Card usage(UsageDesk.Board board) {
        return card("usage", cards.stageUsage("stage-usage-" + Integer.toHexString(board.hashCode()), board));
    }

    private static Card card(String kind, Surface surface) {
        return new Card(surface.id(), kind, surface.create(), surface.update());
    }
}
