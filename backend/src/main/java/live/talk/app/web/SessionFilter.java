package live.talk.app.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Arrays;
import live.talk.app.core.AppProps;
import live.talk.app.core.Signer;
import live.talk.app.services.DoorService;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** CSRF header check, rate limits, the event lock and the anonymous per-device identity (signed cookie) for /api. */
@Component
public class SessionFilter extends OncePerRequestFilter {
    public static final String SESSION = "aem.session", CLIENT_IP = "aem.ip";
    private static final String COOKIE = "aem_sid";

    private final Signer signer;
    private final RateLimiter limiter;
    private final AppProps props;
    private final DoorService doors;

    public SessionFilter(Signer signer, RateLimiter limiter, AppProps props, DoorService doors) {
        this.doors = doors;
        this.signer = signer;
        this.limiter = limiter;
        this.props = props;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getServletPath().startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String ip = request.getRemoteAddr();
        if (props.trustCfHeader() && request.getHeader("CF-Connecting-IP") != null) ip = request.getHeader("CF-Connecting-IP");
        // other origins cannot send a custom header without a CORS preflight, which we never grant
        if (!request.getMethod().equals("GET") && !"1".equals(request.getHeader("X-AEM"))) {
            reject(response, 403, "Missing request header.");
            return;
        }
        // the speaker's moves must always get through, or the phones fall behind the big screen: a fast run
        // through the slides, or a room sharing one address, must not use up their allowance
        boolean speaker = speaker(request);
        if (!speaker && !limiter.allow("ip:" + ip, props.rate().perIpPerMinute())) {
            reject(response, 429, "Too many requests, wait a moment.");
            return;
        }
        // the door itself, and the programme with its reservation form for the stand page: reachable without a
        // pass, and they create no identity
        if (request.getServletPath().equals("/api/access") || request.getServletPath().equals("/api/programme")
                || request.getServletPath().equals("/api/programme/reserve")) {
            request.setAttribute(CLIENT_IP, ip);
            chain.doFilter(request, response);
            return;
        }
        // before any identity is made, so a locked app gives an outsider nothing at all
        if (!speaker && !doors.admits(DoorCookies.read(request, DoorCookies.DOOR), DoorCookies.read(request, DoorCookies.STAGE))) {
            reject(response, 403, "This app is open to people in the room. Scan the QR code on the screen.");
            return;
        }
        String token = request.getCookies() == null ? null : Arrays.stream(request.getCookies())
                .filter(c -> c.getName().equals(COOKIE)).map(Cookie::getValue).findFirst().orElse(null);
        if (!signer.valid("session", token)) {
            // only the bootstrap call creates identities, so cookie-less writes are refused
            if (!request.getServletPath().equals("/api/session")) {
                reject(response, 401, "Reload the page.");
                return;
            }
            if (!limiter.allow("new:" + ip, props.rate().newSessionsPerIpPerMinute())) {
                reject(response, 429, "Too many requests, wait a moment.");
                return;
            }
            token = signer.newToken("session");
            response.addHeader("Set-Cookie", ResponseCookie.from(COOKIE, token).httpOnly(true).sameSite("Strict")
                    .secure(props.secureCookie()).path("/").maxAge(Duration.ofHours(24)).build().toString());
        }
        String session = token.substring(0, token.indexOf('.'));
        if (!speaker && !limiter.allow("sid:" + session, props.rate().perSessionPerMinute())) {
            reject(response, 429, "Too many requests, wait a moment.");
            return;
        }
        request.setAttribute(SESSION, session);
        request.setAttribute(CLIENT_IP, ip);
        chain.doFilter(request, response);
    }

    /** A speaker call carrying the right key, or no key from the browser holding the speaker's pass while the doors
     *  are open. A wrong key is limited like any other request. */
    private boolean speaker(HttpServletRequest request) {
        if (!request.getServletPath().startsWith("/api/speaker/")) return false;
        String expected = props.speakerKey(), given = request.getHeader("X-Speaker-Key");
        if (given == null || given.isBlank())
            return doors.door().open() && doors.isStagePass(DoorCookies.read(request, DoorCookies.STAGE));
        return expected != null && !expected.isBlank() && MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                given.getBytes(StandardCharsets.UTF_8));
    }

    private static void reject(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.getWriter().write("{\"error\":\"" + message + "\"}");
    }
}
