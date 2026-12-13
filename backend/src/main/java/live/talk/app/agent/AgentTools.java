package live.talk.app.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.model.chat.request.json.JsonArraySchema;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import dev.langchain4j.model.chat.request.json.JsonStringSchema;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import live.talk.app.core.Pending;
import live.talk.app.core.RuleException;
import live.talk.app.core.Trace;
import live.talk.app.services.*;
import org.springframework.stereotype.Component;

/**
 * The only things the model can do. No tool commits a write: propose_* tools leave a proposal in the
 * turn, and only the human confirm endpoint can commit it.
 */
@Component
public class AgentTools {
    /**
     * One real step of a turn, shown back to the person who made the request and to nobody else.
     * kind: model or tool. It is never logged: it can hold what that person typed.
     */
    public record Step(String kind, String name, String service, String input, String output, boolean ok, long ms) {}

    /**
     * A companion card the model asked for. kind: weather, talks, company, join, contact, speakers or menu.
     * data is what the service returned; the app draws the card from it, so the model supplies no facts.
     */
    public record Widget(String kind, Object data) {}

    /**
     * One thing the loop is doing, announced as it begins and as it ends, for the command center on the big screen.
     * phase: start or end. kind: guard, model, tool or app. For a tool, name is the tool and service says how it ran.
     */
    public record Trail(String phase, String kind, String name, String service, String input, String output, Boolean ok, Long ms) {}

    /** An order as the Shop agent reported it, for the tracking card. */
    public record Tracked(PartnerDesk.Exchange exchange, live.talk.app.services.Shop.Order order) {}

    /** This phone's orders and the credits left, for the orders card. */
    public record Orders(List<live.talk.app.services.Shop.Order> orders, int balance) {}

    private static final int MAX_WIDGETS = 2, MAX_SAY = 200;

    private static final int MAX_DETAIL = 700, MAX_STEPS = 20;
    private static final String ONE_PROPOSAL = "One proposal at a time. The person must confirm or cancel the first one.";
    private static final Map<String, String> SERVICES = Map.ofEntries(
            Map.entry("current_poll", "PollService"), Map.entry("propose_vote", "PollService"),
            Map.entry("propose_question", "QuestionService"), Map.entry("results", "ResultsService"),
            Map.entry("list_invoices", "InvoiceService"), Map.entry("explain_invoice", "InvoiceService"),
            Map.entry("propose_payment", "InvoiceService"), Map.entry("ask_partner_to_dispute", "Partner (A2A)"),
            Map.entry("get_topic", "ContentService"), Map.entry("show_ui", "Screen check"),
            Map.entry("show_weather", "WeatherService"), Map.entry("show_talks", "CompanyService"),
            Map.entry("company_info", "CompanyService"), Map.entry("join_company", "CompanyService"),
            Map.entry("contact_company", "CompanyService"), Map.entry("show_speakers", "ContentService"), Map.entry("show_report", "ContentService"),
            Map.entry("show_menu", "Front agent"), Map.entry("show_current_slide", "TalkService"),
            Map.entry("search_company", "CompanyService"), Map.entry("propose_application", "ApplicationService"),
            Map.entry("propose_sign_up", "EventService"), Map.entry("catch_me_up", "TalkService"),
            Map.entry("play_tic_tac_toe", "GameService"), Map.entry("show_programme", "ProgrammeService"),
            Map.entry("reserve_workshop", "ProgrammeService"), Map.entry("dev_humour", "HumourService"),
            Map.entry("request_meeting", "ContactService"),
            Map.entry("show_store", "ShopService"), Map.entry("add_to_cart", "ShopService"), Map.entry("show_cart", "ShopService"),
            Map.entry("propose_order", "ShopService"), Map.entry("track_order", "Acme Shop Agent (A2A)"),
            Map.entry("show_my_trace", "Agent trace"));
    /** How each tool is carried out, shown under the hood. The rest go over MCP. */
    private static final Map<String, String> NOT_OVER_MCP = Map.ofEntries(Map.entry("track_order", ""),
            Map.entry("show_store", " · A2UI"), Map.entry("add_to_cart", " · A2UI"), Map.entry("show_cart", " · A2UI"),
            Map.entry("propose_order", " · A2UI"), Map.entry("ask_partner_to_dispute", ""),
            Map.entry("show_ui", " · A2UI"), Map.entry("show_menu", " · A2UI"), Map.entry("show_speakers", " · A2UI"), Map.entry("show_report", " · A2UI"),
            Map.entry("play_tic_tac_toe", " · A2UI"), Map.entry("reserve_workshop", " · A2UI"), Map.entry("dev_humour", " · A2UI"), Map.entry("show_my_trace", " · A2UI"),
            Map.entry("request_meeting", " · A2UI"));

    /** What one chat turn produced besides text. */
    public static final class Turn {
        final String sessionId;
        Pending proposal;
        JsonNode ui;
        private final List<Widget> widgets = new ArrayList<>();
        /** What the data tools fetched this turn, by card kind, for the screen the model designs. */
        private final Map<String, Object> fetched = new LinkedHashMap<>();
        /** Every tool result of this turn, to check that a figure on the screen came from data. */
        private final StringBuilder results = new StringBuilder();
        String say = "";
        private final List<Step> steps = new ArrayList<>();
        /** The tools this message may use, or null for all of them. Set by the front guard. */
        private Set<String> offered;
        private String said = "";
        private boolean attached;
        /** The agent had nothing to say and nothing to show: the phone's companion looks stuck. */
        boolean unanswered;

        public boolean unanswered() { return unanswered; }

        public Turn(String sessionId) {
            this.sessionId = sessionId;
        }

        void offer(Set<String> tools) { offered = tools; }

        /** What the person typed, and whether a CV is attached. The application carries their words, not the model's. */
        public Turn heard(String message, boolean cvAttached) {
            said = message == null ? "" : message;
            attached = cvAttached;
            return this;
        }

