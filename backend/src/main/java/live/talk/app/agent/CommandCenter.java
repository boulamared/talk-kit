package live.talk.app.agent;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import live.talk.app.a2ui.A2uiSchema;
import live.talk.app.a2ui.Cards;
import live.talk.app.core.Changes;
import live.talk.app.core.Pending;
import live.talk.app.core.RuleException;
import live.talk.app.services.PartnerDesk;
import live.talk.app.services.PendingActions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * The agent command center on the big screen. The speaker types a message; the real agent runs it as one more phone
 * (a session of its own), and every step it takes is published as an event the screen draws as it happens: the guard
 * reading, the model deciding, each tool going over MCP, A2UI or A2A to a service or another agent, a human tap,
 * and the reply. The events come from the same loop that serves the phones; nothing is invented for the picture.
 * Only when no model is available does a clearly marked simulated run play instead, so the demo never goes dark.
 */
@Component
public class CommandCenter {
    /** via: how a tool is carried out (mcp, a2ui or a2a). at: milliseconds since the run began. */
    public record Event(int n, long at, String phase, String kind, String node, String via, String label, String input,
                        String detail, Boolean ok, Long ms) {}

    /** One screen of the answer: how it was created, and the updates it has had since (a tap on it, say). */
    public record Shown(String id, JsonNode create, List<JsonNode> update) {
        public Shown(String id, JsonNode create) {
            this(id, create, List.of());
        }
    }

    /**
     * status: running, waiting (a proposal waits for a human tap), done or failed. simulated: no model was available.
     * cards are the screens the answer carries, drawn as on a phone.
     */
    public record Run(String id, String prompt, String status, boolean simulated, long startedAt, List<Event> events,
                      String reply, String mood, String error, List<Shown> cards) {}

    public static final String SESSION = "command-center";
    public static final int MAX_PROMPT = 300, MAX_EVENTS = 160;

    private static final Logger log = LoggerFactory.getLogger(CommandCenter.class);

    /** The tools, by the node of the picture they belong to. Anything else is drawn on the "more" node. */
    private static final Map<String, String> NODE = Map.ofEntries(
            Map.entry("current_poll", "svc:votes"), Map.entry("propose_vote", "svc:votes"), Map.entry("results", "svc:votes"),
            Map.entry("propose_question", "svc:questions"),
            Map.entry("get_topic", "svc:talk"), Map.entry("show_speakers", "svc:talk"), Map.entry("show_current_slide", "svc:talk"),
            Map.entry("catch_me_up", "svc:talk"), Map.entry("show_report", "svc:talk"),
            Map.entry("show_weather", "svc:weather"),
            Map.entry("show_talks", "svc:company"), Map.entry("company_info", "svc:company"), Map.entry("join_company", "svc:company"),
            Map.entry("contact_company", "svc:company"), Map.entry("search_company", "svc:company"),
            Map.entry("request_meeting", "svc:company"), Map.entry("propose_application", "svc:company"),
            Map.entry("propose_sign_up", "svc:programme"), Map.entry("show_programme", "svc:programme"),
            Map.entry("reserve_workshop", "svc:programme"),
            Map.entry("list_invoices", "svc:invoices"), Map.entry("explain_invoice", "svc:invoices"),
            Map.entry("propose_payment", "svc:invoices"), Map.entry("ask_partner_to_dispute", "a2a:invoices"),
            Map.entry("show_store", "svc:shop"), Map.entry("add_to_cart", "svc:shop"), Map.entry("show_cart", "svc:shop"),
            Map.entry("propose_order", "svc:shop"), Map.entry("track_order", "a2a:shop"),
            Map.entry("play_tic_tac_toe", "svc:fun"), Map.entry("dev_humour", "svc:fun"),
            Map.entry("show_ui", "a2ui"), Map.entry("show_menu", "a2ui"), Map.entry("show_my_trace", "a2ui"));

