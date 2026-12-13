package live.talk.app.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.Map;
import live.talk.app.core.RuleException;
import live.talk.app.mcp.AgentMcpConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.web.context.WebServerInitializedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** The companion's MCP client: the only way its tools reach the services. */
@Component
public class McpGateway {
    private static final Logger log = LoggerFactory.getLogger(McpGateway.class);
    private static final String UNAVAILABLE = "That service is not available right now.";

    private final AgentMcpConfig.Access access;
    private final ObjectMapper json;
    private volatile int port;
    private McpSyncClient client;

    public McpGateway(AgentMcpConfig.Access access, ObjectMapper json) {
        this.access = access;
        this.json = json;
    }

    @EventListener
    void started(WebServerInitializedEvent event) {
        port = event.getWebServer().getPort();
    }

    /** caller is the person's session: it travels beside the arguments, where the model cannot reach it. */
    JsonNode call(String tool, Map<String, Object> arguments, String caller) {
        McpSchema.CallToolResult result;
        try {
            result = client().callTool(McpSchema.CallToolRequest.builder(tool).arguments(arguments)
                    .meta(Map.of(AgentMcpConfig.CALLER, caller)).build());
        } catch (RuntimeException e) {
            // never the arguments: they can hold what the person typed
            log.warn("MCP call to {} failed: {}", tool, e.getClass().getSimpleName());
            drop();
            throw new RuleException(UNAVAILABLE);
        }
        String text = result.content().isEmpty() || !(result.content().get(0) instanceof McpSchema.TextContent content)
                ? "" : content.text();
        if (Boolean.TRUE.equals(result.isError())) throw new RuleException(text.isBlank() ? UNAVAILABLE : text);
        try {
            return json.readTree(text);
        } catch (JsonProcessingException e) {
            throw new RuleException(UNAVAILABLE);
        }
    }

    <T> T read(JsonNode node, Class<T> type) {
        try {
            return json.treeToValue(node, type);
        } catch (JsonProcessingException e) {
            log.warn("An MCP result did not fit {}", type.getSimpleName());
            throw new RuleException(UNAVAILABLE);
        }
    }

    private synchronized McpSyncClient client() {
        if (client == null) {
            if (port == 0) throw new IllegalStateException("The web server is not running");
            var transport = HttpClientStreamableHttpTransport.builder("http://127.0.0.1:" + port)
                    .endpoint(AgentMcpConfig.PATH)
                    .httpRequestCustomizer((request, method, uri, body, context) ->
                            request.header("Authorization", "Bearer " + access.token()))
                    .build();
            McpSyncClient fresh = McpClient.sync(transport).requestTimeout(Duration.ofSeconds(20)).build();
            fresh.initialize();
            client = fresh;
        }
        return client;
    }

    @PreDestroy
    synchronized void drop() {
        if (client != null) client.close();
        client = null;
    }
}