        public String said() { return said; }

        /** The language picked on the phone (en, fr or ar), or null to follow each message's own. */
        private String language;

        public Turn speaks(String lang) {
            language = lang == null ? null : switch (lang) {
                case "fr" -> "French";
                case "ar" -> "Arabic";
                case "en" -> "English";
                default -> null;
            };
            return this;
        }

        /** The language to answer in, by its English name. */
        public String language(String message) {
            return language != null ? language : Replies.language(message);
        }

        public boolean attached() { return attached; }

        /** Hears the name of each tool as the model calls it, so the phone can show what is coming. */
        private java.util.function.Consumer<String> onTool = name -> {};

        public Turn watch(java.util.function.Consumer<String> listener) {
            onTool = listener;
            return this;
        }

        /** The tools the model called this turn, for the night's usage. */
        private final List<String> used = new ArrayList<>();
        /** The guard stopped the message. */
        boolean blocked;

        public List<String> used() { return List.copyOf(used); }

        public boolean blocked() { return blocked; }

        private java.util.function.Consumer<Trail> onTrail = t -> {};

        /** Hears every step of the loop as it starts and ends, for the command center. */
        public Turn trail(java.util.function.Consumer<Trail> listener) {
            onTrail = listener;
            return this;
        }

        void trail(String phase, String kind, String name, String service, String detail) {
            onTrail.accept(new Trail(phase, kind, name, service, detail, null, null, null));
        }

        void started(String tool) {
            started(tool, null);
        }

        /** A tool call begins; the command center also gets its arguments. */
        void started(String tool, String arguments) {
            if (used.size() < MAX_STEPS) used.add(tool);
            onTool.accept(tool);
            onTrail.accept(new Trail("start", "tool", tool, serviceOf(tool), cut(arguments, MAX_DETAIL), null, null, null));
            feel("thinking", tool.equals("ask_partner_to_dispute") ? "asking the partner agent" : "calling " + tool);
        }

        /**
         * The companion's mood follows what the loop is really doing: the guard reading, the model deciding, a tool
         * refusing, the reply being written. Set here by the code, never chosen by the model.
         */
        private java.util.function.BiConsumer<String, String> onMood = (mood, why) -> {};
        private String mood = "idle";
        private final List<String> moods = new ArrayList<>();

        public Turn moods(java.util.function.BiConsumer<String, String> listener) {
            onMood = listener;
            return this;
        }

        void feel(String next, String why) {
            if (next.equals(mood)) return;
            mood = next;
            if (moods.size() < MAX_STEPS) moods.add(next);
            onMood.accept(next, why);
        }

        /** The last mood of the turn. */
        public String mood() { return mood; }

        /** Every mood of the turn, in order. */
        public List<String> felt() { return List.copyOf(moods); }

        /** Tells the model a file exists, never what is in it. */
        String attachmentNote() {
            return attached ? "\nThe person attached a CV file to this message. You cannot read it and must not ask for its contents. "
                    + "If they want to apply, call propose_application." : "";
        }

        public Pending proposal() { return proposal; }

        public JsonNode ui() { return ui; }

        public List<Widget> widgets() { return List.copyOf(widgets); }

        public Map<String, Object> fetched() { return java.util.Collections.unmodifiableMap(fetched); }

        /** The model designed no screen for the data it fetched: the app draws its standard card instead. */
        boolean fallBackToCards() {
            if (ui != null || fetched.isEmpty() || !widgets.isEmpty()) return false;
            fetched.forEach((kind, data) -> widgets.add(new Widget(kind, data)));
            return true;
        }

        public List<Step> steps() { return List.copyOf(steps); }

        void record(String kind, String name, String service, String input, String output, boolean ok, long ms) {
            record(kind, name, service, input, output, output, ok, ms);
        }

        /** shown: what the command center gets as the step's output, which may say more than the phone's trace does. */
        void record(String kind, String name, String service, String input, String output, String shown, boolean ok, long ms) {
            if (steps.size() < MAX_STEPS)
                steps.add(new Step(kind, cut(name, 40), service, cut(input, MAX_DETAIL), cut(output, MAX_DETAIL), ok, ms));
            onTrail.accept(new Trail("end", kind, cut(name, 40), service, cut(input, MAX_DETAIL), cut(shown, MAX_DETAIL), ok, ms));
        }

        /** The tools the guard allowed for this message, by name, or null when all are offered. */
        String offeredNames() {
            return offered == null ? null : String.join(", ", new java.util.TreeSet<>(offered));
        }

        private static String cut(String value, int max) {
            return value == null || value.length() <= max ? value : value.substring(0, max) + "…";
        }
    }

    private final PollService polls;
    private final McpGateway mcp;
    private final PartnerDesk partner;
    private final UiValidator validator;
    private final TalkService talk;
    private final Trace trace;
    private final ObjectMapper json;
    private final List<ToolSpecification> specifications;
    private final live.talk.app.services.GameService games;
    @org.springframework.beans.factory.annotation.Autowired private live.talk.app.services.HumourService humour;
    @org.springframework.beans.factory.annotation.Autowired private live.talk.app.services.Shop shop;
    @org.springframework.beans.factory.annotation.Autowired private live.talk.app.services.ShopDesk shopDesk;
    private final live.talk.app.programme.ProgrammeService programme;

    public AgentTools(PollService polls, McpGateway mcp, ContentService content, PartnerDesk partner,
                      UiValidator validator, CompanyService company, TalkService talk, Trace trace, ObjectMapper json,
                      live.talk.app.services.GameService games, live.talk.app.programme.ProgrammeService programme) {
        this.programme = programme;
        this.games = games;
        this.talk = talk;
        this.polls = polls;
        this.mcp = mcp;
        this.partner = partner;
        this.validator = validator;
        this.trace = trace;
        this.json = json;
        this.specifications = specs(content.names(), company, programme.bookableIds());
    }