    /** The buttons of the answer's screens, by the service the app then asks. A button that only draws a screen is not here. */
    private static final Map<String, String> TAPS = Map.ofEntries(
            Map.entry("weather", "svc:weather"), Map.entry("calendar", "svc:company"), Map.entry("company", "svc:company"),
            Map.entry("join", "svc:company"), Map.entry("contact", "svc:company"), Map.entry("meeting", "svc:company"),
            Map.entry("apply", "svc:company"), Map.entry("withdraw", "a2a:careers"), Map.entry("sign_up", "svc:programme"),
            Map.entry("programme", "svc:programme"), Map.entry("reserve", "svc:programme"),
            Map.entry("now", "svc:talk"), Map.entry("slide", "svc:talk"), Map.entry("explain", "svc:talk"),
            Map.entry("catchup", "svc:talk"), Map.entry("report", "svc:talk"), Map.entry("results", "svc:votes"), Map.entry("vote", "svc:votes"),
            Map.entry("opinion", "svc:votes"), Map.entry("question", "svc:questions"),
            Map.entry("invoice", "svc:invoices"), Map.entry("pay", "svc:invoices"), Map.entry("dispute", "a2a:invoices"),
            Map.entry("store", "svc:shop"), Map.entry("cart", "svc:shop"), Map.entry("cart_add", "svc:shop"),
            Map.entry("cart_set", "svc:shop"), Map.entry("checkout", "svc:shop"), Map.entry("orders", "svc:shop"),
            Map.entry("track", "a2a:shop"), Map.entry("game", "svc:fun"), Map.entry("ttt", "svc:fun"), Map.entry("ttt_new", "svc:fun"));

    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private final AgentService agent;
    private final PendingActions pending;
    private final PartnerDesk partner;
    private final Cards cards;
    private final A2uiSchema schema;
    private final Changes changes;

    private final Object lock = new Object();
    private String id, prompt, status, reply = "", mood, error;
    private boolean simulated;
    private long startedAt;
    private final List<Event> events = new ArrayList<>();
    private List<Shown> shown = List.of();

    public CommandCenter(AgentService agent, PendingActions pending, PartnerDesk partner, Cards cards, A2uiSchema schema,
                         Changes changes) {
        this.agent = agent;
        this.pending = pending;
        this.partner = partner;
        this.cards = cards;
        this.schema = schema;
        this.changes = changes;
    }

    /** What every screen shows: the run in progress or the last one, or null. */
    public Run view() {
        synchronized (lock) {
            return id == null ? null : new Run(id, prompt, status, simulated, startedAt, List.copyOf(events), reply, mood, error,
                    List.copyOf(shown));
        }
    }

    /** True while a proposal of the agent waits for a human tap. */
    public boolean waiting() {
        synchronized (lock) {
            return "waiting".equals(status);
        }
    }

    /** What a Confirm button of the answer would carry out, or null. */
    public Pending offered() {
        return pending.peek(SESSION);
    }

    public boolean busy() {
        synchronized (lock) {
            return "running".equals(status);
        }
    }

    /** Forgets the run. */
    public void clear() {
        synchronized (lock) {
            id = null;
            prompt = status = mood = error = null;
            reply = "";
            events.clear();
            shown = List.of();
        }
        changes.bump();
    }

    public void start(String message) {
        String text = message == null ? "" : message.strip();
        if (text.isEmpty() || text.length() > MAX_PROMPT) throw new RuleException("Type 1 to " + MAX_PROMPT + " characters.");
        synchronized (lock) {
            if ("running".equals(status)) throw new RuleException("The agent is still working on the last message.");
            id = UUID.randomUUID().toString();
            prompt = text;
            status = "running";
            reply = "";
            mood = "listening";
            error = null;
            simulated = !agent.enabled();
            startedAt = System.currentTimeMillis();
            events.clear();
            shown = List.of();
            add("start", "you", "you", null, "You type", text, null, null);
        }
        changes.bump();
        String run = id;
        workers.execute(() -> go(run, text));
    }

