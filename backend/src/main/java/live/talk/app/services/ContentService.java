package live.talk.app.services;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import live.talk.app.core.RuleException;
import live.talk.app.core.Trace;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

@Service
public class ContentService {
    public record Topic(String title, List<String> points) {}

    private final Map<String, Topic> topics;
    private final Trace trace;

    public ContentService(ObjectMapper json, Trace trace) throws IOException {
        this.trace = trace;
        try (InputStream in = new ClassPathResource("topics.json").getInputStream()) {
            topics = json.readValue(in, new TypeReference<LinkedHashMap<String, Topic>>() {});
        }
    }

    public List<String> names() {
        return List.copyOf(topics.keySet());
    }

    /** Every approved line of the talk, under an id such as "mcp.2". */
    public Map<String, String> lines() {
        Map<String, String> lines = new LinkedHashMap<>();
        topics.forEach((name, topic) -> {
            for (int i = 0; i < topic.points().size(); i++) lines.put(name + "." + (i + 1), topic.points().get(i));
        });
        return lines;
    }

    public String titleOf(String lineId) {
        return topics.get(lineId.substring(0, lineId.lastIndexOf('.'))).title();
    }

    /** An approved topic the app itself picked: not a request, so it is not traced. */
    public Topic lookup(String name) {
        Topic t = topics.get(name);
        if (t == null) throw new IllegalStateException("deck.json names an unknown topic: " + name);
        return t;
    }

    public Topic topic(String name) {
        Topic t = name == null ? null : topics.get(name);
        trace.log("ContentService", "get_topic", t != null);
        if (t == null) throw new RuleException("Unknown topic. Topics: " + String.join(", ", topics.keySet()) + ".");
        return t;
    }
}
