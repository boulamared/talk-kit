package live.talk.app.programme;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The event Sheet's Apps Script web app (the aem-programme repo, apps-script/Code.gs and API.md): it writes the rows
 * and puts each CV in the Sheet's Drive folder. Only the Acme Workspace MCP server calls it, adding the secret here.
 */
@Component
public class AppsScript {
    private static final Logger log = LoggerFactory.getLogger(AppsScript.class);
    /** Refusals that sending again will not change (API.md). */
    private static final Set<String> FINAL = Set.of("bad file", "file too large", "unknown type", "missing id", "bad request");

    private final ObjectMapper json;
    private String url, secret;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NORMAL).build();

    public AppsScript(ObjectMapper json, @Value("${app.programme.sheet-url:}") String url,
                      @Value("${app.programme.sheet-secret:}") String secret) {
        this.json = json;
        this.url = url == null ? "" : url.strip();
        this.secret = secret == null ? "" : secret;
        if (!this.url.isEmpty() && !this.url.startsWith("https://"))
            throw new IllegalStateException("OPS_SHEET_URL must start with https://");
    }

    public boolean enabled() {
        return !url.isEmpty();
    }

    /** Sends one request in API.md's format (without the secret, which is added here). */
    public SheetSync.Result send(Map<String, Object> body, Duration timeout) {
        if (!enabled()) return SheetSync.Result.RETRY;
        Map<String, Object> signed = new LinkedHashMap<>();
        signed.putAll(body);
        signed.put("secret", secret);
        try {
            HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(timeout)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(signed))).build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) {
                log.warn("The event sheet answered HTTP {}", response.statusCode());
                return SheetSync.Result.RETRY;
            }
            var reply = json.readTree(response.body());
            if (reply.path("ok").asBoolean(false)) return SheetSync.Result.OK;
            String error = reply.path("error").asText("");
            log.warn("The event sheet refused a {}: {}", body.getOrDefault("type", "reservation"), error);
            return FINAL.contains(error) ? SheetSync.Result.DROP : SheetSync.Result.RETRY;
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            // not JSON (a Google sign-in page) or no answer: a wrong deployment or a slow Google, so keep it for later
            log.warn("The event sheet could not be reached: {}", e.getClass().getSimpleName());
            return SheetSync.Result.RETRY;
        }
    }
}