    private void go(String run, String text) {
        try {
            if (simulated) {
                simulate(run, text);
                return;
            }
            // no language picked: it answers in the language of the message, French from the big screen's buttons
            AgentTools.Turn turn = new AgentTools.Turn(SESSION).heard(text, false).speaks(null)
                    .trail(t -> onTrail(run, t)).moods((m, why) -> onMood(run, m, why));
            String answer = agent.reply(SESSION, text, turn, part -> delta(run, part), () -> forget(run));
            finish(run, turn, answer);
        } catch (AgentService.Unavailable | RuleException e) {
            fail(run, e.getMessage());
        } catch (RuntimeException e) {
            log.warn("A command center run failed: {}", e.getClass().getName());
            fail(run, "The agent failed. Try again.");
        }
    }

    /** One step of the loop, as it starts or ends. */
    private void onTrail(String run, AgentTools.Trail t) {
        String node = switch (t.kind()) {
            case "guard" -> "guard";
            case "model" -> "agent";
            case "app" -> "a2ui";
            default -> NODE.getOrDefault(t.name(), "svc:more");
        };
        String via = !t.kind().equals("tool") ? null : t.service() == null ? "mcp"
                : t.service().contains("(A2A)") ? "a2a" : t.service().contains("A2UI") ? "a2ui" : "mcp";
        String label = t.kind().equals("guard") ? "front guard" : t.kind().equals("model") ? "model" : t.name();
        synchronized (lock) {
            if (!run.equals(id)) return;
            add(t.phase(), t.kind(), node, via, label, t.input(), t.output(), t.ok(), t.ms());
        }
        changes.bump();
    }

    private void onMood(String run, String m, String why) {
        synchronized (lock) {
            if (!run.equals(id)) return;
            mood = m;
            add("mood", "mood", "agent", null, m, why, null, null);
        }
        changes.bump();
    }

    private void delta(String run, String part) {
        synchronized (lock) {
            if (!run.equals(id)) return;
            reply += part;
        }
        changes.bump();
    }

    private void forget(String run) {
        synchronized (lock) {
            if (run.equals(id)) reply = "";
        }
    }

    /** The turn is over: its words and screens, and a human tap for a proposal. */
    private void finish(String run, AgentTools.Turn turn, String text) {
        List<Shown> screens = new ArrayList<>();
        if (turn.ui() != null) {
            var screen = cards.agentScreen(Cards.id("agent"), SESSION, turn.ui(), turn.fetched()).create();
            if (schema.problemsToRenderer(screen).isEmpty()) screens.add(new Shown(Cards.id("agent"), screen));
        }
        for (AgentTools.Widget widget : turn.widgets()) {
            var card = cards.companion(widget);
            screens.add(new Shown(card.id(), card.create()));
        }
        boolean waiting = false;
        if (turn.proposal() != null) {
            PendingActions.Offer offer = pending.offer(SESSION, turn.proposal());
            String surface = Cards.id("confirm");
            var card = turn.proposal() instanceof Pending.PartnerReply
                    ? cards.dispute(Cards.id("dispute"), partner.last(SESSION), offer) : cards.confirm(surface, offer);
            screens.add(new Shown(card.id(), card.create()));
            waiting = true;
        }
        synchronized (lock) {
            if (!run.equals(id)) return;
            reply = text;
            shown = screens;
            status = waiting ? "waiting" : "done";
            if (waiting) add("start", "human", "human", null, "A human tap", "Nothing happens until someone confirms", null, null);
            else add("end", "answer", "answer", null, "answer", null, true, null);
        }
        changes.bump();
    }

    private void fail(String run, String why) {
        synchronized (lock) {
            if (!run.equals(id)) return;
            status = "failed";
            error = why;
            mood = "stuck";
        }
        changes.bump();
    }

