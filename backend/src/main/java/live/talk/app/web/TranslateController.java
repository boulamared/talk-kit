package live.talk.app.web;

import java.util.List;
import java.util.Map;
import live.talk.app.core.RuleException;
import live.talk.app.services.Translations;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** The phone's words in the language its owner picked. See {@link Translations}. */
@RestController
@RequestMapping("/api/translate")
public class TranslateController {
    public record Ask(String lang, List<String> texts) {}

    private static final int MAX_TEXTS = 150, MAX_LENGTH = 2000;

    private final Translations translations;
    private final RateLimiter limiter;

    public TranslateController(Translations translations, RateLimiter limiter) {
        this.translations = translations;
        this.limiter = limiter;
    }

    @GetMapping("/common")
    ResponseEntity<Map<String, String>> common(@RequestParam String lang) {
        return ResponseEntity.ok().cacheControl(CacheControl.noCache()).body(translations.common(lang));
    }

    @PostMapping
    Map<String, Object> lookup(@RequestAttribute(SessionFilter.SESSION) String session, @RequestBody Ask ask) {
        if (ask.texts() == null || ask.texts().size() > MAX_TEXTS || ask.texts().stream().anyMatch(t -> t == null || t.length() > MAX_LENGTH))
            throw new RuleException("Up to " + MAX_TEXTS + " texts at a time.");
        if (!limiter.allow("translate:" + session, 120)) throw new RuleException("Too many requests, wait a moment.");
        return Map.of("translations", translations.lookup(ask.lang() == null ? "" : ask.lang(), ask.texts()));
    }
}
