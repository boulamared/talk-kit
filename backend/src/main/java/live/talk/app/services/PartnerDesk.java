package live.talk.app.services;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import live.talk.app.core.Pending;
import live.talk.app.core.RuleException;
import live.talk.app.core.Trace;
import live.talk.app.partner.PartnerEndpoint;
import org.a2aproject.sdk.client.Client;
import org.a2aproject.sdk.client.ClientEvent;
import org.a2aproject.sdk.client.TaskEvent;
import org.a2aproject.sdk.client.TaskUpdateEvent;
import org.a2aproject.sdk.client.config.ClientConfig;
import org.a2aproject.sdk.client.http.A2ACardResolver;
import org.a2aproject.sdk.client.transport.jsonrpc.JSONRPCTransport;
import org.a2aproject.sdk.client.transport.jsonrpc.JSONRPCTransportConfig;
import org.a2aproject.sdk.client.transport.spi.interceptors.ClientCallContext;
import org.a2aproject.sdk.spec.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Our side of A2A: reads the partner's Agent Card, delegates a task over HTTP with the official SDK client
 * and follows its states. It only ever learns what the partner sends back. Answering a partner that asks
 * for a decision goes through {@link PendingActions}, so a person decides, never the model.
 */
@Service
public class PartnerDesk {
    /** One task state as it arrived on the stream, in milliseconds since the request was sent. */
    public record State(String state, String text, long ms) {}

    public record Wire(String dir, String label, String body) {}

    /** One request to the partner and everything it streamed back. */
    public record Exchange(String taskId, String contextId, String state, String says, List<State> states,
                           Map<?, ?> receipt, List<Wire> wire) {}

    private static final String INPUT_REQUIRED = "input-required";
    private static final int MAX_SESSIONS = 2000;

    private final PartnerEndpoint partner;
    private final Trace trace;
    private final Map<String, Exchange> lastBySession = Collections.synchronizedMap(new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Exchange> eldest) {
            return size() > MAX_SESSIONS;
        }
    });

    public PartnerDesk(PartnerEndpoint partner, Trace trace) {
        this.partner = partner;
        this.trace = trace;
    }

    /** Delegates a dispute. Nothing changes on either side until a person answers. */
    public Exchange dispute(String sessionId, String invoiceId) {
        if (invoiceId == null || !invoiceId.matches("\\d{4}-\\d{2}")) throw new RuleException("Unknown invoice.");
        Message message = Message.builder().role(Message.Role.ROLE_USER).parts(List.of(
                new TextPart("Please open a dispute about the data bundle charge on this invoice."),
                new DataPart(Map.of("skill", "open-dispute", "invoiceId", invoiceId)))).build();
        return send(sessionId, message, "open-dispute");
    }

    public static Optional<Pending> offerOf(Exchange exchange) {
        if (!INPUT_REQUIRED.equals(exchange.state())) return Optional.empty();
        // our own words for what the yes means; the partner's text is shown separately
        return Optional.of(new Pending.PartnerReply(exchange.taskId(), exchange.contextId(),
                "The Partner Billing Agent says: “" + exchange.says() + "”"));
    }

    String answer(String sessionId, Pending.PartnerReply reply, boolean accept) {
        Message message = Message.builder().role(Message.Role.ROLE_USER)
                .taskId(reply.taskId()).contextId(reply.contextId())
                .parts(List.of(new TextPart(accept ? "I accept." : "I decline."),
                        new DataPart(Map.of("decision", accept ? "accept" : "decline"))))
                .build();
        Exchange exchange = send(sessionId, message, accept ? "accept" : "decline");
        if (!"completed".equals(exchange.state())) throw new RuleException("The partner agent did not complete the task.");
        return "Partner Billing Agent: " + exchange.says() + " (demo)";
    }

    public Exchange last(String sessionId) {
        Exchange exchange = lastBySession.get(sessionId);
        if (exchange == null) throw new RuleException("No exchange with the partner agent yet.");
        return exchange;
    }

    private Exchange send(String sessionId, Message message, String action) {
        Exchange exchange = A2aCall.send(partner.baseUrl(), partner.token(), "Partner Billing Agent", message, action, trace);
        lastBySession.put(sessionId, exchange);
        return exchange;
    }
}