    public List<ToolSpecification> specifications() {
        return specifications;
    }

    List<ToolSpecification> specifications(Turn turn) {
        return turn.offered == null ? specifications
                : specifications.stream().filter(s -> turn.offered.contains(s.name())).toList();
    }

    /** The open vote and its options, or nothing. For the front guard. */
    String openVoteContext() {
        PollService.State state = polls.state();
        PollService.Poll poll = state.pollId() == null || !state.open() ? null : polls.find(state.pollId()).orElse(null);
        return poll == null ? "" : "A vote is open: \"" + poll.q() + "\" Options: " + String.join("; ", poll.o()) + ".";
    }

    /**
     * What is on the big screen, added to the system prompt so small local models can map an answer to an
     * option. Built only from the fixed poll content, never from anything attendees typed.
     */
    public String screenContext() {
        TalkService.Now now = talk.now();
        // the title only, and only of a slide the room is looking at: it lets "what does this mean?" make sense
        String slide = now.slide() == null ? "" : "The talk is on slide " + now.slide().number() + ", titled \""
                + now.slide().title() + "\".\n";
        return slide + voteContext();
    }

    private String voteContext() {
        PollService.State state = polls.state();
        PollService.Poll poll = state.pollId() == null ? null : polls.find(state.pollId()).orElse(null);
        if (poll == null || !state.open()) return "On the big screen now: no vote is open.";
        String options = IntStream.range(0, poll.o().size())
                .mapToObj(i -> (i + 1) + ". " + poll.o().get(i)).collect(java.util.stream.Collectors.joining("; "));
        return "On the big screen now, an open vote: \"" + poll.q() + "\" Options: " + options
                + ".\nIf the person's message states their own habit or opinion that answers this question, in any language, "
                + "it is their vote: call propose_vote with the matching option number right away.";
    }

    private static final Pattern LEAKED_SCREEN = Pattern.compile("show_ui|```|\\{\\s*\"components\"");

    /**
     * Some models write the screen as text, either as "show_ui: {...}" or as a bare JSON block. It is cut from
     * the reply, and shown only if it passes the same validation as a real call.
     */
    String takeLeakedScreen(String text, Turn turn) {
        text = takeLeakedCards(text, turn);
        Matcher leak = LEAKED_SCREEN.matcher(text);
        if (!leak.find()) return plain(text);
        int at = leak.start();
        int brace = text.indexOf('{', at);
        if (brace >= 0 && turn.ui == null && turn.proposal == null) {
            try (var parser = json.createParser(text.substring(brace))) {
                JsonNode args = parser.readValueAsTree();
                showUi(args, turn);
            } catch (IOException | RuleException e) {
                // incomplete or invalid: show no screen
            }
        }
        return plain(text.substring(0, at));
    }

    /** Lines that name screen parts, as in "- Heading: ..." or "Buttons", when a model writes the screen as text. */
    private static final Pattern SCREEN_LINE = Pattern.compile(
            "(?im)^\\s*[-*•]?\\s*(?:card|column|row|heading|bullets|buttons?|label|action)\\b\\s*(?::|$)");

    /** True when a reply spells out a screen instead of drawing it: two or more lines naming screen parts. */
    static boolean describesScreen(String text) {
        Matcher m = SCREEN_LINE.matcher(text);
        int found = 0;
        while (m.find()) if (++found >= 2) return true;
        return false;
    }

    /** The words before a screen written as text. */
    static String beforeScreen(String text) {
        Matcher m = SCREEN_LINE.matcher(text);
        String kept = m.find() ? text.substring(0, m.start()).strip() : text;
        return kept.endsWith(":") ? kept.substring(0, kept.length() - 1).strip() + "." : kept;
    }

    private static final Pattern LEAKED_CARD = Pattern.compile(
            "`*\\b(show_weather|show_talks|company_info|search_company|join_company|contact_company|show_speakers|show_menu)\\b\\s*(?=[({:])");

    /**
     * The same slip with a companion card: the call is written out, as in show_menu({...}). It is cut from the
     * reply and, when its arguments can be read, run like a real call. These tools only show cards.
     */
    private String takeLeakedCards(String text, Turn turn) {
        Matcher leak = LEAKED_CARD.matcher(text);
        if (!leak.find()) return text;
        int brace = text.indexOf('{', leak.end());
        if (brace >= 0 && brace - leak.end() <= 3 && turn.proposal == null) {
            try (var parser = json.createParser(text.substring(brace))) {
                JsonNode args = parser.readValueAsTree();
                execute(ToolExecutionRequest.builder().name(leak.group(1)).arguments(args.toString()).build(), turn);
            } catch (IOException e) {
                // incomplete: show no card
            }
        }
        return text.substring(0, leak.start()).strip();
    }

    /** The chat shows plain text: drop bold markers and any divider or whitespace left at the end. */
    private static String plain(String text) {
        return text.replace("**", "")
                // button action codes written out as text
                .replaceAll("(?im)^.*\\bbuttons?\\b.*\\b(send|vote|pay):.*$", "").replaceAll("(\\s|(?m:^-{3,}\\s*$))+$", "").strip();
    }

    /** The service a tool belongs to and how it is carried out, as shown under the hood. */
    static String serviceOf(String tool) {
        String service = SERVICES.getOrDefault(tool, "Unknown");
        return SERVICES.containsKey(tool) ? service + NOT_OVER_MCP.getOrDefault(tool, " · MCP") : service;
    }

