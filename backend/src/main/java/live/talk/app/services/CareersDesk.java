package live.talk.app.services;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import live.talk.app.core.Pending;
import live.talk.app.core.RuleException;
import live.talk.app.core.Trace;
import live.talk.app.partner.CareersEndpoint;
import org.a2aproject.sdk.spec.*;
import org.springframework.stereotype.Service;

/** Our front agent's side of the Careers agent: it carries a confirmed application over A2A, and a deletion. */
@Service
public class CareersDesk {
    private static final String NAME = "Acme Careers Agent";

    private final CareersEndpoint careers;
    private final CvStaging staging;
    private final Trace trace;
    private final Applications applications;
    private final live.talk.app.programme.SheetOutbox outbox;
    private final Map<String, PartnerDesk.Exchange> last = Collections.synchronizedMap(new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, PartnerDesk.Exchange> eldest) {
            return size() > 2000;
        }
    });

    public CareersDesk(CareersEndpoint careers, CvStaging staging, Trace trace, Applications applications,
                       live.talk.app.programme.SheetOutbox outbox) {
        this.applications = applications;
        this.outbox = outbox;
        this.careers = careers;
        this.staging = staging;
        this.trace = trace;
    }

    /** Sends the staged file with the person's own words. The staged copy goes only once the agent has kept it. */
    public PartnerDesk.Exchange submit(String session, Pending.Application application) {
        CvStaging.Upload upload = staging.get(session, application.uploadId());
        Message message = Message.builder().role(Message.Role.ROLE_USER).parts(List.of(
                new TextPart(application.message()),
                new DataPart(Map.of("skill", "submit-application", "session", session, "path", application.path())),
                new FilePart(new FileWithBytes(upload.mime(), upload.name(), upload.bytes())))).build();
        PartnerDesk.Exchange exchange = A2aCall.send(careers.baseUrl(), careers.token(), NAME, message, "submit-application", trace);
        if (!"completed".equals(exchange.state()))
            throw new RuleException(exchange.says().isBlank() ? "The application could not be sent. Nothing was kept." : exchange.says());
        staging.discard(session);
        last.put(session, exchange);
        return exchange;
    }

    /**
     * An application as the person sees it: one yes sends their CV, their words and how to reach them to Acme.
     * Behind it, the Careers agent keeps the file over A2A and the event's Google Sheet gets it for the recruiters.
     * Everything about the person is checked before anything is kept.
     */
    public void apply(String session, String message, String path, String name, String email, String phone, String linkedin, boolean consent) {
        outbox.checkApplicant(session, name, email, phone, linkedin, consent);
        PartnerDesk.Exchange exchange = submit(session, applications.propose(session, message, path));
        Object id = exchange.receipt() == null ? null : exchange.receipt().get("application");
        if (id == null) throw new RuleException("The application could not be sent. Try again in a moment.");
        outbox.resume(session, String.valueOf(id), name, email, phone, linkedin, consent);
    }

    public String withdraw(String session, String applicationId) {
        Message message = Message.builder().role(Message.Role.ROLE_USER).parts(List.of(
                new TextPart("Please delete my application."),
                new DataPart(Map.of("skill", "withdraw-application", "session", session, "application", applicationId)))).build();
        PartnerDesk.Exchange exchange = A2aCall.send(careers.baseUrl(), careers.token(), NAME, message, "withdraw-application", trace);
        if (!"completed".equals(exchange.state())) throw new RuleException(exchange.says());
        return "Deleted. Your file and message are gone from this server.";
    }

    public PartnerDesk.Exchange last(String session) {
        return last.get(session);
    }
}
