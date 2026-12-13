package live.talk.app.web;

import java.io.IOException;
import java.util.Map;
import live.talk.app.agent.CvCoach;
import live.talk.app.core.AppProps;
import live.talk.app.core.RuleException;
import live.talk.app.programme.SheetSync;
import live.talk.app.services.CareersDesk;
import live.talk.app.services.CvStaging;
import live.talk.app.services.CvText;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/**
 * Where a person attaches a CV. The file is only held, checked, for fifteen minutes. It goes nowhere until the
 * person confirms in the application form (/apply), or asks the AI model to review it (/review).
 */
@RestController
@RequestMapping("/api/cv")
public class CvController {
    private final CvStaging staging;
    private final RateLimiter limiter;
    private final CareersDesk careers;
    private final SheetSync sheet;
    private final CvCoach coach;

    public record Apply(String message, String path, String name, String email, String phone, String linkedin, boolean consent) {}

    public CvController(CvStaging staging, RateLimiter limiter, CareersDesk careers, SheetSync sheet, CvCoach coach) {
        this.coach = coach;
        this.staging = staging;
        this.limiter = limiter;
        this.careers = careers;
        this.sheet = sheet;
    }

    /**
     * The application, sent from the phone's own form after the person's yes: the attached CV, their words and how
     * to reach them. The AI model never sees any of it.
     */
    @PostMapping("/apply")
    Map<String, Boolean> apply(@RequestAttribute(SessionFilter.SESSION) String session, @RequestBody Apply body) {
        if (!limiter.allow("cv-apply:" + session, 6)) throw new RuleException("Too many tries, wait a moment.");
        careers.apply(session, body.message(), body.path(), body.name(), body.email(), body.phone(), body.linkedin(), body.consent());
        sheet.soon();
        return Map.of("ok", true);
    }

    public record Review(boolean consent, String locale) {}

    /**
     * Feedback on the attached CV, for the person alone. The AI model reads the CV's words, and only when the person agreed
     * to that in this request; nothing is kept and nothing goes to Acme. A review is not an application.
     */
    @PostMapping("/review")
    CvCoach.Review review(@RequestAttribute(SessionFilter.SESSION) String session, @RequestBody Review body) {
        if (!body.consent()) throw new RuleException("Tick the box to let the AI read your CV.");
        if (!limiter.allow("cv-review:" + session, 3)) throw new RuleException("That is enough reviews for a minute. Try again shortly.");
        CvStaging.Upload upload = staging.peek(session).orElseThrow(() -> new RuleException("Attach your CV first."));
        return coach.review(CvText.of(upload), body.locale());
    }

    /** Whether a file is waiting for this person, so the page can show it after a reload or a confirmation. */
    @GetMapping
    Map<String, Object> current(@RequestAttribute(SessionFilter.SESSION) String session) {
        return staging.peek(session).<Map<String, Object>>map(u -> Map.of("name", u.name(), "size", u.size(), "review", coach.available())).orElse(Map.of());
    }

    @PostMapping
    Map<String, Object> attach(@RequestAttribute(SessionFilter.SESSION) String session, @RequestParam("file") MultipartFile file)
            throws IOException {
        if (!limiter.allow("cv:" + session, 6)) throw new RuleException("Too many files, wait a moment.");
        if (file.getSize() > CvStaging.MAX_BYTES) throw new RuleException("That file is over 5 MB.");
        CvStaging.Upload upload = staging.stage(session, file.getOriginalFilename(), file.getBytes());
        return Map.of("name", upload.name(), "size", upload.size());
    }

    @DeleteMapping
    Map<String, Boolean> remove(@RequestAttribute(SessionFilter.SESSION) String session) {
        staging.discard(session);
        return Map.of("ok", true);
    }
}
