package live.talk.app.partner;

import java.util.List;
import java.util.Map;
import live.talk.app.services.Shop;
import org.a2aproject.sdk.spec.*;
import org.springframework.core.env.Environment;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The Shop agent's A2A server. */
@RestController
@RequestMapping(ShopEndpoint.PATH)
public class ShopEndpoint extends A2aEndpoint {
    public static final String PATH = "/a2a/shop";

    ShopEndpoint(Environment env, Shop shop) {
        super(env, PATH, 8 * 1024, 500, new ShopAgent(shop));
    }

    @Override
    protected AgentCard card() {
        return AgentCard.builder()
                .name("Acme Shop Agent")
                .description("Takes and tracks orders from the talk's demo store, paid in demo credits. Nothing is real and nothing ships.")
                .version("0.1.0")
                .capabilities(AgentCapabilities.builder().streaming(true).build())
                .defaultInputModes(List.of("application/json"))
                .defaultOutputModes(List.of("text/plain", "application/json"))
                .skills(List.of(
                        AgentSkill.builder().id("place-order").name("Place an order")
                                .description("Checks the prices and the demo credits, charges them and returns the order with its tracking.")
                                .tags(List.of("store", "orders", "payments")).build(),
                        AgentSkill.builder().id("track-order").name("Track an order")
                                .description("Says where one order is: placed, packed, shipped, out for delivery or delivered.")
                                .tags(List.of("store", "tracking")).build()))
                .securitySchemes(Map.of("bearer", HTTPAuthSecurityScheme.builder().scheme("bearer").build()))
                .securityRequirements(List.of(SecurityRequirement.builder().scheme("bearer", List.of()).build()))
                .supportedInterfaces(List.of(new AgentInterface(TransportProtocol.JSONRPC.asString(), baseUrl())))
                .build();
    }
}
