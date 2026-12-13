package live.talk.app.services;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.text.Normalizer;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.Map;
import live.talk.app.core.RuleException;
import live.talk.app.core.Trace;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

/**
 * Acme's public information, the Acme talks at the event, and the official ways to join or reach Acme.
 * It all comes from company.json, a dated snapshot, so nothing is fetched or made up while the room is using it.
 * It takes no personal data: joining and contacting happen on Acme's own pages.
 */
@Service
public class CompanyService {
    public record Figure(String value, String label) {}

    public record Share(String label, int percent) {}

    public record Section(String id, String title, List<String> points, List<Figure> figures, List<Share> shares,
                          String url, String checked) {}

    public record Talk(String id, String title, List<String> speakers, String date, String time, String room) {}

    public record Calendar(String event, String date, long daysAway, List<Talk> talks) {}

    public record CareerPath(String id, String label, String text) {}

    public record Careers(String url, String focus, List<CareerPath> paths) {}

    public record Channel(String id, String label, String url) {}

    public record Contact(String reason, List<Channel> channels) {}

    public static final List<String> REASONS = List.of("jobs", "business", "follow", "speakers");
    private static final ZoneId EVENT_ZONE = ZoneId.of("Africa/Casablanca");

    private final JsonNode data;
    private final Trace trace;
    private final Clock clock;

    @Autowired
    public CompanyService(ObjectMapper json, Trace trace) throws IOException {
        this(json, trace, Clock.system(EVENT_ZONE));
    }

    CompanyService(ObjectMapper json, Trace trace, Clock clock) throws IOException {
        this.trace = trace;
        this.clock = clock;
        try (InputStream in = new ClassPathResource("company.json").getInputStream()) {
            data = json.readTree(in);
        }
    }

    public List<String> sections() {
        List<String> names = new ArrayList<>();
        data.path("about").fieldNames().forEachRemaining(names::add);
        return names;
    }

    public List<String> careerPathNames() {
        List<String> names = new ArrayList<>();
        data.path("careers").path("paths").fieldNames().forEachRemaining(names::add);
        return names;
    }

    /** The city the weather card starts with, or null when none is set. */
    public String eventCity() {
        return text(data.path("event"), "city");
    }

    public String eventDate() {
        return data.path("event").path("date").asText();
    }

    public Section about(String section) {
        String id = section == null || section.isBlank() ? sections().get(0) : section;
        JsonNode found = data.path("about").get(id);
        trace.log("CompanyService", "company_info", found != null);
        if (found == null) throw new RuleException("Unknown section. Sections: " + String.join(", ", sections()) + ".");
        return new Section(id, found.path("title").asText(), strings(found.path("points")), figures(found),
                shares(found), found.path("url").asText(), data.path("checked").asText());
    }

    private record Entry(String topic, String text, String url) {}

    private static final int MAX_FOUND = 5;
    private static final Set<String> NOT_TELLING = Set.of("company", "africa", "the", "and", "for", "are", "does", "what", "how",
            "who", "with", "about", "there", "their", "they", "you", "have", "has", "can", "any", "tell");

    /** The lines of the snapshot that share words with the question. Found by code: nothing is reworded. */
    public Section search(String query) {
        Set<String> wanted = words(query);
        wanted.removeAll(NOT_TELLING);
        record Hit(Entry entry, long score) {}
        List<Hit> hits = entries().stream().map(entry -> {
            Set<String> there = words(entry.topic() + " " + entry.text());
            // a word counts when one begins the other, so "intern" finds "internships" and "banks" finds "banking"
            return new Hit(entry, wanted.stream().filter(w -> there.stream()
                    .anyMatch(t -> t.startsWith(stem(w)))).count());
        }).filter(hit -> hit.score() > 0).sorted((a, b) -> Long.compare(b.score(), a.score())).limit(MAX_FOUND).toList();
        trace.log("CompanyService", "company_search", !hits.isEmpty());
        if (hits.isEmpty())
            throw new RuleException("Acme's information in this app does not cover that. company.com may.");
        return new Section("search", "From Acme's information", hits.stream().map(hit -> hit.entry().text()).toList(),
                List.of(), List.of(), hits.get(0).entry().url(), data.path("checked").asText());
    }

