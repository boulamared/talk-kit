package live.talk.app.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/** Server-side gate for screens-as-data: JSON schema (the component catalog) plus id and reference checks. */
@Component
public class UiValidator {
    private static final Set<String> CATALOG = Set.of(
            "Column", "Row", "Card", "Heading", "Text", "Bullets", "Button", "VoteChoices", "ResultsChart", "InvoiceView",
            "WeatherCard", "TalksCard", "CompanyCard", "CareersCard", "ContactCard", "SpeakersCard", "MenuCard", "SlideCard", "CatchUpCard", "ProgrammeCard");

    private final Schema schema;

    public UiValidator() throws IOException {
        try (InputStream in = new ClassPathResource("ui-schema.json").getInputStream()) {
            schema = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12).getSchema(in);
        }
    }

    /** Empty when the screen is acceptable, otherwise a reason the model can act on. */
    public Optional<String> problem(JsonNode screen) {
        JsonNode components = screen == null ? null : screen.get("components");
        if (components == null || !components.isArray() || components.isEmpty() || components.size() > 30)
            return Optional.of("components must be a list of 1 to 30 items");
        for (JsonNode c : components) {
            String type = c.path("component").asText("");
            if (!CATALOG.contains(type))
                return Optional.of("unknown component type: " + type.substring(0, Math.min(20, type.length())));
        }
        if (!schema.validate(screen).isEmpty())
            return Optional.of("invalid component. Each component needs id and component, plus only these: Column/Row/Card: children; "
                    + "Heading/Text: text; Bullets: items; Button: label and action, shaped as {\"event\":{\"name\":\"ask\","
                    + "\"context\":{\"text\":\"Show my invoice\"}}}, or name vote with context {\"option\":2}, or name pay with "
                    + "context {\"invoiceId\":\"2026-10\"}; VoteChoices/ResultsChart: optional pollId; InvoiceView: invoiceId; WeatherCard, TalksCard, CompanyCard, CareersCard, ContactCard, SpeakersCard, MenuCard, SlideCard, CatchUpCard, ProgrammeCard: no properties.");
        Set<String> ids = new HashSet<>();
        for (JsonNode c : components) if (!ids.add(c.get("id").asText())) return Optional.of("ids must be unique");
        for (JsonNode c : components)
            for (JsonNode child : c.path("children"))
                if (!ids.contains(child.asText())) return Optional.of("children must reference existing ids");
        return Optional.empty();
    }
}
