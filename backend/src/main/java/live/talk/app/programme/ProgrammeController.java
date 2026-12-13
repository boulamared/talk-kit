package live.talk.app.programme;

import java.util.Map;
import live.talk.app.core.RuleException;
import live.talk.app.web.RateLimiter;
import live.talk.app.web.SessionFilter;
import org.springframework.web.bind.annotation.*;

/**
 * The programme and the reservation form. Open without the event code, so the stand page works all day: the
 * form is the only way in for personal data, and it is limited per address.
 */
@RestController
@RequestMapping("/api/programme")
public class ProgrammeController {
    public record Request(String sessionId, String name, String email, String company, boolean consent, String source) {}

    public record Meeting(String name, String email, String company, String topic, String message, boolean consent) {}

    private final ProgrammeService programme;
    private final SheetSync sheet;
    private final RateLimiter limiter;
    private final SheetOutbox outbox;

    public ProgrammeController(ProgrammeService programme, SheetSync sheet, RateLimiter limiter, SheetOutbox outbox) {
        this.programme = programme;
        this.outbox = outbox;
        this.sheet = sheet;
        this.limiter = limiter;
    }

    @GetMapping
    ProgrammeService.Programme programme() {
        return programme.programme();
    }

    @PostMapping("/reserve")
    ProgrammeService.Booked reserve(@RequestAttribute(SessionFilter.CLIENT_IP) String ip, @RequestBody Request body) {
        if (!limiter.allow("reserve:" + ip, 20)) throw new RuleException("Too many reservations from here, wait a moment.");
        ProgrammeService.Row row = programme.reserve(body.sessionId(), body.name(), body.email(), body.company(), body.consent(), body.source());
        sheet.soon();
        return programme.booked(row);
    }

    /** A meeting request with the Acme team, typed in the phone's own form. It goes to the event's Sheet. */
    @PostMapping("/contact")
    Map<String, String> contact(@RequestAttribute(SessionFilter.CLIENT_IP) String ip, @RequestAttribute(SessionFilter.SESSION) String session,
                                @RequestBody Meeting body) {
        if (!limiter.allow("contact:" + ip, 20)) throw new RuleException("Too many requests from here, wait a moment.");
        String id = outbox.contact(session, body.name(), body.email(), body.company(), body.topic(), body.message(), body.consent());
        sheet.soon();
        return Map.of("id", id);
    }
}
