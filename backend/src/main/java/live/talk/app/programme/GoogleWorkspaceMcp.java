package live.talk.app.programme;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpError;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.annotation.PreDestroy;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import live.talk.app.core.Trace;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Writes to the event's Google Sheet and its CV folder in Drive through Google's own Workspace MCP servers
 * (sheetsmcp.googleapis.com and drivemcp.googleapis.com): an append_values call per row and a create_file call per CV,
 * with an OAuth token of the Google account that owns the Sheet. The rows have the columns of the aem-programme
 * Apps Script, so both apps fill the same tabs. A reference already in the tab is not written again, so a retry is safe.
 */
@Component
public class GoogleWorkspaceMcp {
    private static final Logger log = LoggerFactory.getLogger(GoogleWorkspaceMcp.class);
    static final String SHEETS = "https://sheetsmcp.googleapis.com", DRIVE = "https://drivemcp.googleapis.com";
    private static final String TOKEN_URL = "https://oauth2.googleapis.com/token";
    /** Google's answer when an action waits for a person's approval, which a server cannot give. */
    private static final int NEEDS_APPROVAL = -32021;
    private static final Map<String, String> CV_TYPES = Map.of("application/pdf", ".pdf", "application/msword", ".doc",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document", ".docx");
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.of("Africa/Casablanca"));
    private static final Set<String> TABS = Set.of("Inscriptions", "Rendez-vous", "CV");

    /** One MCP tool call; a seam so the tests can stand in for Google. */
    interface Tools {
        JsonNode call(String server, String tool, Map<String, Object> arguments);
    }

    private final JdbcClient db;
    private final ObjectMapper json;
    private final Trace trace;
    private final String clientId, clientSecret, refreshToken, sheetId, folderId;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private Tools tools = this::callGoogle;
    private final Map<String, McpSyncClient> clients = new java.util.concurrent.ConcurrentHashMap<>();
    private String accessToken;
    private Instant accessUntil = Instant.EPOCH;

    public GoogleWorkspaceMcp(JdbcClient db, ObjectMapper json, Trace trace,
                              @Value("${app.google.client-id:}") String clientId, @Value("${app.google.client-secret:}") String clientSecret,
                              @Value("${app.google.refresh-token:}") String refreshToken, @Value("${app.google.sheet-id:}") String sheetId,
                              @Value("${app.google.cv-folder-id:}") String folderId) {
        this.db = db;
        this.json = json;
        this.trace = trace;
        this.clientId = clientId == null ? "" : clientId.strip();
        this.clientSecret = clientSecret == null ? "" : clientSecret.strip();
        this.refreshToken = refreshToken == null ? "" : refreshToken.strip();
        this.sheetId = sheetId == null ? "" : sheetId.strip();
        this.folderId = folderId == null ? "" : folderId.strip();
    }

    public boolean enabled() {
        return !clientId.isEmpty() && !clientSecret.isEmpty() && !refreshToken.isEmpty() && !sheetId.isEmpty() && !folderId.isEmpty();
    }

    void useTools(Tools tools) {
        this.tools = tools;
    }

    /** Writes one reservation, meeting request or CV. body is what the outbox keeps, in the Apps Script's API.md format. */
    SheetSync.Result deliver(Map<String, Object> body) {
        String type = text(body, "type");
        String id = text(body, "id");
        if (id.isEmpty()) return SheetSync.Result.DROP;
        try {
            return switch (type) {
                case "" -> row("Inscriptions", id, List.of(when(body, "reservedAt"), id, text(body, "title"), text(body, "date"),
                        text(body, "start"), text(body, "room"), text(body, "name"), text(body, "email"), "", text(body, "company"), "",
                        "landing".equals(text(body, "source")) ? "Companion · page du stand" : "Companion · chat"));
                case "contact" -> row("Rendez-vous", id, List.of(when(body, "receivedAt"), id, text(body, "name"), text(body, "company"),
                        text(body, "role"), text(body, "email"), text(body, "phone"), text(body, "topic"), text(body, "message")));
                case "resume" -> resume(id, body);
                default -> SheetSync.Result.DROP;
            };
        } catch (McpError e) {
            if (e.getJsonRpcError() != null && e.getJsonRpcError().code() == NEEDS_APPROVAL)
                log.warn("Google asks a person to approve each write. In the Google Admin console, allow these actions for this app");
            else log.warn("Google Workspace MCP refused a {}: {}", type.isEmpty() ? "reservation" : type, e.getMessage());
            return SheetSync.Result.RETRY;
        } catch (RuntimeException e) {
            // never the body: it holds what the person typed
            log.warn("Google Workspace MCP could not be reached: {}", e.getClass().getSimpleName());
            drop();
            return SheetSync.Result.RETRY;
        }
    }

    private SheetSync.Result resume(String id, Map<String, Object> body) {
        String mime = text(body, "mimeType"), base64 = text(body, "base64");
        if (!CV_TYPES.containsKey(mime) || base64.isEmpty()) return SheetSync.Result.DROP;
        if (seen("CV", id)) return SheetSync.Result.OK;
        // the file first, kept here by reference, so a row that fails after it does not upload the CV twice
        String url = db.sql("SELECT url FROM sheet_file WHERE id = ?").param(id).query(String.class).optional().orElse(null);
        if (url == null) {
            String title = (WHEN.format(Instant.now()).replace(":", "") + " - " + text(body, "name") + " - " + id + CV_TYPES.get(mime))
                    .replaceAll("[\\\\/:*?\"<>|]", "_");
            JsonNode file = tool(DRIVE, "create_file", Map.of("title", title, "parentId", folderId, "contentMimeType", mime,
                    "base64Content", base64, "disableConversionToGoogleType", true));
            url = file.path("viewUrl").asText(file.path("id").asText(""));
            if (url.isEmpty()) throw new IllegalStateException("no file in Drive's answer");
            db.sql("INSERT OR REPLACE INTO sheet_file (id, url, at) VALUES (?,?,?)").params(id, url, System.currentTimeMillis()).update();
        }
        SheetSync.Result result = row("CV", id, List.of(when(body, "receivedAt"), id, text(body, "name"), text(body, "email"),
                text(body, "phone"), text(body, "profile"), text(body, "experience"), text(body, "linkedin"), url));
        if (result == SheetSync.Result.OK) db.sql("DELETE FROM sheet_file WHERE id = ?").param(id).update();
        return result;
    }

