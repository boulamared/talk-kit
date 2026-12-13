package live.talk.app.services;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import live.talk.app.core.Pending;
import live.talk.app.core.RuleException;
import live.talk.app.core.Signer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Holds proposals until a human confirms them. One per session (a new proposal replaces the old one),
 * single use, bound to the session, expiring after two minutes. The model never sees the ids.
 */
@Service
public class PendingActions {
    public static final Duration TTL = Duration.ofMinutes(2);

    public record Offer(String id, String type, Pending action, long expiresAt) {}

    private final Map<String, Offer> bySession = new ConcurrentHashMap<>();
    private final Signer signer;
    private final PollService polls;
    private final QuestionService questions;
    private final InvoiceService invoices;
    private final PartnerDesk partner;
    private final CareersDesk careers;
    private final EventsDesk events;
    private final Opinions opinions;
    private final ShopDesk shop;
    private Clock clock = Clock.systemUTC();

    @Autowired
    public PendingActions(Signer signer, PollService polls, QuestionService questions, InvoiceService invoices,
                          PartnerDesk partner, CareersDesk careers, EventsDesk events, Opinions opinions, ShopDesk shop) {
        this.shop = shop;
        this.opinions = opinions;
        this.careers = careers;
        this.events = events;
        this.signer = signer;
        this.polls = polls;
        this.questions = questions;
        this.invoices = invoices;
        this.partner = partner;
    }

    void setClock(Clock clock) {
        this.clock = clock;
    }

    /** True while this session has a proposal that waits for its person's yes or no. */
    public boolean waiting(String sessionId) {
        Offer offer = bySession.get(sessionId);
        return offer != null && clock.millis() <= offer.expiresAt();
    }

    /** What this session has been asked to confirm, or null. */
    public Pending peek(String sessionId) {
        Offer offer = bySession.get(sessionId);
        return offer == null ? null : offer.action();
    }

    public Offer offer(String sessionId, Pending action) {
        Offer offer = new Offer(signer.newToken("pending"), action.type(), action, clock.millis() + TTL.toMillis());
        bySession.put(sessionId, offer);
        return offer;
    }

    /** What a confirmed action came to: the words to show and, when another agent did the work, its exchange. */
    public record Outcome(String message, Pending action, PartnerDesk.Exchange exchange) {}

    /** Returns the message to show after a successful commit. */
    public String confirm(String sessionId, String id) {
        return confirmWith(sessionId, id).message();
    }

    public Outcome confirmWith(String sessionId, String id) {
        Offer offer = take(sessionId, id);
        if (clock.millis() > offer.expiresAt()) throw new RuleException("That confirmation expired. Please ask again.");
        Pending action = offer.action();
        return switch (action) {
            case Pending.Vote v -> {
                polls.commit(sessionId, v);
                yield new Outcome("Recorded: " + v.label() + ".", action, null);
            }
            case Pending.Question q -> {
                questions.commit(sessionId, q);
                yield new Outcome("Sent to the speakers. Thank you.", action, null);
            }
            case Pending.Opinion o -> {
                opinions.commit(sessionId, o);
                yield new Outcome("Thank you. Your answer was sent to the speaker.", action, null);
            }
            case Pending.Payment p -> {
                invoices.commit(sessionId, p);
                yield new Outcome("Paid (demo): " + p.label() + ".", action, null);
            }
            case Pending.PartnerReply r -> new Outcome(partner.answer(sessionId, r, true), action, null);
            case Pending.Application a -> new Outcome("Your application was received.", action, careers.submit(sessionId, a));
            case Pending.Order o -> new Outcome("Order placed (demo): " + o.summary() + ".", action, shop.order(sessionId, o));
            case Pending.SignUp u -> new Outcome("You are on the list for “" + u.title() + "”.", action, events.signUp(sessionId, u));
        };
    }

    public void cancel(String sessionId, String id) {
        take(sessionId, id);
    }

    /** Says no to a partner agent: unlike cancel, the partner is told and closes its task. */
    public String decline(String sessionId, String id) {
        if (!(take(sessionId, id).action() instanceof Pending.PartnerReply reply))
            throw new RuleException("Nothing to decline.");
        return partner.answer(sessionId, reply, false);
    }

    private Offer take(String sessionId, String id) {
        Offer offer = signer.valid("pending", id) ? bySession.get(sessionId) : null;
        // remove(key, value) makes the id single use even under concurrent requests
        if (offer == null || !offer.id().equals(id) || !bySession.remove(sessionId, offer))
            throw new RuleException("Nothing to confirm. Please ask again.");
        return offer;
    }

    @Scheduled(fixedDelay = 60_000)
    void purge() {
        bySession.values().removeIf(o -> clock.millis() > o.expiresAt());
    }
}
