package live.talk.app.partner;

import java.util.List;
import java.util.Map;
import live.talk.app.services.Applications;
import org.a2aproject.sdk.spec.*;
import org.springframework.core.env.Environment;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The Careers agent's A2A server. Like the partner's, it needs the bearer token only our front agent holds. */
@RestController
@RequestMapping(CareersEndpoint.PATH)
public class CareersEndpoint extends A2aEndpoint {
    public static final String PATH = "/a2a/careers";

    // a 5 MB file is about 6.7 MB as base64. Few tasks are kept, because each one may hold a copy of the message.
    CareersEndpoint(Environment env, Applications applications) {
        super(env, PATH, 8 * 1024 * 1024, 6, new CareersAgent(applications));
    }

    @Override
    protected AgentCard card() {
        return AgentCard.builder()
                .name("Acme Careers Agent")
                .description("Receives a CV and a few words from someone who wants to apply. Keeps them for the speaker only, "
                        + "for 30 days, and deletes them on request.")
                .version("0.1.0")
                .capabilities(AgentCapabilities.builder().streaming(true).build())
                .defaultInputModes(List.of("application/json", "application/pdf",
                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
                .defaultOutputModes(List.of("text/plain", "application/json"))
                .skills(List.of(
                        AgentSkill.builder().id("submit-application").name("Receive an application")
                                .description("Takes a PDF or Word CV with a message. Nothing is sent on to Acme.")
                                .tags(List.of("careers", "cv")).build(),
                        AgentSkill.builder().id("withdraw-application").name("Delete an application")
                                .description("Deletes the file and message the same person sent.")
                                .tags(List.of("careers", "privacy")).build()))
                .securitySchemes(Map.of("bearer", HTTPAuthSecurityScheme.builder().scheme("bearer").build()))
                .securityRequirements(List.of(SecurityRequirement.builder().scheme("bearer", List.of()).build()))
                .supportedInterfaces(List.of(new AgentInterface(TransportProtocol.JSONRPC.asString(), baseUrl())))
                .build();
    }
}
