package live.talk.app.a2ui;

import com.fasterxml.jackson.databind.JsonNode;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaLocation;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * Checks messages against the official A2UI v1.0 schemas, with our catalog plugged in as catalog.json.
 * Schemas are read from the application only; nothing is fetched from the network.
 */
@Component
public class A2uiSchema {
    private static final String BASE = "https://a2ui.org/specification/v1_0/";

    private static final Pattern IDENTIFIER = Pattern.compile("[\\p{L}_][\\p{L}\\p{M}\\p{Nd}_]*");

    private final Schema toRenderer;
    private final Schema toAgent;
    private final Schema toStage;

    public A2uiSchema() throws IOException {
        SchemaRegistry phone = registry("catalog.json");
        toRenderer = phone.getSchema(SchemaLocation.of(BASE + "agent_to_renderer.json"));
        toAgent = phone.getSchema(SchemaLocation.of(BASE + "renderer_to_agent.json"));
        toStage = registry("stage-catalog.json").getSchema(SchemaLocation.of(BASE + "agent_to_renderer.json"));
    }

    /** The official schemas with one of our catalogs standing in for catalog.json. */
    private static SchemaRegistry registry(String catalog) throws IOException {
        Map<String, String> documents = new HashMap<>();
        for (String name : List.of("agent_to_renderer.json", "renderer_to_agent.json", "common_types.json", "catalog.json")) {
            String file = name.equals("catalog.json") ? catalog : name;
            try (InputStream in = new ClassPathResource("a2ui/" + file).getInputStream()) {
                // Java has no XID classes. The one pattern using them names optional extension keys, which we
                // never send; these are the nearest equivalents. The files themselves are left as published.
                documents.put(BASE + name, new String(in.readAllBytes(), StandardCharsets.UTF_8)
                        .replace("\\\\p{XID_Start}", "\\\\p{IsLetter}")
                        .replace("\\\\p{XID_Continue}", "\\\\p{IsLetter}\\\\p{M}\\\\p{Nd}"));
            }
        }
        return SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12,
                builder -> builder.schemas(documents));
    }

    /**
     * Problems with a message we are about to send; empty when it is valid. The reference renderer also
     * requires component ids to be identifiers (UAX #31: no hyphens or spaces), which the schemas do not say.
     */
    public List<String> problemsToRenderer(JsonNode message) {
        return problems(toRenderer, message);
    }

    /** The same check against the big screen's catalog. */
    public List<String> problemsToStage(JsonNode message) {
        return problems(toStage, message);
    }

    private static List<String> problems(Schema schema, JsonNode message) {
        List<String> problems = new ArrayList<>(schema.validate(message).stream().map(Object::toString).toList());
        for (String kind : List.of("createSurface", "updateComponents"))
            for (JsonNode component : message.path(kind).path("components"))
                if (!IDENTIFIER.matcher(component.path("id").asText()).matches())
                    problems.add("Component id is not an identifier: " + component.path("id"));
        return problems;
    }

    /** Problems with a message a phone sent; empty when it is valid. */
    public List<String> problemsToAgent(JsonNode message) {
        return toAgent.validate(message).stream().map(Object::toString).toList();
    }
}
