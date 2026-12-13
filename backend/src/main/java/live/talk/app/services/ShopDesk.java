package live.talk.app.services;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import live.talk.app.core.Pending;
import live.talk.app.core.RuleException;
import live.talk.app.core.Trace;
import live.talk.app.partner.ShopEndpoint;
import org.a2aproject.sdk.spec.*;
import org.springframework.stereotype.Service;

/** Our front agent's side of the Shop agent: orders are placed and tracked over A2A, never written by us. */
@Service
public class ShopDesk {
    private static final String NAME = "Acme Shop Agent";

    private final ShopEndpoint shopAgent;
    private final Trace trace;
    private final Map<String, PartnerDesk.Exchange> last = Collections.synchronizedMap(new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, PartnerDesk.Exchange> eldest) {
            return size() > 2000;
        }
    });

    public ShopDesk(ShopEndpoint shopAgent, Trace trace) {
        this.shopAgent = shopAgent;
        this.trace = trace;
    }

    /** Sent only after the person confirmed the order. */
    public PartnerDesk.Exchange order(String session, Pending.Order order) {
        List<Map<String, Object>> items = order.items().stream()
                .map(i -> Map.<String, Object>of("productId", i.productId(), "qty", i.qty())).toList();
        Message message = Message.builder().role(Message.Role.ROLE_USER).parts(List.of(
                new TextPart("Please place this order and charge my demo credits."),
                new DataPart(Map.of("skill", "place-order", "session", session, "items", items, "total", order.total())))).build();
        return done(session, A2aCall.send(shopAgent.baseUrl(), shopAgent.token(), NAME, message, "place-order", trace),
                "The Shop agent did not take the order.");
    }

    public PartnerDesk.Exchange track(String session, String orderId) {
        if (orderId == null || !orderId.matches("ORD-[A-Z0-9]{6}")) throw new RuleException("Which order? Order numbers look like ORD-AB12CD.");
        Message message = Message.builder().role(Message.Role.ROLE_USER).parts(List.of(
                new TextPart("Where is my order?"),
                new DataPart(Map.of("skill", "track-order", "session", session, "orderId", orderId)))).build();
        return done(session, A2aCall.send(shopAgent.baseUrl(), shopAgent.token(), NAME, message, "track-order", trace),
                "The Shop agent could not find that order.");
    }

    private PartnerDesk.Exchange done(String session, PartnerDesk.Exchange exchange, String otherwise) {
        if (!"completed".equals(exchange.state())) throw new RuleException(exchange.says().isBlank() ? otherwise : exchange.says());
        last.put(session, exchange);
        return exchange;
    }

    public PartnerDesk.Exchange last(String session) {
        return last.get(session);
    }

    /** The order number in an exchange's receipt. */
    public static String orderId(PartnerDesk.Exchange exchange) {
        Object id = exchange == null || exchange.receipt() == null ? null : exchange.receipt().get("order");
        return id == null ? null : String.valueOf(id);
    }
}