    /** Always returns a JSON string for the model; refusals come back as {"error": ...}. */
    public String execute(ToolExecutionRequest request, Turn turn) {
        long began = System.nanoTime();
        String result;
        boolean ok = false;
        try {
            String raw = request.arguments();
            // a model can name a tool it was not given: being left out of the list is enforced here
            if (turn.offered != null && !turn.offered.contains(request.name()))
                throw new RuleException("That tool is not offered for this message.");
            JsonNode args = json.readTree(raw == null || raw.isBlank() ? "{}" : raw);
            result = json.writeValueAsString(run(request.name(), args, turn));
            ok = true;
        } catch (RuleException e) {
            result = error(e.getMessage());
        } catch (JsonProcessingException e) {
            result = error("Tool arguments must be valid JSON.");
        }
        String service = serviceOf(request.name());
        if (ok && turn.results.length() < 200_000) turn.results.append(result).append('\n');
        turn.record("tool", request.name(), service, request.arguments(), result, ok,
                (System.nanoTime() - began) / 1_000_000);
        // a tool said no: the companion is stuck until the model tries something else
        if (!ok) turn.feel("stuck", request.name() + " refused");
        return result;
    }

    private String error(String message) {
        return json.createObjectNode().put("error", message).toString();
    }

    /**
     * Data and proposals come over MCP; the dispute goes to another company's agent over A2A. The three
     * left in this program only draw: a screen, the menu and the speakers' card.
     */
    private Object run(String name, JsonNode args, Turn turn) {
        return switch (name) {
            case "current_poll", "list_invoices" -> over(turn, name, Map.of());
            case "results" -> over(turn, name, strings(args, "poll_id"));
            case "get_topic" -> over(turn, name, strings(args, "topic"));
            case "explain_invoice" -> over(turn, name, strings(args, "invoice_id"));
            case "propose_vote" -> {
                if (!args.path("option_number").canConvertToInt() && !args.path("option_number").asText().matches("\\d{1,2}"))
                    throw new RuleException("option_number must be an integer.");
                Pending.Vote vote = proposed(over(turn, name, Map.of("option_number", args.path("option_number").asInt())),
                        Pending.Vote.class);
                yield propose(turn, vote, Map.of("option", vote.label()));
            }
            case "propose_question" -> {
                Pending.Question question = proposed(over(turn, name, Map.of("text", args.path("text").asText(""))),
                        Pending.Question.class);
                yield propose(turn, question, Map.of("question", question.text()));
            }
            case "propose_payment" -> propose(turn,
                    proposed(over(turn, name, Map.of("invoice_id", args.path("invoice_id").asText(""))), Pending.Payment.class),
                    Map.of());
            case "propose_application" -> {
                // like a reservation: the phone asks for the details and the few words, then sends it all on the person's yes
                JsonNode started = over(turn, name, strings(args, "path"));
                Map<String, Object> form = new LinkedHashMap<>();
                form.put("fileName", started.path("fileName").asText());
                form.put("path", started.path("path").asText(""));
                if (turn.widgets.stream().noneMatch(w -> w.kind().equals("cvform"))) turn.widgets.add(new Widget("cvform", form));
                yield Map.of("status", "questions_started",
                        "note", "The app now asks the person for their name, e-mail, phone, LinkedIn and a few words about themselves, "
                                + "shows what will be sent and sends the application only after their yes. You never see those details or "
                                + "the file: never ask for them yourself. Reply with one short sentence.");
            }
            case "propose_sign_up" -> {
                Pending.SignUp signUp = proposed(over(turn, name, strings(args, "talk_id")), Pending.SignUp.class);
                yield propose(turn, signUp, Map.of("talk", signUp.title()));
            }
            case "ask_partner_to_dispute" -> askPartner(args.path("invoice_id").asText(""), turn);
            case "show_ui" -> showUi(args, turn);
            case "show_weather" -> widget(turn, args, "weather",
                    () -> fetched(turn, "weather", strings(args, "city"), WeatherService.Forecast.class));
            case "show_talks" -> widget(turn, args, "talks",
                    () -> fetched(turn, "company_talks", Map.of(), CompanyService.Calendar.class));
            case "company_info" -> widget(turn, args, "company",
                    () -> fetched(turn, name, strings(args, "section"), CompanyService.Section.class));
            case "search_company" -> widget(turn, args, "company",
                    () -> fetched(turn, "company_search", Map.of("query", cut(args.path("query").asText(""), 200)),
                            CompanyService.Section.class));
            case "join_company" -> widget(turn, args, "join",
                    () -> fetched(turn, name, strings(args, "path"), CompanyService.Careers.class));
            case "contact_company" -> widget(turn, args, "contact",
                    () -> fetched(turn, name, strings(args, "reason"), CompanyService.Contact.class));
            case "show_speakers" -> widget(turn, args, "speakers", () -> null);
            case "show_menu" -> widget(turn, args, "menu", () -> null);
            case "show_report" -> {
                if (turn.widgets.stream().noneMatch(w -> w.kind().equals("report"))) turn.widgets.add(new Widget("report", null));
                yield Map.of("status", "card_shown",
                        "next", "The card with the download button is on the person's screen. Write one short sentence; do not give a link yourself.");
            }
            case "show_programme" -> widget(turn, args, "programme",
                    () -> fetched(turn, "programme", Map.of(), live.talk.app.programme.ProgrammeService.Programme.class));
            case "reserve_workshop" -> {
                // the phone asks for the name, e-mail and company, then for a yes, and sends them straight to the service: the model never sees them
                var slot = programme.bookable(args.path("session_id").asText(""));
                if (slot.seatsLeft() == 0) throw new RuleException("That session is full.");
                if (turn.widgets.stream().noneMatch(w -> w.kind().equals("reserve"))) turn.widgets.add(new Widget("reserve", slot));
                yield Map.of("status", "questions_started", "seatsLeft", slot.seatsLeft(),
                        "note", "The app now asks the person for their name, e-mail and company in the chat, shows what will be sent and "
                                + "reserves only after their yes. The answers go to the ops team and you never see them: "
                                + "never ask for them yourself.");
            }
            case "request_meeting" -> {
                // like a reservation: the phone asks for the details and the yes, and sends them itself
                String topic = args.path("topic").asText("business");
                if (!live.talk.app.programme.SheetOutbox.TOPICS.containsKey(topic)) topic = "other";
                if (turn.widgets.stream().noneMatch(w -> w.kind().equals("meeting"))) turn.widgets.add(new Widget("meeting", topic));
                yield Map.of("status", "questions_started",
                        "note", "The app now asks the person for their name, e-mail, company and what they want to talk about, shows "
                                + "what will be sent and sends it to the Acme team only after their yes. You never see those details: "
                                + "never ask for them yourself.");
            }
            case "show_current_slide" -> widget(turn, args, "slide",
                    () -> fetched(turn, "talk_now", Map.of(), TalkService.Now.class));
            case "catch_me_up" -> widget(turn, args, "catchup",
                    () -> fetched(turn, "talk_catch_up", Map.of(), TalkService.CatchUp.class));
            case "play_tic_tac_toe" -> {
                // the board is drawn by the app; the game's rules and result live in GameService
                live.talk.app.services.GameService.Game game = games.start(turn.sessionId, args.path("language").asText(""));
                turn.widgets.add(new Widget("tictactoe", game));
                yield Map.of("status", "board_shown", "you_play", "O", "person_plays", "X, and moves first",
                        "next", "The board is on the person's screen. Write one short, playful sentence inviting them to tap a square.");
            }
            case "dev_humour" -> {
                // the line comes from a list checked by hand: the model picks the kind and the language only
                var line = humour.pick(args.path("kind").asText("joke"), args.path("language").asText(""));
                turn.widgets.add(new Widget("humour", line));
                yield Map.of("status", "card_shown", "kind", line.kind(),
                        "next", "The " + line.kind() + " is on the person's screen. Do not repeat it: write one short, playful sentence to go with it.");
            }
            // the demo store: the cards are drawn by the app; the order goes to the Shop agent over A2A after the person's yes
            case "show_store" -> {
                turn.widgets.add(new Widget("store", shop.cart(turn.sessionId)));
                yield Map.of("status", "card_shown", "products", shop.catalogue().stream()
                                .map(p -> Map.of("id", p.id(), "name", p.name(), "price", p.price())).toList(),
                        "credits", shop.balance(turn.sessionId),
                        "next", "The store is on the person's screen; they can tap to add. Write one short sentence. "
                                + "It is a demo: prices are in demo credits and nothing ships.");
            }
            case "add_to_cart" -> {
                int qty = args.path("quantity").asInt(1);
                if (qty < 1 || qty > live.talk.app.services.Shop.MAX_QTY) throw new RuleException("quantity must be 1 to 5.");
                var cart = shop.add(turn.sessionId, args.path("product_id").asText(""), qty);
                turn.widgets.add(new Widget("cart", cart));
                yield Map.of("status", "added", "items", cart.count(), "total", cart.total(), "credits", cart.balance(),
                        "next", "The cart is on the person's screen, with its Check out button. Write one short sentence.");
            }
            case "show_cart" -> {
                var cart = shop.cart(turn.sessionId);
                turn.widgets.add(new Widget("cart", cart));
                yield Map.of("status", "card_shown", "items", cart.count(), "total", cart.total(), "credits", cart.balance());
            }
            case "propose_order" -> {
                Pending.Order order = shop.propose(turn.sessionId);
                yield propose(turn, order, Map.of("order", order.summary(), "total", order.total() + " credits"));
            }
            case "track_order" -> {
                String id = args.path("order_id").asText("");
                if (id.isBlank()) {
                    var latest = shop.latest(turn.sessionId);
                    if (latest == null) throw new RuleException("This person has no order yet.");
                    id = latest.id();
                }
                PartnerDesk.Exchange exchange = shopDesk.track(turn.sessionId, id.toUpperCase(java.util.Locale.ROOT));
                var order = shop.order(turn.sessionId, live.talk.app.services.ShopDesk.orderId(exchange));
                turn.widgets.add(new Widget("tracking", new Tracked(exchange, order)));
                yield Map.of("status", "card_shown", "order", order.id(), "where", order.status(),
                        "next", "The tracking is on the person's screen. Write one short sentence.");
            }
            case "show_my_trace" -> {
                List<Step> last = lastSteps.get(turn.sessionId);
                if (last == null || last.isEmpty()) throw new RuleException("Nothing to show yet: this person has not asked anything before.");
                turn.widgets.add(new Widget("trace", last));
                yield Map.of("status", "card_shown", "steps", last.size(),
                        "next", "The steps of your previous answer are on the person's screen. Write one short sentence inviting them to open each step.");
            }
            default -> throw new RuleException("Unknown tool.");
        };
    }

