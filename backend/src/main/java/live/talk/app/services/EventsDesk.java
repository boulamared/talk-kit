package live.talk.app.services;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import live.talk.app.core.Pending;
import live.talk.app.core.RuleException;
import live.talk.app.core.Trace;
import live.talk.app.partner.EventsEndpoint;
import org.a2aproject.sdk.spec.*;
import org.springframework.stereotype.Service;

/** Our front agent's side of the Events agent. */
@Service
public class EventsDesk {
    private static final String NAME = "Acme Events Agent";

    private final EventsEndpoint events;
    private final Trace trace;
    private final Map<String, PartnerDesk.Exchange> last = Collections.synchronizedMap(new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, PartnerDesk.Exchange> eldest) {
            return size() > 2000;
        }
    });

    public EventsDesk(EventsEndpoint events, Trace trace) {
        this.events = events;
        this.trace = trace;
    }

    public PartnerDesk.Exchange signUp(String session, Pending.SignUp signUp) {
        Message message = Message.builder().role(Message.Role.ROLE_USER).parts(List.of(
                new TextPart("Please add me to this talk."),
                new DataPart(Map.of("skill", "sign-up", "session", session, "talkId", signUp.talkId())))).build();
        PartnerDesk.Exchange exchange = A2aCall.send(events.baseUrl(), events.token(), NAME, message, "sign-up", trace);
        if (!"completed".equals(exchange.state()))
            throw new RuleException(exchange.says().isBlank() ? "The Events agent did not add you." : exchange.says());
        last.put(session, exchange);
        return exchange;
    }

    public PartnerDesk.Exchange last(String session) {
        return last.get(session);
    }
}
