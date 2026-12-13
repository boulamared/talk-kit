package live.talk.app.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.json.JsonArraySchema;
import dev.langchain4j.model.chat.request.json.JsonIntegerSchema;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import dev.langchain4j.model.chat.request.json.JsonStringSchema;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import live.talk.app.core.Changes;
import live.talk.app.core.Trace;
import live.talk.app.services.DeckService;
import live.talk.app.services.PollService;
import live.talk.app.services.ResultsService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Designs the screens everyone sees, once each, however many devices are connected: a vote screen when a
 * poll first opens and a result screen when it closes. The model only ever receives fixed poll text and
 * totals, never anything an attendee typed. A standard screen is used whenever the model fails.
 */
@Component
public class ScreenDirector {
    /** status: generating or ready. source: ai or standard. */
    public record Screen(String pollId, String status, String source, JsonNode ui, Long millis) {}

    /** The votes the recap is about, with their totals from the voting service, and its designed screen. */
    public record Recap(List<ResultsService.Results> votes, Screen screen) {}

    private static final Logger log = LoggerFactory.getLogger(ScreenDirector.class);
    private static final int ATTEMPTS = 3;

    private final Map<String, Screen> screens = new ConcurrentHashMap<>();
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private final PollService polls;
    private final ResultsService results;
    private final AgentService agent;
    private final Trace trace;
    private final Changes changes;
    private final DeckService deck;
    private final ObjectMapper json;
    private final boolean ai;
    private final int timeoutSeconds;
    @Value("${app.screens.language}")
    private String language;

    public ScreenDirector(PollService polls, ResultsService results, AgentService agent, Trace trace, Changes changes,
                          ObjectMapper json, DeckService deck, @Value("${app.screens.ai}") boolean ai,
                          @Value("${app.screens.timeout-seconds}") int timeoutSeconds) {
        this.polls = polls;
        this.deck = deck;
        this.results = results;
        this.agent = agent;
        this.trace = trace;
        this.changes = changes;
        this.json = json;
        this.ai = ai;
        this.timeoutSeconds = timeoutSeconds;
    }

    /** The language everything the AI writes for the room is in. */
    String language() {
        return language;
    }

    private static String voteKey(String pollId) {
        return "vote:" + pollId;
    }

    /** A new round or a changed count gives a new key, so a stale result screen is never shown. */
    private static String resultKey(PollService.State state, ResultsService.Results r) {
        return "result:" + r.pollId() + ":" + state.round() + ":" + r.results().stream().map(l -> "" + l.votes()).toList();
    }

    public Screen voteScreen(PollService.State state) {
        return state.pollId() == null ? null : screens.get(voteKey(state.pollId()));
    }

    public Screen resultScreen(PollService.State state, ResultsService.Results r) {
        return r == null || state.open() || !state.opened() || r.total() == 0 ? null : screens.get(resultKey(state, r));
    }

    /** Only while the talk is on its recap slide. */
    public Recap recap() {
        if (!"recap".equals(deck.position().view())) return null;
        List<ResultsService.Results> voted = voted();
        return new Recap(voted, voted.isEmpty() ? null : screens.get(recapKey(voted)));
    }

    private List<ResultsService.Results> voted() {
        return polls.all().stream().map(p -> results.compute(p.id())).filter(r -> r.total() > 0).toList();
    }

    private static String recapKey(List<ResultsService.Results> voted) {
        return "recap:" + voted.stream().map(r -> r.pollId() + r.results().stream().map(l -> "" + l.votes()).toList()).toList();
    }

    @Scheduled(fixedDelay = 400)
    void tick() {
        if ("recap".equals(deck.position().view())) {
            List<ResultsService.Results> voted = voted();
            if (!voted.isEmpty())
                start(recapKey(voted), "recap", () -> designRecap(voted), () -> standardRecap(voted));
        }
        PollService.State state = polls.state();
        if (state.pollId() == null) return;
        PollService.Poll poll = polls.find(state.pollId()).orElseThrow();
        if (state.open()) {
            start(voteKey(poll.id()), poll.id(), () -> designVote(poll), () -> standardVote());
        } else if (state.opened()) {
            ResultsService.Results r = results.compute(poll.id());
            if (r.total() > 0)
                start(resultKey(state, r), poll.id(), () -> designResult(r), () -> standardResult(r));
        }
    }

