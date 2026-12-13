package live.talk.app.web;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import live.talk.app.a2ui.LiveCards;
import live.talk.app.agent.AskTheDeck;
import live.talk.app.agent.CommandCenter;
import live.talk.app.agent.LionPredictor;
import live.talk.app.agent.OpinionDesk;
import live.talk.app.agent.UsageDesk;
import live.talk.app.agent.ScreenDirector;
import live.talk.app.core.Changes;
import live.talk.app.core.RuleException;
import live.talk.app.core.Trace;
import live.talk.app.services.DeckService;
import live.talk.app.services.DoorService;
import live.talk.app.services.Opinions;
import live.talk.app.services.PollService;
import live.talk.app.services.QuestionService;
import live.talk.app.services.ResultsService;
import live.talk.app.services.SlideHints;
import live.talk.app.services.Usage;
import live.talk.app.services.TalkService;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** Pushes the public snapshot to every connected screen, coalescing bursts into one update per tick. */
@Component
public class StreamHub {
    public record Snapshot(long version, PollService.State state, ResultsService.Results results,
                           List<Trace.Event> events, int questionCount,
                           ScreenDirector.Screen voteScreen, ScreenDirector.Screen resultScreen,
                           DeckService.Position deck, ScreenDirector.Recap recap, List<LiveCards.Card> cards, List<LiveCards.Card> stage,
                           String draft, TalkService.Now now, LiveCards.Card bar, boolean join, DoorService.Door door,
                           List<String> picked, Opinions.State opinion, boolean sorting, boolean reading,
                           SlideHints.Hint hint, LionPredictor.Bet lion, Usage.Guard guard, CommandCenter.Run command) {}

    private static final int MAX_CLIENTS = 1000;

    private static final class Client {
        final SseEmitter emitter = new SseEmitter(30 * 60_000L);
        final AtomicBoolean sending = new AtomicBoolean();
        volatile long sent = -1;
        /** The passes this screen connected with, checked again before everything it is sent. */
        final String doorPass, stagePass;

        Client(String doorPass, String stagePass) {
            this.doorPass = doorPass;
            this.stagePass = stagePass;
        }
    }

    private final Set<Client> clients = ConcurrentHashMap.newKeySet();
    private final ExecutorService senders = Executors.newVirtualThreadPerTaskExecutor();
    private final Changes changes;
    private final PollService polls;
    private final ResultsService results;
    private final QuestionService questions;
    private final Trace trace;
    private final ScreenDirector screens;
    private final DeckService deck;
    private final LiveCards liveCards;
    private final AskTheDeck asks;
    private final TalkService talk;
    private final DoorService doors;
    private final Opinions opinions;
    private final OpinionDesk opinionDesk;
    private final UsageDesk usageDesk;
    private final SlideHints hints;
    private final LionPredictor lion;
    private final Usage usage;
    private final CommandCenter center;
    private volatile Snapshot cached;

    public StreamHub(Changes changes, PollService polls, ResultsService results, QuestionService questions, Trace trace,
                     ScreenDirector screens, DeckService deck, LiveCards liveCards, AskTheDeck asks, TalkService talk,
                     DoorService doors, Opinions opinions, OpinionDesk opinionDesk, UsageDesk usageDesk,
                     SlideHints hints, LionPredictor lion, Usage usage, CommandCenter center) {
        this.center = center;
        this.hints = hints;
        this.lion = lion;
        this.usage = usage;
        this.usageDesk = usageDesk;
        this.opinions = opinions;
        this.opinionDesk = opinionDesk;
        this.doors = doors;
        this.talk = talk;
        this.asks = asks;
        this.liveCards = liveCards;
        this.deck = deck;
        this.screens = screens;
        this.changes = changes;
        this.polls = polls;
        this.results = results;
        this.questions = questions;
        this.trace = trace;
    }