    /** The steps of each person's last answer, for show_my_trace. Kept in memory and bounded. */
    private final Map<String, List<Step>> lastSteps = new java.util.concurrent.ConcurrentHashMap<>();

    void remember(Turn turn) {
        if (lastSteps.size() > 5000) lastSteps.clear();
        // asking for the trace does not replace the answer being explained
        if (turn.steps().stream().noneMatch(s -> "show_my_trace".equals(s.name()))) lastSteps.put(turn.sessionId, turn.steps());
    }

    private static String cut(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }

    private JsonNode over(Turn turn, String tool, Map<String, Object> arguments) {
        return mcp.call(tool, arguments, turn.sessionId);
    }

    private <T> T fetched(Turn turn, String tool, Map<String, Object> arguments, Class<T> type) {
        return mcp.read(over(turn, tool, arguments), type);
    }

    private <T extends Pending> T proposed(JsonNode result, Class<T> type) {
        return mcp.read(result.path("proposal"), type);
    }

    /** The named arguments the model filled in: blanks and anything else it added are left behind. */
    private static Map<String, Object> strings(JsonNode args, String... names) {
        Map<String, Object> kept = new LinkedHashMap<>();
        for (String name : names)
            if (!args.path(name).asText("").isBlank()) kept.put(name, args.path(name).asText());
        return kept;
    }