    private void start(String key, String pollId, Supplier<JsonNode> design, Supplier<JsonNode> standard) {
        if (screens.putIfAbsent(key, new Screen(pollId, "generating", null, null, null)) != null) return;
        changes.bump();
        workers.execute(() -> {
            long began = System.currentTimeMillis();
            JsonNode ui = null;
            try {
                if (ai && agent.model() != null) ui = design.get();
            } catch (RuntimeException e) {
                log.warn("Screen design failed: {}", ModelFailure.describe(e));
            }
            boolean designed = ui != null;
            screens.put(key, new Screen(pollId, "ready", designed ? "ai" : "standard",
                    designed ? ui : standard.get(), System.currentTimeMillis() - began));
            changes.bump();
        });
    }

    JsonNode standardVote() {
        return json.createObjectNode().put("layout", "cards");
    }

    JsonNode standardResult(ResultsService.Results r) {
        int leader = IntStream.range(0, r.results().size()).boxed()
                .max((a, b) -> Integer.compare(r.results().get(a).votes(), r.results().get(b).votes())).orElse(0);
        ObjectNode screen = json.createObjectNode().put("mood", "close");
        ArrayNode list = screen.putArray("components");
        list.addObject().put("type", "Headline").put("text", "The room has spoken");
        list.addObject().put("type", "Chart").put("style", "bars").put("highlight", leader + 1);
        list.addObject().put("type", "Insight").put("text", r.summary());
        return screen;
    }

    private JsonNode designVote(PollService.Poll poll) {
        String brief = "Design the voting screen shown on phones for this question.\nQuestion: " + poll.q() + "\nOptions:\n"
                + numbered(poll.o())
                + "\nChoose layout: spectrum when the options form a scale from one extreme to another, grid for four short "
                + "unordered choices, cards otherwise. Write a hook: one lively sentence inviting people to answer, without "
                + "favouring any option. Give one emoji per option, in order. Write the hook in " + language + ".";
        JsonObjectSchema schema = JsonObjectSchema.builder()
                .addEnumProperty("layout", List.of("cards", "grid", "spectrum"))
                .addStringProperty("hook")
                .addProperty("icons", JsonArraySchema.builder().items(JsonStringSchema.builder().build()).build())
                .required("layout", "hook", "icons").build();
        return ask("render_vote", schema, brief, ui -> ScreenCatalog.voteProblem(ui, poll.o().size()).orElse(null));
    }