    private SheetSync.Result row(String tab, String id, List<String> cells) {
        if (!TABS.contains(tab)) return SheetSync.Result.DROP;
        if (seen(tab, id)) return SheetSync.Result.OK;
        List<String> row = new ArrayList<>();
        for (String cell : cells) row.add(cell(cell));
        tool(SHEETS, "append_values", Map.of("spreadsheetId", sheetId, "range", "'" + tab + "'!A1", "values", List.of(row)));
        return SheetSync.Result.OK;
    }

    /** Whether the tab's reference column (B) already holds this reference. */
    private boolean seen(String tab, String id) {
        JsonNode values = tool(SHEETS, "get_values", Map.of("spreadsheetId", sheetId, "range", "'" + tab + "'!B:B")).path("values");
        for (JsonNode row : values)
            if (row.isArray() && id.equals(row.path(0).asText())) return true;
        return false;
    }

    private JsonNode tool(String server, String name, Map<String, Object> arguments) {
        boolean ok = false;
        try {
            JsonNode result = tools.call(server, name, arguments);
            ok = true;
            return result;
        } finally {
            // shown under the hood like the companion's own tools; never the arguments
            trace.log(server.equals(DRIVE) ? "Google Drive (MCP)" : "Google Sheets (MCP)", name, ok);
        }
    }

    private JsonNode callGoogle(String server, String name, Map<String, Object> arguments) {
        McpSchema.CallToolResult result = client(server).callTool(McpSchema.CallToolRequest.builder(name).arguments(arguments).build());
        String text = result.content() == null || result.content().isEmpty()
                || !(result.content().get(0) instanceof McpSchema.TextContent content) ? "" : content.text();
        if (Boolean.TRUE.equals(result.isError())) throw new IllegalStateException(name + " failed");
        if (result.structuredContent() != null) return json.valueToTree(result.structuredContent());
        try {
            return text.isBlank() ? json.createObjectNode() : json.readTree(text);
        } catch (Exception e) {
            return json.createObjectNode();
        }
    }

    private McpSyncClient client(String server) {
        return clients.computeIfAbsent(server, base -> {
            var transport = HttpClientStreamableHttpTransport.builder(base).endpoint("/mcp/v1")
                    .httpRequestCustomizer((request, method, uri, body, context) -> request.header("Authorization", "Bearer " + token()))
                    .build();
            // no elicitation capability: a write that needs a person's approval fails instead of waiting for one
            McpSyncClient fresh = McpClient.sync(transport).requestTimeout(Duration.ofSeconds(90))
                    .clientInfo(new McpSchema.Implementation("talk-live", "1.0")).build();
            fresh.initialize();
            return fresh;
        });
    }

    /** An access token from the refresh token, kept until a minute before it ends. */
    private synchronized String token() {
        if (accessToken != null && Instant.now().isBefore(accessUntil)) return accessToken;
        String form = "grant_type=refresh_token&client_id=" + enc(clientId) + "&client_secret=" + enc(clientSecret)
                + "&refresh_token=" + enc(refreshToken);
        try {
            HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create(TOKEN_URL)).timeout(Duration.ofSeconds(15))
                    .header("Content-Type", "application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(form)).build(),
                    HttpResponse.BodyHandlers.ofString());
            JsonNode reply = json.readTree(response.body());
            if (response.statusCode() != 200 || reply.path("access_token").asText("").isEmpty()) {
                // the reason (invalid_grant: the refresh token was revoked or ran out), never the token
                log.warn("Google refused the refresh token: {}", reply.path("error").asText("HTTP " + response.statusCode()));
                throw new IllegalStateException("no Google token");
            }
            accessToken = reply.path("access_token").asText();
            accessUntil = Instant.now().plusSeconds(Math.max(60, reply.path("expires_in").asLong(3600) - 60));
            return accessToken;
        } catch (java.io.IOException | InterruptedException e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            throw new IllegalStateException("Google's token service could not be reached");
        }
    }

    private static String enc(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String text(Map<String, Object> body, String key) {
        Object value = body.get(key);
        return value == null ? "" : String.valueOf(value).strip();
    }

    private static String when(Map<String, Object> body, String key) {
        try {
            return WHEN.format(Instant.parse(text(body, key)));
        } catch (RuntimeException e) {
            return WHEN.format(Instant.now());
        }
    }

    /** Text only, never a formula, like the Apps Script's cell_: a leading apostrophe keeps "=...", "+212..." as text. */
    static String cell(String value) {
        String s = value == null ? "" : value.strip();
        if (s.length() > 2000) s = s.substring(0, 2000);
        return s.matches("(?s)^[=+\\-@].*") ? "'" + s : s;
    }

    @PreDestroy
    void drop() {
        clients.values().forEach(c -> {
            try { c.close(); } catch (RuntimeException ignored) { }
        });
        clients.clear();
    }
}
