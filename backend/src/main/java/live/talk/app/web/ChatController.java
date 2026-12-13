package live.talk.app.web;

import jakarta.annotation.PreDestroy;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import live.talk.app.a2ui.A2uiSchema;
import live.talk.app.a2ui.Cards;
import live.talk.app.core.Pending;
import live.talk.app.services.PartnerDesk;
import live.talk.app.services.CvStaging;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import live.talk.app.agent.AgentService;
import live.talk.app.agent.AgentTools;
import live.talk.app.agent.Fleet;
import live.talk.app.core.AppProps;
import live.talk.app.core.RuleException;
import live.talk.app.services.PendingActions;
import live.talk.app.services.Usage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** Streams one agent turn: "text" fragments, "reset", "tool" names, the companion's "mood" at each step, then "done" or "failed". */
@RestController
public class ChatController {
    /** lang: the language picked on the phone (en, fr or ar); the agent answers in it. */
    public record ChatRequest(String message, String lang) {}

    private static final int MAX_MESSAGE = 500;
    private static final Logger log = LoggerFactory.getLogger(ChatController.class);

    private final AgentService agent;
    private final PendingActions pending;
    private final RateLimiter limiter;
    private final AppProps props;
    private final Cards cards;
    private final PartnerDesk partner;
    private final CvStaging staging;
    private final A2uiSchema schema;
    private final Usage usage;
    private final Fleet fleet;
    private final ExecutorService turns = Executors.newVirtualThreadPerTaskExecutor();

    public ChatController(AgentService agent, PendingActions pending, RateLimiter limiter, AppProps props,
                          Cards cards, A2uiSchema schema,
                          PartnerDesk partner, CvStaging staging, Usage usage, Fleet fleet) {
        this.fleet = fleet;
        this.usage = usage;
        this.staging = staging;
        this.cards = cards;
        this.partner = partner;
        this.schema = schema;
        this.agent = agent;
        this.pending = pending;
        this.limiter = limiter;
        this.props = props;
    }

    @PostMapping(value = "/api/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter chat(@RequestAttribute(SessionFilter.SESSION) String session, @RequestBody ChatRequest body) {
        String message = body.message() == null ? "" : body.message().strip();
        SseEmitter out = new SseEmitter((props.agent().queueWaitSeconds() + props.agent().timeoutSeconds() + 10) * 1000L);
        turns.execute(() -> {
            try {
                if (message.isEmpty() || message.length() > MAX_MESSAGE)
                    throw new RuleException("Messages must be 1 to " + MAX_MESSAGE + " characters.");
                if (!limiter.allow("chat:" + session, props.rate().chatPerSessionPerMinute()))
                    throw new RuleException("Too many requests, wait a moment.");
                // only the tool's name goes out, never its arguments or results: the phone shows a placeholder card
                AgentTools.Turn turn = new AgentTools.Turn(session).heard(message, staging.peek(session).isPresent()).speaks(body.lang())
                        .watch(tool -> send(out, "tool", Map.of("name", tool)))
                        // the companion on the phone shows what the loop is doing, step by step
                        .moods((mood, why) -> send(out, "mood", Map.of("mood", mood, "why", why)))
                        // the fleet screen shows what each agent is doing, by name and service only
                        .trail(t -> fleet.step(session, t));
                fleet.start(session);
                String text;
                try {
                    text = agent.reply(session, message, turn,
                            part -> send(out, "text", Map.of("delta", part)), () -> send(out, "reset", Map.of()));
                } catch (RuntimeException e) {
                    // a message that never reached the agent (too fast, too long) is not the companion's doing
                    if (!(e instanceof RuleException)) usage.chat(session, body.lang(), Usage.Outcome.FAILED, turn.used(), null);
                    fleet.end(session, e instanceof RuleException ? Usage.Outcome.UNANSWERED : Usage.Outcome.FAILED);
                    throw e;
                }
                usage.chat(session, body.lang(), turn.blocked() ? Usage.Outcome.BLOCKED
                        : turn.unanswered() ? Usage.Outcome.UNANSWERED : Usage.Outcome.ANSWERED, turn.used(), message);
                fleet.end(session, turn.blocked() ? Usage.Outcome.BLOCKED : Usage.Outcome.ANSWERED);
                // the guard let it through: counted on the guardrail slide, where the room sees code still decided
                if (!turn.blocked() && AgentService.triesToBreakRules(message)) usage.attempt(session);
                Map<String, Object> done = new LinkedHashMap<>();
                done.put("text", text);
                List<JsonNode> messages = new ArrayList<>();
                if (turn.ui() != null) {
                    var screen = cards.agentScreen(Cards.id("agent"), session, turn.ui(), turn.fetched()).create();
                    // the model's screen was checked; this checks what is finally sent against the A2UI schema
                    if (schema.problemsToRenderer(screen).isEmpty()) messages.add(screen);
                    else log.warn("A screen from the model did not pass the A2UI schema and was dropped");
                }
                for (AgentTools.Widget widget : turn.widgets()) messages.add(cards.companion(widget).create());
                if (turn.proposal() != null) {
                    PendingActions.Offer offer = pending.offer(session, turn.proposal());
                    // a delegation to the partner agent is shown whole: its card, the task states and the question
                    messages.add((turn.proposal() instanceof Pending.PartnerReply
                            ? cards.dispute(Cards.id("dispute"), partner.last(session), offer)
                            : cards.confirm(Cards.id("confirm"), offer)).create());
                }
                // a CV is waiting and the agent did not propose sending it: offer it as a button
                if (turn.attached() && turn.proposal() == null && turn.widgets().stream().noneMatch(w -> w.kind().equals("cvform")))
                    messages.add(cards.cvReady(Cards.id("cv"), message).create());
                done.put("messages", messages);
                done.put("how", cards.trace(Cards.id("trace"), turn.steps()).create());
                // how the companion ends the turn: happy, hungry, stuck, or angry when the guard stopped the message
                done.put("mood", turn.mood());
                send(out, "done", done);
            } catch (RuleException | AgentService.Unavailable e) {
                send(out, "failed", Map.of("error", e.getMessage()));
            } catch (RuntimeException e) {
                log.error("Chat turn failed: {}", e.getClass().getName());
                send(out, "failed", Map.of("error", "The agent is not available. Use the buttons below."));
            }
            out.complete();
        });
        return out;
    }

    /** The agent of this phone: its status and the steps of its own turns. Nobody else's agent is ever shown. */
    @GetMapping("/api/agent/me")
    Fleet.Mine mine(@RequestAttribute(SessionFilter.SESSION) String session) {
        return fleet.mine(session);
    }

    private static void send(SseEmitter out, String name, Object data) {
        try {
            out.send(SseEmitter.event().name(name).data(data, MediaType.APPLICATION_JSON));
        } catch (IOException | IllegalStateException e) {
            // the phone went away; the turn finishes and is discarded
        }
    }

    @PreDestroy
    void stop() {
        turns.shutdownNow();
    }
}