    private JsonNode designResult(ResultsService.Results r) {
        StringBuilder data = new StringBuilder("The vote has closed. Design the result screen for the big screen and the phones.\n")
                .append("Question: ").append(r.question()).append("\nTotal votes: ").append(r.total())
                .append("\nShape: ").append(ScreenCatalog.shape(r)).append("\nResults:\n");
        for (int i = 0; i < r.results().size(); i++) {
            var line = r.results().get(i);
            data.append(i + 1).append(". ").append(line.option()).append(" — votes: ").append(line.votes())
                    .append(", share: ").append(line.percent()).append("%\n");
        }
        data.append("""
                Pick the screen that best tells this particular result. Use 3 or 4 components, in display order:
                Headline {text}: the finding in a few words.
                Chart {style: bars|donut|podium, highlight?: option number}: exactly one. The app draws the real numbers.
                Insight {text}: what this says about the room, one or two sentences.
                Spotlight {option, text}: comment on one noteworthy option, including one nobody chose.
                Versus {first, second, text}: use when two options compete.
                Provocation {text}: a question the speaker can ask the room next.
                Set mood to consensus, split, close or surprise.
                Let the shape of the result decide the design:
                - the top two nearly tied: mood close, a Versus between them, podium or bars.
                - one option with more than half the votes: mood consensus, donut with that option highlighted.
                - votes spread over three or more options: mood split, podium.
                - an unexpected leader or an option nobody chose: consider mood surprise and a Spotlight.
                Always end with a Provocation.
                Never write digits or percentages in any text: refer to options in words and let the app show figures.
                Only claim what the results support. With very few votes, say the sample is small.
                Write "most", "mostly" or "majority" only when the shape says one option has a majority. Otherwise
                write naturally about what came first, ahead of the others.""")
                .append("\nThe question and options above are in English. Write every text in ").append(language)
                .append(", naming the options in ").append(language).append(" too.");
        JsonObjectSchema component = JsonObjectSchema.builder()
                .addEnumProperty("type", List.of("Headline", "Chart", "Insight", "Spotlight", "Versus", "Provocation"))
                .addStringProperty("text").addEnumProperty("style", List.of("bars", "donut", "podium"))
                .addProperty("highlight", JsonIntegerSchema.builder().build())
                .addProperty("option", JsonIntegerSchema.builder().build())
                .addProperty("first", JsonIntegerSchema.builder().build())
                .addProperty("second", JsonIntegerSchema.builder().build())
                .required("type").build();
        JsonObjectSchema schema = JsonObjectSchema.builder()
                .addEnumProperty("mood", List.of("consensus", "split", "close", "surprise"))
                .addProperty("components", JsonArraySchema.builder().items(component).build())
                .required("mood", "components").build();
        return ask("render_results", schema, data.toString(),
                ui -> ScreenCatalog.resultProblem(ui, r.results().size())
                        .or(() -> ui.findValuesAsText("text").stream()
                                .map(words -> ScreenCatalog.claimProblem(words, r)).flatMap(Optional::stream).findFirst())
                        .orElse(null));
    }

    JsonNode standardRecap(List<ResultsService.Results> voted) {
        ObjectNode screen = json.createObjectNode().put("headline", "What you told us");
        ArrayNode lines = screen.putArray("lines");
        for (int i = 0; i < voted.size(); i++) lines.addObject().put("vote", i + 1);
        return screen;
    }

    private JsonNode designRecap(List<ResultsService.Results> voted) {
        StringBuilder data = new StringBuilder("The talk is ending. Write the recap of what this audience voted.\n");
        for (int v = 0; v < voted.size(); v++) {
            var r = voted.get(v);
            data.append("Vote ").append(v + 1).append(": ").append(r.question()).append(" (total votes: ").append(r.total())
                    .append(") — shape: ").append(ScreenCatalog.shape(r)).append('\n');
            for (var line : r.results())
                data.append("  - ").append(line.option()).append(": ").append(line.votes()).append('\n');
        }
        data.append("""
                headline: the thread that connects these answers, in a few words.
                lines: exactly one per vote, in order: {vote: its number, text: one short sentence on what that answer says
                about the room. Do not just repeat the option and never give counts, in digits or words}.
                The app shows each question, its top answer and the figures next to your sentence.
                closing: one question the audience can take back to work on Monday.
                Never write digits or percentages. Name ties as ties. Only claim what the votes support.
                In a line, write "most", "mostly" or "majority" only when that vote's shape says one option has a
                majority. For the others, write a natural sentence about what came first, for example
                "Accountability tops the list of worries." In the headline and closing, use those words only if
                every vote had a majority.""")
                .append("\nThe questions and options above are in English. Write every text in ").append(language).append('.');
        JsonObjectSchema line = JsonObjectSchema.builder().addProperty("vote", JsonIntegerSchema.builder().build())
                .addStringProperty("text").required("vote", "text").build();
        JsonObjectSchema schema = JsonObjectSchema.builder().addStringProperty("headline")
                .addProperty("lines", JsonArraySchema.builder().items(line).build())
                .addStringProperty("closing").required("headline", "lines", "closing").build();
        return ask("render_recap", schema, data.toString(),
                ui -> ScreenCatalog.recapProblem(ui, voted.size())
                        .or(() -> ScreenCatalog.recapClaimProblem(ui, voted)).orElse(null));
    }