    private List<Entry> entries() {
        List<Entry> entries = new ArrayList<>();
        data.path("about").forEach(section -> {
            String topic = section.path("title").asText(), url = section.path("url").asText();
            section.path("points").forEach(point -> entries.add(new Entry(topic, point.asText(), url)));
            figures(section).forEach(f -> entries.add(new Entry(topic, f.value() + " " + f.label(), url)));
            shares(section).forEach(x -> entries.add(new Entry(topic + " team split community",
                    x.label() + ": " + x.percent() + "% of Acme's people", url)));
        });
        data.path("talks").forEach(talk -> entries.add(new Entry("talk schedule event conference speaker",
                "Talk: " + talk.path("title").asText() + ", with " + String.join(" and ", strings(talk.path("speakers"))),
                data.path("contact").path("channels").path(1).path("url").asText())));
        data.path("careers").path("paths").forEach(path -> entries.add(new Entry("careers jobs join apply hiring",
                path.path("text").asText(), data.path("careers").path("url").asText())));
        data.path("contact").path("channels").forEach(channel -> entries.add(new Entry("contact reach",
                channel.path("label").asText() + ": " + channel.path("url").asText(), channel.path("url").asText())));
        return entries;
    }

    private static Set<String> words(String text) {
        String plain = Normalizer.normalize(text == null ? "" : text, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
        Set<String> found = new HashSet<>();
        for (String word : plain.split("[^\\p{L}\\p{N}]+"))
            if (word.length() >= 3) found.add(word);
        return found;
    }

    private static String stem(String word) {
        return word.length() > 4 && word.endsWith("s") ? word.substring(0, word.length() - 1) : word;
    }

    public Calendar talks() {
        trace.log("CompanyService", "company_talks", true);
        List<Talk> talks = new ArrayList<>();
        for (JsonNode t : data.path("talks"))
            talks.add(new Talk(t.path("id").asText(), t.path("title").asText(), strings(t.path("speakers")), t.path("date").asText(),
                    text(t, "time"), text(t, "room")));
        LocalDate day = LocalDate.parse(eventDate());
        return new Calendar(data.path("event").path("name").asText(), day.toString(),
                ChronoUnit.DAYS.between(LocalDate.now(clock), day), talks);
    }

    /** focus is the path that fits the person, or null when they did not say. */
    public Careers careers(String focus) {
        String wanted = focus == null || focus.isBlank() ? null : focus;
        boolean known = wanted == null || careerPathNames().contains(wanted);
        trace.log("CompanyService", "join_company", known);
        if (!known) throw new RuleException("Unknown path. Paths: " + String.join(", ", careerPathNames()) + ".");
        List<CareerPath> paths = new ArrayList<>();
        data.path("careers").path("paths").properties().forEach(p -> paths.add(new CareerPath(p.getKey(),
                p.getValue().path("label").asText(), p.getValue().path("text").asText())));
        return new Careers(data.path("careers").path("url").asText(), wanted, paths);
    }

    /** The channels, with the one matching the reason first. "speakers" means asking them through this app. */
    public Contact contact(String reason) {
        String wanted = reason == null || reason.isBlank() ? null : reason;
        boolean known = wanted == null || REASONS.contains(wanted);
        trace.log("CompanyService", "contact_company", known);
        if (!known) throw new RuleException("Unknown reason. Reasons: " + String.join(", ", REASONS) + ".");
        List<Channel> channels = new ArrayList<>();
        for (JsonNode c : data.path("contact").path("channels")) {
            Channel channel = new Channel(c.path("id").asText(), c.path("label").asText(), c.path("url").asText());
            if (channel.id().equals(wanted)) channels.add(0, channel);
            else channels.add(channel);
        }
        return new Contact(wanted, channels);
    }

    /** For MCP clients: which event and day this server is about. */
    public Map<String, String> event() {
        return Map.of("name", data.path("event").path("name").asText(), "date", eventDate());
    }

    private static List<Figure> figures(JsonNode section) {
        List<Figure> found = new ArrayList<>();
        section.path("figures").forEach(f -> found.add(new Figure(f.path("value").asText(), f.path("label").asText())));
        return found;
    }

    private static List<Share> shares(JsonNode section) {
        List<Share> found = new ArrayList<>();
        section.path("shares").forEach(x -> found.add(new Share(x.path("label").asText(), x.path("percent").asInt())));
        return found;
    }

    /** The talk with that id, or a refusal. */
    public Talk talk(String id) {
        return talks().talks().stream().filter(t -> t.id().equals(id)).findFirst()
                .orElseThrow(() -> new RuleException("Unknown talk. Talks: " + String.join(", ", talkIds()) + "."));
    }

    public List<String> talkIds() {
        List<String> ids = new ArrayList<>();
        data.path("talks").forEach(t -> ids.add(t.path("id").asText()));
        return ids;
    }

    private static String text(JsonNode node, String field) {
        return node.hasNonNull(field) ? node.get(field).asText() : null;
    }

    private static List<String> strings(JsonNode list) {
        List<String> values = new ArrayList<>();
        list.forEach(v -> values.add(v.asText()));
        return values;
    }
}
