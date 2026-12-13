package live.talk.app.mcp;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import live.talk.app.core.AppProps;
import live.talk.app.services.DoorService;
import live.talk.app.web.DoorCookies;
import live.talk.app.web.RateLimiter;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * MCP clients have no cookie, so the endpoint is limited by address. The specification asks servers to
 * check Origin, which stops other websites from calling it through a visitor's browser.
 */
@Component
public class McpGuardFilter extends OncePerRequestFilter {
    private final RateLimiter limiter;
    private final AppProps props;
    private final DoorService doors;

    /** How an MCP client on someone's laptop presents the event code; a browser sends its cookie instead. */
    public static final String CODE_HEADER = "X-AEM-Code";

    public McpGuardFilter(RateLimiter limiter, AppProps props, DoorService doors) {
        this.doors = doors;
        this.limiter = limiter;
        this.props = props;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // the decoded path the servlet is matched on, so an escaped spelling cannot slip past
        return !request.getServletPath().startsWith(McpConfig.PATH);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String origin = request.getHeader("Origin");
        if (origin != null && !sameHost(origin, request.getHeader("Host"))) {
            response.sendError(403, "Origin not allowed.");
            return;
        }
        String ip = request.getRemoteAddr();
        if (props.trustCfHeader() && request.getHeader("CF-Connecting-IP") != null) ip = request.getHeader("CF-Connecting-IP");
        // a room on one Wi-Fi shares an address, so this is a ceiling on floods rather than a per-person limit
        if (!limiter.allow("mcp:" + ip, props.rate().perIpPerMinute())) {
            response.sendError(429, "Too many requests, wait a moment.");
            return;
        }
        if (!admitted(request)) {
            response.sendError(403, "This server is open during the talk only, with the event code in the "
                    + CODE_HEADER + " header.");
            return;
        }
        chain.doFilter(request, response);
    }

    private boolean admitted(HttpServletRequest request) {
        if (doors.admits(DoorCookies.read(request, DoorCookies.DOOR), DoorCookies.read(request, DoorCookies.STAGE)))
            return true;
        return doors.door().open() && doors.isCode(request.getHeader(CODE_HEADER));
    }

    private static boolean sameHost(String origin, String host) {
        try {
            String authority = URI.create(origin).getRawAuthority();
            return authority != null && authority.equalsIgnoreCase(host);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
