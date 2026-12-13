package live.talk.app.partner;

import java.util.List;
import java.util.Map;
import live.talk.app.services.CompanyService;
import live.talk.app.services.Signups;
import org.a2aproject.sdk.spec.*;
import org.springframework.core.env.Environment;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The Events agent's A2A server. */
@RestController
@RequestMapping(EventsEndpoint.PATH)
public class EventsEndpoint extends A2aEndpoint {
    public static final String PATH = "/a2a/events";

    EventsEndpoint(Environment env, Signups signups, CompanyService company) {
        super(env, PATH, 8 * 1024, 300, new EventsAgent(signups, company));
    }

    @Override
    protected AgentCard card() {
        return AgentCard.builder()
                .name("Acme Events Agent")
                .description("Keeps the list of people for each Acme talk. It asks for no name and no email.")
                .version("0.1.0")
                .capabilities(AgentCapabilities.builder().streaming(true).build())
                .defaultInputModes(List.of("application/json"))
                .defaultOutputModes(List.of("text/plain", "application/json"))
                .skills(List.of(AgentSkill.builder().id("sign-up").name("Add someone to a talk")
                        .description("Adds an anonymous person to the list of one talk and returns where to get its calendar entry.")
                        .tags(List.of("events", "calendar")).build()))
                .securitySchemes(Map.of("bearer", HTTPAuthSecurityScheme.builder().scheme("bearer").build()))
                .securityRequirements(List.of(SecurityRequirement.builder().scheme("bearer", List.of()).build()))
                .supportedInterfaces(List.of(new AgentInterface(TransportProtocol.JSONRPC.asString(), baseUrl())))
                .build();
    }
}
