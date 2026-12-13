package live.talk.app.partner;

import java.util.List;
import java.util.Map;
import org.a2aproject.sdk.spec.*;
import org.springframework.core.env.Environment;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The partner agent's A2A server: SendMessage, SendStreamingMessage, GetTask and CancelTask on the official
 * SDK. The Agent Card is public; tasks need the bearer token, which only our front agent holds, standing in
 * for credentials two companies would exchange. In a real setup this would be another service at its own
 * domain; here it shares the process, nothing else.
 */
@RestController
@RequestMapping(PartnerEndpoint.PATH)
public class PartnerEndpoint extends A2aEndpoint {
    public static final String PATH = "/a2a/partner";

    PartnerEndpoint(Environment env) {
        super(env, PATH, 8 * 1024, 500, new PartnerAgent());
    }

    @Override
    protected AgentCard card() {
        return AgentCard.builder()
                .name("Partner Billing Agent")
                .description("Disputes and refunds")
                .version("0.1.0")
                .capabilities(AgentCapabilities.builder().streaming(true).build())
                .defaultInputModes(List.of("application/json"))
                .defaultOutputModes(List.of("text/plain", "application/json"))
                .skills(List.of(AgentSkill.builder().id("open-dispute").name("Open a billing dispute")
                        .description("Investigates a disputed charge and proposes a resolution. Nothing changes until it is accepted.")
                        .tags(List.of("billing", "dispute")).build()))
                .securitySchemes(Map.of("bearer", HTTPAuthSecurityScheme.builder().scheme("bearer").build()))
                .securityRequirements(List.of(SecurityRequirement.builder().scheme("bearer", List.of()).build()))
                .supportedInterfaces(List.of(new AgentInterface(TransportProtocol.JSONRPC.asString(), baseUrl())))
                .build();
    }
}
