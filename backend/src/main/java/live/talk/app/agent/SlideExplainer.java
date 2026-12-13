package live.talk.app.agent;

import com.fasterxml.jackson.databind.JsonNode;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import live.talk.app.core.RuleException;
import live.talk.app.services.TalkService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * "Explain it simply": written by the model once per slide and shown to everyone who asks, so a full room
 * costs one call a slide. The model receives only what the slide showed and the talk's prepared notes,
 * never anything an attendee typed.
 */
@Component
public class SlideExplainer {
    public record Explanation(String plain, String why) {}

    private static final Logger log = LoggerFactory.getLogger(SlideExplainer.class);
    static final int MAX_CALLS = 60, MAX_TEXT = 320;
    private static final String SORRY = "I can't write an explanation right now. The slide's own words are on its card.";
    private static final Pattern NUMBER = Pattern.compile("\\p{Nd}+");

    private final Function<String, Explanation> writer;
    private final int waitSeconds;
    private final Map<String, CompletableFuture<Explanation>> written = new ConcurrentHashMap<>();
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private final AtomicInteger calls = new AtomicInteger();
    private final java.util.function.BooleanSupplier available;

    @Autowired
    public SlideExplainer(ScreenDirector screens, AgentService agent) {
        this(brief -> ask(screens, brief), () -> agent.model() != null, 30);
    }

    SlideExplainer(Function<String, Explanation> writer, java.util.function.BooleanSupplier available, int waitSeconds) {
        this.writer = writer;
        this.available = available;
        this.waitSeconds = waitSeconds;
    }

    public boolean available() {
        return available.getAsBoolean();
    }

    /** Only a slide the room has seen whole is explained, so one explanation serves it for good. */
    public static boolean explainable(TalkService.Slide slide) {
        return slide.vote() == null && slide.complete() && !slide.points().isEmpty();
    }

    public Explanation explain(TalkService.Slide slide) {
        if (!available()) throw new RuleException(SORRY);
        if (!explainable(slide)) throw new RuleException("I can explain a slide once all of it has been shown.");
        String source = source(slide);
        CompletableFuture<Explanation> mine = new CompletableFuture<>();
        CompletableFuture<Explanation> first = written.putIfAbsent(source, mine);
        CompletableFuture<Explanation> result = first != null ? first : mine;
        if (first == null) {
            if (calls.incrementAndGet() > MAX_CALLS) {
                written.remove(source);
                throw new RuleException(SORRY);
            }
            workers.execute(() -> {
                try {
                    Explanation made = writer.apply(source);
                    if (made == null || problem(made, source) != null) throw new IllegalStateException("refused");
                    mine.complete(made);
                } catch (RuntimeException e) {
                    log.warn("Slide explanation failed: {}", ModelFailure.describe(e));
                    written.remove(source); // a later tap may try again
                    mine.completeExceptionally(e);
                }
            });
        }
        try {
            return result.get(waitSeconds, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuleException(SORRY);
        } catch (ExecutionException e) {
            throw new RuleException(SORRY);
        } catch (TimeoutException e) {
            throw new RuleException("Still writing it. Tap again in a moment.");
        }
    }

    private static String source(TalkService.Slide slide) {
        StringBuilder text = new StringBuilder("Chapter: ").append(slide.chapter()).append("\nSlide title: ")
                .append(slide.title()).append("\nOn the slide:\n");
        slide.points().forEach(p -> text.append("- ").append(p).append('\n'));
        if (slide.takeaway() != null) text.append("Takeaway: ").append(slide.takeaway()).append('\n');
        slide.notes().forEach(topic -> {
            text.append("Prepared notes, ").append(topic.title()).append(":\n");
            topic.points().forEach(p -> text.append("- ").append(p).append('\n'));
        });
        return text.toString();
    }

    /** Length limits, and no number the slide itself did not have. */
    static String problem(Explanation e, String source) {
        for (String text : new String[] {e.plain(), e.why()}) {
            if (text == null || text.isBlank() || text.length() > MAX_TEXT)
                return "plain and why are each required, at most " + MAX_TEXT + " characters";
            Matcher number = NUMBER.matcher(text);
            while (number.find())
                if (!Pattern.compile("(?<!\\p{Nd})" + number.group() + "(?!\\p{Nd})").matcher(source).find())
                    return "do not use numbers that are not on the slide";
        }
        return null;
    }

    private static Explanation ask(ScreenDirector screens, String source) {
        JsonObjectSchema schema = JsonObjectSchema.builder().addStringProperty("plain").addStringProperty("why")
                .required("plain", "why").build();
        JsonNode answer = screens.ask("explain_slide", schema,
                "Someone in the room wants this slide explained. Use only what is below; add no facts, names, products or "
                        + "numbers of your own. plain: what the slide says, in everyday English, at most two short sentences. "
                        + "why: why it matters to a team building software, one short sentence.\n\n" + source,
                ui -> problem(new Explanation(ui.path("plain").asText(""), ui.path("why").asText("")), source));
        return answer == null ? null : new Explanation(answer.path("plain").asText(), answer.path("why").asText());
    }
}