    /** The data component that draws each kind of fetched data, filled by the app with the exact figures. */
    public static final Map<String, String> DATA_CARDS = Map.of("weather", "WeatherCard", "talks", "TalksCard",
            "company", "CompanyCard", "join", "CareersCard", "contact", "ContactCard", "speakers", "SpeakersCard",
            "menu", "MenuCard", "slide", "SlideCard", "catchup", "CatchUpCard", "programme", "ProgrammeCard");

    /**
     * Fetches data for the answer and hands it to the model, which then designs the screen with show_ui. If it
     * designs none, the app draws the standard card for this data.
     */
    private Object widget(Turn turn, JsonNode args, String kind, java.util.function.Supplier<Object> data) {
        if (turn.fetched.size() >= MAX_WIDGETS && !turn.fetched.containsKey(kind))
            throw new RuleException("Two kinds of data are enough for one answer.");
        Object value = data.get();
        turn.fetched.put(kind, value);
        Map<String, Object> reply = new LinkedHashMap<>();
        reply.put("status", "data_ready");
        if (value != null) reply.put("data", value);
        reply.put("next", "Now design the answer with show_ui, shaped by what the person asked: a Heading or Text that answers "
                + "them, " + DATA_CARDS.get(kind) + " where this data should appear (the app fills it with these exact figures), "
                + "Bullets of the facts that matter to them if useful, and up to three Buttons with the ask event for natural "
                + "follow-ups. Then write one short sentence.");
        return reply;
    }

    private Object askPartner(String invoiceId, Turn turn) {
        // refuse before delegating: no task is opened whose answer could not be offered
        if (turn.proposal != null) throw new RuleException(ONE_PROPOSAL);
        PartnerDesk.Exchange exchange = partner.dispute(turn.sessionId, invoiceId);
        Map<String, Object> reply = new LinkedHashMap<>();
        reply.put("partner", "Partner Billing Agent");
        reply.put("taskState", exchange.state());
        reply.put("partnerSays", exchange.says());
        PartnerDesk.offerOf(exchange).ifPresent(offer -> {
            turn.proposal = offer;
            reply.put("status", "awaiting_human_confirmation");
        });
        return reply;
    }

    private Object currentPoll() {
        PollService.State state = polls.current();
        if (state.pollId() == null) return Map.of("message", "No vote is open right now.");
        PollService.Poll poll = polls.find(state.pollId()).orElseThrow();
        return Map.of("pollId", poll.id(), "question", poll.q(), "open", state.open(),
                "options", IntStream.range(0, poll.o().size())
                        .mapToObj(i -> Map.of("number", i + 1, "text", poll.o().get(i))).toList());
    }

    private Object propose(Turn turn, Pending proposal, Map<String, String> details) {
        // one proposal per turn: the person confirms exactly what the card shows
        if (turn.proposal != null)
            throw new RuleException(ONE_PROPOSAL);
        turn.proposal = proposal;
        Map<String, String> reply = new LinkedHashMap<>(details);
        reply.put("status", "awaiting_human_confirmation");
        return reply;
    }

    private Object showUi(JsonNode args, Turn turn) {
        JsonNode screen = normalize(args);
        String problem = validator.problem(screen).orElse(null);
        if (problem == null) problem = ungrounded(screen, turn);
        trace.log("FrontAgent", "show_ui", problem == null);
        if (problem != null) throw new RuleException(problem);
        turn.ui = screen;
        return Map.of("ok", true, "components", screen.get("components").size());
    }

    private static final Pattern NUMBER = Pattern.compile("\\p{Nd}+");

    /**
     * A data card shows only data fetched this turn, and any figure the model writes on the screen must appear in
     * what the tools returned this turn, in what the person wrote, or in what is on the big screen.
     */
    private String ungrounded(JsonNode screen, Turn turn) {
        for (JsonNode c : screen.path("components")) {
            String type = c.path("component").asText();
            for (Map.Entry<String, String> card : DATA_CARDS.entrySet())
                if (card.getValue().equals(type) && !turn.fetched.containsKey(card.getKey()))
                    return type + " shows data fetched in this answer: call its data tool first.";
        }
        String known = turn.results + "\n" + turn.said + "\n" + screenContext();
        for (JsonNode c : screen.path("components")) {
            List<String> words = new ArrayList<>(List.of(c.path("text").asText(""), c.path("label").asText("")));
            c.path("items").forEach(item -> words.add(item.asText("")));
            for (String word : words) {
                var m = NUMBER.matcher(word);
                while (m.find())
                    if (!known.contains(m.group()))
                        return "The figure " + m.group() + " is not in the data you fetched. Show figures only through the data "
                                + "components, or copy them exactly from a tool result.";
            }
        }
        return null;
    }

    /** Local models often send the list as a string or pad components with empty properties. */
    private JsonNode normalize(JsonNode args) {
        JsonNode components = args.path("components");
        if (components.isTextual()) {
            try {
                components = json.readTree(components.asText());
            } catch (JsonProcessingException e) {
                return args;
            }
        }
        if (!components.isArray()) return args;
        ArrayNode clean = json.createArrayNode();
        for (JsonNode c : components) {
            if (c instanceof ObjectNode object) {
                ObjectNode copy = object.deepCopy();
                copy.properties().stream()
                        .filter(e -> e.getValue().isNull() || (e.getValue().isTextual() && e.getValue().asText().isEmpty()))
                        .map(Map.Entry::getKey).toList().forEach(copy::remove);
                repair(copy);
                clean.add(copy);
            } else {
                clean.add(c);
            }
        }
        ObjectNode screen = json.createObjectNode();
        screen.set("components", clean);
        return screen;
    }

