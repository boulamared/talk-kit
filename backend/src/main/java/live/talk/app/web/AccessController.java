package live.talk.app.web;

import java.time.Duration;
import java.util.Map;
import live.talk.app.core.AppProps;
import live.talk.app.services.DoorService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** The only part of the API a device without a pass can reach. It never tells anyone the code. */
@RestController
@RequestMapping("/api/access")
public class AccessController {
    /** Either the event code, or the speaker key to unlock the speaker's own screens. */
    public record AccessRequest(String code, String speakerKey) {}

    /** waiting: the device has the right code and only the closed doors keep it out. */
    public record Access(boolean locked, boolean open, boolean admitted, boolean waiting) {}

    /** A whole room scanning at once from one Wi-Fi address fits; guessing 8 characters at this pace does not. */
    private static final int CODE_TRIES_PER_IP_PER_MINUTE = 300;

    private final DoorService doors;
    private final RateLimiter limiter;
    private final AppProps props;

    public AccessController(DoorService doors, RateLimiter limiter, AppProps props) {
        this.doors = doors;
        this.limiter = limiter;
        this.props = props;
    }

    @GetMapping
    Access status(@CookieValue(name = DoorCookies.DOOR, required = false) String door,
                  @CookieValue(name = DoorCookies.STAGE, required = false) String stage) {
        return access(door, stage);
    }

    @PostMapping
    ResponseEntity<Access> enter(@CookieValue(name = DoorCookies.DOOR, required = false) String door,
                                 @CookieValue(name = DoorCookies.STAGE, required = false) String stage,
                                 @RequestAttribute(SessionFilter.CLIENT_IP) String ip, @RequestBody AccessRequest body) {
        if (!doors.locked()) return ResponseEntity.ok(access(door, stage));
        if (body.speakerKey() != null) {
            if (!doors.isSpeakerKey(body.speakerKey())) {
                if (!limiter.allow("speaker-fail:" + ip, 10)) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Wrong speaker key.");
            }
            String pass = doors.stagePass();
            return withCookie(DoorCookies.STAGE, pass, access(door, pass));
        }
        // every try counts, right or wrong: otherwise a right guess would get through after the limit
        if (!limiter.allow("code:" + ip, CODE_TRIES_PER_IP_PER_MINUTE))
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
        if (!doors.isCode(body.code())) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "That code is not right.");
        // someone early keeps the pass and gets in as soon as the doors open
        String pass = doors.doorPass();
        return withCookie(DoorCookies.DOOR, pass, access(pass, stage));
    }

    private Access access(String door, String stage) {
        boolean admitted = doors.admits(door, stage);
        return new Access(doors.locked(), doors.door().open(), admitted, !admitted && doors.isDoorPass(door));
    }

    private ResponseEntity<Access> withCookie(String name, String value, Access body) {
        String cookie = ResponseCookie.from(name, value).httpOnly(true).sameSite("Strict").secure(props.secureCookie())
                .path("/").maxAge(Duration.ofHours(24)).build().toString();
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, cookie).body(body);
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<Map<String, String>> refused(ResponseStatusException e) {
        String message = e.getStatusCode().value() == 429 ? "Too many tries, wait a minute." : e.getReason();
        return ResponseEntity.status(e.getStatusCode()).body(Map.of("error", message));
    }
}