    public synchronized Snapshot snapshot() {
        long version = changes.version();
        if (cached == null || cached.version() != version) {
            PollService.State state = polls.state();
            ResultsService.Results current = state.pollId() == null ? null : results.compute(state.pollId());
            ScreenDirector.Screen voteScreen = screens.voteScreen(state);
            ScreenDirector.Screen resultScreen = screens.resultScreen(state, current);
            ScreenDirector.Recap recap = screens.recap();
            TalkService.Now now = talk.now();
            cached = new Snapshot(version, state, current, trace.last(8), questions.count(), voteScreen, resultScreen,
                    deck.position(), recap, liveCards.now(state, current, voteScreen, resultScreen, recap),
                    withOpinions(liveCards.stage(state, current, voteScreen, resultScreen, recap, asks.shown())), draftMark(), now,
                    liveCards.bar(now), deck.joinShown(), doors.door(), questions.picked(), opinions.state(),
                    // the big screen shows the companion thinking while the AI sorts the room's answers
                    opinionDesk.draft() != null && "generating".equals(opinionDesk.draft().status()),
                    // and while it reads how the room used it
                    usageDesk.reading(),
                    // live on the big screen: what several phones ask about this slide, the companion's bet, the guard's count
                    hints.hint(), lion.bet(state, current), usage.guard(), center.view());
        }
        return cached;
    }

    private List<LiveCards.Card> withOpinions(List<LiveCards.Card> stage) {
        OpinionDesk.Board board = opinionDesk.board();
        UsageDesk.Board used = usageDesk.board();
        if (board == null && used == null) return stage;
        List<LiveCards.Card> all = new ArrayList<>(stage);
        if (board != null) all.add(liveCards.opinions(board));
        if (used != null) all.add(liveCards.usage(used));
        return all;
    }

    /** Tells the speaker's remote that its private draft changed, without publishing anything about it. */
    private String draftMark() {
        AskTheDeck.Draft draft = asks.draft();
        return draft == null ? null : draft.id() + ":" + draft.status();
    }

    public SseEmitter connect(String doorPass, String stagePass) {
        if (clients.size() >= MAX_CLIENTS) throw new RuleException("Too many live connections.");
        Client client = new Client(doorPass, stagePass);
        client.emitter.onCompletion(() -> clients.remove(client));
        client.emitter.onTimeout(() -> clients.remove(client));
        client.emitter.onError(e -> clients.remove(client));
        clients.add(client);
        return client.emitter;
    }

    /** Live screens and phones connected now. */
    public int connections() {
        return clients.size();
    }

    @Scheduled(fixedDelay = 250)
    void tick() {
        if (clients.isEmpty()) return;
        Snapshot snapshot = snapshot();
        // the passes are checked after the snapshot is taken: a screen shut out by a new code never receives it
        for (Client c : clients) {
            if (!doors.admits(c.doorPass, c.stagePass)) shutOut(c);
            else if (c.sent != snapshot.version()) send(c, SseEmitter.event().name("snapshot").data(snapshot), snapshot.version());
        }
    }

    /** A named event, so a screen can tell a quiet room from a dead connection. */
    @Scheduled(fixedDelay = 5_000)
    void heartbeat() {
        for (Client c : clients) send(c, SseEmitter.event().name("ping").data(1), null);
    }

    /** Says why, then ends the connection, so the phone shows the closed door at once. */
    private void shutOut(Client c) {
        clients.remove(c);
        senders.execute(() -> {
            try {
                c.emitter.send(SseEmitter.event().name("locked").data(1));
            } catch (IOException | IllegalStateException e) {
                // it was already gone
            }
            c.emitter.complete();
        });
    }

    private void send(Client c, SseEmitter.SseEventBuilder event, Long version) {
        if (!c.sending.compareAndSet(false, true)) return; // a slow phone catches up on a later tick
        senders.execute(() -> {
            try {
                c.emitter.send(event);
                if (version != null) c.sent = version;
            } catch (IOException | IllegalStateException e) {
                clients.remove(c);
            } finally {
                c.sending.set(false);
            }
        });
    }
}