    /** Common slips are mapped to the A2UI shape; the result still has to pass the allowlist. */
    private void repair(ObjectNode component) {
        if (!component.has("component") && component.has("type"))
            component.set("component", component.remove("type"));
        JsonNode action = component.path("action");
        String name = null, value = null;
        if (action.isTextual() && action.asText().contains(":")) {
            name = action.asText().substring(0, action.asText().indexOf(':'));
            value = action.asText().substring(name.length() + 1);
        } else if (action.isObject() && action.size() == 1 && !action.has("event")) {
            var only = action.properties().iterator().next();
            if (only.getValue().isValueNode()) {
                name = only.getKey();
                value = only.getValue().asText();
            }
        }
        if (name == null) return;
        ObjectNode context = json.createObjectNode();
        switch (name) {
            case "send", "ask" -> { name = "ask"; context.put("text", value); }
            case "pay" -> context.put("invoiceId", value);
            case "vote" -> {
                if (!value.matches("\\d{1,2}")) return;
                context.put("option", Integer.parseInt(value));
            }
            default -> { return; }
        }
        ObjectNode event = json.createObjectNode().put("name", name);
        event.set("context", context);
        component.set("action", json.createObjectNode().set("event", event));
    }

    private static ToolSpecification tool(String name, String description, JsonObjectSchema parameters) {
        return ToolSpecification.builder().name(name).description(description).parameters(parameters).build();
    }

    /** The data tools take only their own arguments: the screen is designed afterwards with show_ui. */
    private static JsonObjectSchema.Builder card() {
        return JsonObjectSchema.builder();
    }

