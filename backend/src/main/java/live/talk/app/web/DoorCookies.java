package live.talk.app.web;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Arrays;

/** The two passes of the event lock, as cookies: the attendee's and the speaker's screens'. */
public final class DoorCookies {
    public static final String DOOR = "aem_door", STAGE = "aem_stage";

    private DoorCookies() {}

    public static String read(HttpServletRequest request, String name) {
        return request.getCookies() == null ? null : Arrays.stream(request.getCookies())
                .filter(c -> c.getName().equals(name)).map(Cookie::getValue).findFirst().orElse(null);
    }
}