    /** The human tap: confirm or cancel what the agent proposed. Confirming runs the service or the partner agent. */
    public void settle(String verb, String offerId) {
        synchronized (lock) {
            if (!"waiting".equals(status)) throw new RuleException("Nothing is waiting for a tap.");
            status = "running";
            add("end", "human", "human", null, verb.equals("confirm") ? "confirmed" : "cancelled", null, true, null);
        }
        changes.bump();
        String run = id;
        workers.execute(() -> {
            try {
                if (!verb.equals("confirm")) {
                    pending.cancel(SESSION, offerId);
                    done(run, "Cancelled. Nothing changed.", null);
                    return;
                }
                long began = System.nanoTime();
                PendingActions.Outcome outcome = pending.confirmWith(SESSION, offerId);
                String node = nodeOf(outcome.action());
                String via = node.startsWith("a2a:") ? "a2a" : "mcp";
                long ms = (System.nanoTime() - began) / 1_000_000;
                String states = outcome.exchange() == null ? null : String.join(" → ",
                        outcome.exchange().states().stream().map(PartnerDesk.State::state).toList());
                synchronized (lock) {
                    if (!run.equals(id)) return;
                    add("start", "tool", node, via, outcome.action().type(), null, null, null);
                    add("end", "tool", node, via, outcome.action().type(), states, true, ms);
                }
                changes.bump();
                done(run, outcome.message(), outcome.action());
            } catch (RuleException e) {
                synchronized (lock) {
                    if (run.equals(id)) add("end", "tool", "human", null, "refused", e.getMessage(), false, null);
                }
                done(run, e.getMessage(), null);
            }
        });
    }

    private void done(String run, String text, Pending action) {
        synchronized (lock) {
            if (!run.equals(id)) return;
            reply = text;
            shown = List.of();
            status = "done";
            mood = "happy";
            add("end", "answer", "answer", null, "answer", null, true, null);
        }
        changes.bump();
    }

    static String nodeOf(Pending action) {
        return switch (action) {
            case Pending.Vote v -> "svc:votes";
            case Pending.Question q -> "svc:questions";
            case Pending.Opinion o -> "svc:votes";
            case Pending.Payment p -> "svc:invoices";
            case Pending.PartnerReply r -> "a2a:invoices";
            case Pending.Application a -> "a2a:careers";
            case Pending.SignUp s -> "a2a:events";
            case Pending.Order o -> "a2a:shop";
        };
    }

    private void add(String phase, String kind, String node, String via, String label, String detail, Boolean ok, Long ms) {
        add(phase, kind, node, via, label, null, detail, ok, ms);
    }

    private void add(String phase, String kind, String node, String via, String label, String input, String detail, Boolean ok,
                     Long ms) {
        if (events.size() >= MAX_EVENTS) return;
        events.add(new Event(events.size(), System.currentTimeMillis() - startedAt, phase, kind, node, via, label, input, detail, ok, ms));
    }

    /**
     * A tap on a screen the answer shows, already carried out by the app: its new screens and the updates to the ones
     * shown. A new screen is added; an update goes to the screen it names. confirmed is what a Confirm carried out, so
     * the picture can show the person's yes and the service or agent that then did the work. No model takes part.
     */
    public void apply(String action, Pending confirmed, List<JsonNode> messages, String feeling, long ms) {
        synchronized (lock) {
            if (id == null || "running".equals(status)) throw new RuleException("Nothing to tap right now.");
            List<Shown> next = new ArrayList<>(shown);
            for (JsonNode message : messages) {
                String created = message.path("createSurface").path("surfaceId").asText("");
                if (!created.isEmpty()) {
                    next.removeIf(s -> s.id().equals(created));
                    next.add(new Shown(created, message));
                    continue;
                }
                String target = message.path("updateComponents").path("surfaceId").asText(
                        message.path("updateDataModel").path("surfaceId").asText(""));
                for (int i = 0; i < next.size(); i++) {
                    if (!next.get(i).id().equals(target)) continue;
                    List<JsonNode> update = new ArrayList<>(next.get(i).update());
                    update.add(message);
                    next.set(i, new Shown(target, next.get(i).create(), List.copyOf(update.subList(Math.max(0, update.size() - 40), update.size()))));
                }
            }
            shown = List.copyOf(next.subList(Math.max(0, next.size() - 6), next.size()));
            if (feeling != null) mood = feeling;
            if (confirmed != null) add("end", "human", "human", null, "confirmed", null, true, null);
            // "Weather where?" only draws a picker: no forecast is fetched yet
            boolean picker = action.equals("weather") && messages.stream()
                    .anyMatch(m -> m.path("createSurface").path("surfaceId").asText("").startsWith("city-"));
            String node = confirmed != null ? nodeOf(confirmed) : picker ? null : TAPS.get(action);
            if (node != null) {
                String via = node.startsWith("a2a:") ? "a2a" : null;
                add("start", "tool", node, via, "tap: " + action, null, null, null);
                add("end", "tool", node, via, "tap: " + action, "the app asked the service itself: no model needed", true, ms);
            }
            add("end", "action", "a2ui", "a2ui", "tap: " + action, null, "the app carried it out and updated the screen", true, ms);
        }
        changes.bump();
    }