    private static List<ToolSpecification> specs(List<String> topics, CompanyService company, List<String> workshops) {
        JsonObjectSchema none = JsonObjectSchema.builder().build();
        JsonObjectSchema invoiceId = JsonObjectSchema.builder().addStringProperty("invoice_id").required("invoice_id").build();
        JsonStringSchema string = JsonStringSchema.builder().build();
        JsonObjectSchema event = JsonObjectSchema.builder().addStringProperty("name")
                .addProperty("context", JsonObjectSchema.builder().addIntegerProperty("option")
                        .addStringProperty("invoiceId").addStringProperty("text").build())
                .required("name").build();
        JsonObjectSchema component = JsonObjectSchema.builder()
                .addStringProperty("id").addStringProperty("component")
                .addProperty("children", JsonArraySchema.builder().items(string).build())
                .addStringProperty("text")
                .addProperty("items", JsonArraySchema.builder().items(string).build())
                .addStringProperty("label").addProperty("action", JsonObjectSchema.builder().addProperty("event", event).build())
                .addStringProperty("pollId").addStringProperty("invoiceId")
                .required("id", "component").build();
        List<ToolSpecification> all = new ArrayList<>();
        all.add(tool("current_poll", "PollService: returns the vote currently on the big screen, with numbered options.", none));
        all.add(tool("propose_vote", "PollService: propose a vote for the current poll by option number. Only proposes; the person confirms with a button.",
                JsonObjectSchema.builder().addIntegerProperty("option_number").required("option_number").build()));
        all.add(tool("propose_question", "QuestionService: propose a question for the speakers. Only proposes; the person confirms with a button.",
                JsonObjectSchema.builder().addStringProperty("text").required("text").build()));
        all.add(tool("results", "ResultsService: live results of a poll (default: current).",
                JsonObjectSchema.builder().addStringProperty("poll_id").build()));
        all.add(tool("list_invoices", "InvoiceService: demo invoices and wallet balance.", none));
        all.add(tool("explain_invoice", "InvoiceService: line items and the reason an invoice changed. ids: 2026-09, 2026-10.", invoiceId));
        all.add(tool("propose_payment", "InvoiceService: propose paying an invoice from the wallet. Call it only when the person asks to pay; never for a question about an invoice. Only proposes; the person confirms with a button.", invoiceId));
        all.add(tool("ask_partner_to_dispute", "Partner Billing Agent, another company's agent reached over A2A: open a dispute about the marketplace data bundle charge on an invoice. Call it only when the person asks to dispute or contest a charge, or to get a refund. The partner proposes a resolution; nothing changes until the person confirms with a button.", invoiceId));
        all.add(tool("get_topic", "ContentService: talk content. Topics: " + String.join(", ", topics) + ".",
                JsonObjectSchema.builder().addStringProperty("topic").required("topic").build()));
        all.add(tool("show_ui", "Show an interactive A2UI screen in the chat. components is a flat list with unique ids; "
                        + "one has id root. Each has id and component. Layout: Column, Row, Card {children:[ids]}. Content: Heading {text}; "
                        + "Text {text}; Bullets {items:[strings]}; Button {label, action:{event:{name, context}}} where name is "
                        + "vote with context {option}, pay with context {invoiceId}, or ask with context {text}. "
                        + "Data components, filled with real figures by the app: VoteChoices {pollId?} tappable options of the open vote; "
                        + "ResultsChart {pollId?} results; InvoiceView {invoiceId} invoice with its pay button; and, once their data "
                        + "tool was called in this answer, WeatherCard, TalksCard, CompanyCard, CareersCard, ContactCard, SpeakersCard, "
                        + "MenuCard, SlideCard, CatchUpCard, ProgrammeCard {} (no properties). Any figure you write yourself must be copied from a "
                        + "tool result. "
                        + "Give each component only the properties of its type. Any other component is blocked.",
                JsonObjectSchema.builder().addProperty("components", JsonArraySchema.builder().items(component).build())
                        .required("components").build()));
        all.add(tool("show_weather", "WeatherService: fetch the live weather (now, the next days and the talk day), drawn by WeatherCard. Leave city out for the event's city.",
                card().addStringProperty("city", "City name only, in English").build()));
        all.add(tool("show_talks", "CompanyService: fetch Acme's talks at the event, drawn by TalksCard with the countdown and add-to-calendar.",
                card().build()));
        all.add(tool("company_info", "CompanyService: fetch facts about Acme, the Acme company in Casablanca, from company.com, drawn by CompanyCard.",
                card().addEnumProperty("section", company.sections()).build()));
        all.add(tool("search_company", "CompanyService: search Acme's information for the matching lines, drawn by CompanyCard. Use it for a specific question about Acme, such as its clients, its services or where it is.",
                card().addStringProperty("query", "The question as a few English keywords").required("query").build()));
        all.add(tool("join_company", "CompanyService: fetch career paths at Acme, drawn by CareersCard. Set path only if the person said where they are in their career.",
                card().addEnumProperty("path", company.careerPathNames()).build()));
        all.add(tool("contact_company", "CompanyService: fetch the official ways to contact Acme, drawn by ContactCard.",
                card().addEnumProperty("reason", CompanyService.REASONS).build()));
        all.add(tool("propose_application", "ApplicationService: start the person's application to Acme with the CV they attached. Call it only when a CV is attached and they want to apply. Set path only if they said where they are in their career. The app itself then asks for their details and waits for their yes; never ask for them yourself.",
                JsonObjectSchema.builder().addEnumProperty("path", company.careerPathNames()).build()));
        all.add(tool("propose_sign_up", "EventService: propose adding the person to the list of one of Acme's talks, so they get its calendar entry. Call it when they ask to be added to, or to sign up for, a talk. Only proposes; the person confirms with a button.",
                JsonObjectSchema.builder().addEnumProperty("talk_id", company.talkIds()).build()));
        all.add(tool("show_speakers", "Get this talk and its speakers, drawn by SpeakersCard.", card().build()));
        all.add(tool("show_report", "ContentService: show the card to download this talk's take-home report, a short PDF in French. Use it when the person asks for the report, a summary document to keep, the PDF or the slides to take home.",
                card().build()));
        all.add(tool("show_current_slide", "TalkService: fetch the slide on the big screen now, drawn by SlideCard. Use it for where the talk is, what this slide means, or to explain it.",
                card().build()));
        all.add(tool("catch_me_up", "TalkService: fetch what the talk has covered so far, drawn by CatchUpCard, for someone who joined late or lost the thread.",
                card().build()));
        all.add(tool("play_tic_tac_toe", "GameService: start a game of tic-tac-toe against you, drawn as a board the person taps. Use it when they want to play a game or tic-tac-toe. language: the one they write in.",
                JsonObjectSchema.builder().addEnumProperty("language", live.talk.app.services.GameService.LANGUAGES).build()));
        all.add(tool("dev_humour", "HumourService: show a developer joke or a developer's excuse, drawn as a card. Use it when the person asks for a joke, a laugh or an excuse. kind: joke or excuse. language: the one they write in.",
                JsonObjectSchema.builder().addEnumProperty("kind", List.of("joke", "excuse"))
                        .addEnumProperty("language", List.of("English", "French")).build()));
        all.add(tool("show_my_trace", "Show the steps of your previous answer to this person: the guard, the model calls, the tools and the screen checks. Call it ONLY when they explicitly ask how you answered, what you just did, or to see under the hood. Never call it on your own.",
                JsonObjectSchema.builder().build()));
        all.add(tool("show_store", "ShopService: show the talk's demo store, drawn by the app with its products and prices in demo credits. Use it when the person wants to shop, buy something, see the products or the merch.",
                JsonObjectSchema.builder().build()));
        all.add(tool("add_to_cart", "ShopService: add a product to the person's cart and show the cart. Use the product ids from show_store.",
                JsonObjectSchema.builder().addEnumProperty("product_id", live.talk.app.services.Shop.CATALOGUE.stream()
                        .map(live.talk.app.services.Shop.Product::id).toList()).addIntegerProperty("quantity").required("product_id").build()));
        all.add(tool("show_cart", "ShopService: show the person's cart, with its total and their demo credits.", JsonObjectSchema.builder().build()));
        all.add(tool("propose_order", "ShopService: propose paying for the whole cart with demo credits. Call it only when the person asks to check out, order or pay for their cart. Only proposes; the person confirms with a button, then Acme's Shop agent takes the order over A2A.",
                JsonObjectSchema.builder().build()));
        all.add(tool("track_order", "Acme Shop Agent, another team's agent reached over A2A: say where one of the person's orders is (placed, packed, shipped, delivered). Leave order_id out for their latest order.",
                JsonObjectSchema.builder().addStringProperty("order_id", "Like ORD-AB12CD").build()));
        all.add(tool("show_menu", "Get everything this app can do, drawn by MenuCard. Use it for 'what can you do?' and when a request is outside your abilities.",
                card().build()));
        all.add(tool("show_programme", "ProgrammeService: fetch Acme's programme for the day at the event (workshops and Espace Acme sessions "
                + "to reserve, the quiz, the free talks), with places left, drawn by ProgrammeCard.", card().build()));
        all.add(tool("reserve_workshop", "ProgrammeService: start the reservation of one workshop or Espace Acme session. The app itself then asks the person "
                + "for their name, e-mail and company in the chat and waits for their yes; never ask for them yourself.",
                JsonObjectSchema.builder().addEnumProperty("session_id", workshops).required("session_id").build()));
        all.add(tool("request_meeting", "ContactService: start a meeting request with the Acme team (a project, a job, a "
                + "partnership). The app itself then asks the person for their name, e-mail, company and message in the chat and waits "
                + "for their yes; never ask for them yourself.",
                JsonObjectSchema.builder().addEnumProperty("topic", List.of("business", "jobs", "partnership", "other")).required("topic").build()));
        return List.copyOf(all);
    }
}