    private static String numbered(List<String> options) {
        return String.join("\n", IntStream.range(0, options.size()).mapToObj(i -> (i + 1) + ". " + options.get(i)).toList());
    }

    /** One tool, validated; a refused screen goes back to the model once with the reason. */
    JsonNode ask(String tool, JsonObjectSchema schema, String brief, Function<JsonNode, String> check) {
        return ask("You design screens for a live conference talk.", tool, schema, brief, check);
    }

    /** The same, for a model in another role, such as a game player. */
    JsonNode ask(String role, String tool, JsonObjectSchema schema, String brief, Function<JsonNode, String> check) {
        return ask(role, tool, schema, brief, check, timeoutSeconds);
    }

    /** The same, with its own time limit for a long answer. */
    JsonNode ask(String role, String tool, JsonObjectSchema schema, String brief, Function<JsonNode, String> check, int seconds) {
        StreamingChatModel model = agent.model();
        List<ChatMessage> messages = new ArrayList<>(List.of(
                SystemMessage.from(role + " Answer only by calling the " + tool + " tool."),
                UserMessage.from(brief)));
        var spec = ToolSpecification.builder().name(tool).description("Give your answer.").parameters(schema).build();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
            AiMessage answer;
            try {
                answer = call(model, ChatRequest.builder().messages(messages).toolSpecifications(spec).build(), deadline);
            } catch (RuntimeException e) {
                // a busy provider says how long to wait: wait that long once or twice, if the time allows
                long wait = ModelFailure.retryAfterMillis(e);
                if (wait < 0 || attempt == ATTEMPTS - 1 || System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(wait) > deadline) throw e;
                log.info("Model busy, trying again in {} ms", wait);
                try {
                    Thread.sleep(wait);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
                continue;
            }
            if (!answer.hasToolExecutionRequests()) {
                messages.add(answer);
                messages.add(UserMessage.from("Call the " + tool + " tool."));
                continue;
            }
            ToolExecutionRequest request = answer.toolExecutionRequests().get(0);
            JsonNode ui = parse(request.arguments());
            String problem = ui == null ? "arguments must be valid JSON" : check.apply(ui);
            trace.log("ScreenAgent", tool, problem == null);
            if (problem == null) return ui;
            log.info("Screen refused: {}", problem);
            messages.add(answer);
            for (ToolExecutionRequest each : answer.toolExecutionRequests())
                messages.add(ToolExecutionResultMessage.from(each, "{\"error\":\"" + problem.replace('"', '\'') + "\"}"));
        }
        return null;
    }

    private JsonNode parse(String arguments) {
        try {
            JsonNode node = json.readTree(Objects.requireNonNullElse(arguments, ""));
            strip(node);
            return node;
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    /** Models often pad objects with nulls or empty strings for properties they do not use. */
    private static void strip(JsonNode node) {
        if (node instanceof ObjectNode object) {
            object.properties().stream()
                    .filter(e -> e.getValue().isNull() || (e.getValue().isTextual() && e.getValue().asText().isEmpty()))
                    .map(Map.Entry::getKey).toList().forEach(object::remove);
        }
        if (node != null) node.forEach(ScreenDirector::strip);
    }

    private static AiMessage call(StreamingChatModel model, ChatRequest request, long deadline) {
        CompletableFuture<ChatResponse> done = new CompletableFuture<>();
        model.chat(request, new StreamingChatResponseHandler() {
            @Override
            public void onPartialResponse(String partial) {}

            @Override
            public void onCompleteResponse(ChatResponse response) {
                done.complete(response);
            }

            @Override
            public void onError(Throwable error) {
                done.completeExceptionally(error);
            }
        });
        try {
            return done.get(Math.max(1, deadline - System.nanoTime()), TimeUnit.NANOSECONDS).aiMessage();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (ExecutionException | TimeoutException e) {
            throw new IllegalStateException(e);
        }
    }
}
