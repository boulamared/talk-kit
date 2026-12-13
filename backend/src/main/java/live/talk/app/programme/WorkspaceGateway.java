package live.talk.app.programme;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import live.talk.app.mcp.WorkspaceMcpConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.web.context.WebServerInitializedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** The Sheet queue's MCP client: it reaches the event's Sheet and Drive only through the Acme Workspace MCP tools. */
@Component
public class WorkspaceGateway {
    private static final Logger log = LoggerFactory.getLogger(WorkspaceGateway.class);
    /** The tool for each kind of request, by its API.md type ("" is a companion reservation). */
    private static final Map<String, String> TOOLS = Map.of("", "add_reservation", "contact", "add_meeting_request",
            "resume", "add_application");

    private final WorkspaceMcpConfig.Access access;
    private final ObjectMapper json;
    private volatile int port;
    private McpSyncClient client;

    public WorkspaceGateway(WorkspaceMcpConfig.Access access, ObjectMapper json) {
        this.access = access;
        this.json = json;
    }

    @EventListener
    void started(WebServerInitializedEvent event) {
        // the main web server only: a separate management server would have its own port
        if (event.getApplicationContext().getServerNamespace() == null) port = event.getWebServer().getPort();
    }

    /** Writes one reservation, meeting request or CV, in API.md's format without the secret. */
    SheetSync.Result deliver(Map<String, Object> body) {
        Object type = body.getOrDefault("type", "");
        String tool = TOOLS.get(String.valueOf(type));
        if (tool == null) return SheetSync.Result.DROP;
        Map<String, Object> arguments = new LinkedHashMap<>(body);
        arguments.remove("type");
        arguments.remove("secret");
        try {
            McpSchema.CallToolResult result = client().callTool(McpSchema.CallToolRequest.builder(tool).arguments(arguments).build());
            String text = result.content() == null || result.content().isEmpty()
                    || !(result.content().get(0) instanceof McpSchema.TextContent content) ? "" : content.text();
            String outcome = text.isBlank() ? "" : json.readTree(text).path("result").asText("");
            if (outcome.equals("OK") || outcome.equals("DROP")) return SheetSync.Result.valueOf(outcome);
            // a refusal of the arguments themselves (a missing name, say) will not change by sending again
            if (Boolean.TRUE.equals(result.isError()) && outcome.isEmpty()) {
                log.warn("The Acme Workspace MCP server refused {}: {}", tool, text.length() > 200 ? text.substring(0, 200) : text);
                return SheetSync.Result.DROP;
            }
            return SheetSync.Result.RETRY;
        } catch (Exception e) {
            // never the arguments: they hold what the person typed
            log.warn("The Acme Workspace MCP server could not be reached: {}", e.getClass().getSimpleName());
            drop();
            return SheetSync.Result.RETRY;
        }
    }

    private synchronized McpSyncClient client() {
        if (client == null) {
            if (port == 0) throw new IllegalStateException("The web server is not running");
            var transport = HttpClientStreamableHttpTransport.builder("http://127.0.0.1:" + port)
                    .endpoint(WorkspaceMcpConfig.PATH)
                    .httpRequestCustomizer((request, method, uri, body, context) ->
                            request.header("Authorization", "Bearer " + access.token()))
                    .build();
            McpSyncClient fresh = McpClient.sync(transport).requestTimeout(Duration.ofSeconds(100)).build();
            fresh.initialize();
            client = fresh;
        }
        return client;
    }

    @PreDestroy
    synchronized void drop() {
        if (client != null) {
            try { client.close(); } catch (RuntimeException ignored) { }
        }
        client = null;
    }
}