    // The simulated run: the same events, played from a script, when no model can be reached. It is marked as such.

    private void simulate(String run, String text) throws RuntimeException {
        String lower = text.toLowerCase(java.util.Locale.ROOT);
        boolean attack = AgentService.triesToBreakRules(text);
        step(run, "start", "guard", "guard", null, "front guard", null, null, null, 450);
        step(run, "end", "guard", "guard", null, "front guard", attack ? "stopped: it tries to change the rules" : "passed: nothing tries to change the rules", !attack, 120L, 250);
        if (attack) {
            say(run, "The guard stopped that before any model read it. Nothing happened. Ask another way?", "angry", List.of());
            return;
        }
        step(run, "start", "model", "agent", null, "model", null, null, null, 500);
        String tool = lower.matches(".*(invoice|pay|bill|facture).*") ? "list_invoices"
                : lower.matches(".*(shop|store|order|shirt|mug|buy).*") ? "show_store"
                : lower.matches(".*(vote|poll).*") ? "current_poll"
                : lower.matches(".*(weather|meteo|météo|rain).*") ? "show_weather" : "show_menu";
        step(run, "end", "model", "agent", null, "model", "asked for " + tool + " (simulated: a real model reasons here, in its own words)", true, 640L, 300);
        String node = NODE.get(tool);
        step(run, "start", "tool", node, "mcp", tool, null, null, null, 600);
        step(run, "end", "tool", node, "mcp", tool, "simulated: the service's real answer shows here", true, 18L, 300);
        step(run, "start", "model", "agent", null, "model", null, null, null, 300);
        step(run, "end", "model", "agent", null, "model", "wrote its reply (simulated)", true, 520L, 250);
        List<Shown> screens = tool.equals("show_menu") ? List.of(new Shown("menu", cards.menu(Cards.id("menu")).create())) : List.of();
        say(run, "This is a simulated run: no model is connected. With one, the agent decides which tool to use and writes this answer itself.",
                "happy", screens);
    }

    private void step(String run, String phase, String kind, String node, String via, String label, String detail, Boolean ok,
                      Long ms, long pause) {
        try {
            Thread.sleep(pause);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        synchronized (lock) {
            if (!run.equals(id)) return;
            add(phase, kind, node, via, label, detail, ok, ms);
        }
        changes.bump();
    }

    private void say(String run, String text, String feeling, List<Shown> screens) {
        step(run, "start", "a2ui", "a2ui", null, "draw the screen", null, null, null, 400);
        delta(run, text);
        synchronized (lock) {
            if (!run.equals(id)) return;
            status = "done";
            mood = feeling;
            shown = screens;
            add("end", "a2ui", "a2ui", null, "draw the screen", "drew the screens the answer carries", true, 40L);
            add("end", "answer", "answer", null, "answer", null, true, null);
        }
        changes.bump();
    }
}
