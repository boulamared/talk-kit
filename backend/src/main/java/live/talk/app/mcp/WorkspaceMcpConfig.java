package live.talk.app.mcp;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.server.McpStatelessSyncServer;
import io.modelcontextprotocol.server.transport.HttpServletStatelessServerTransport;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import live.talk.app.core.Trace;
import live.talk.app.programme.AppsScript;
import live.talk.app.programme.SheetSync;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Acme Workspace, an MCP server at /workspace-mcp with the three tools that write to the event's Google Sheet and
 * its CV folder in Drive: add_reservation, add_meeting_request and add_application. Each one hands its row to the
 * Sheet's Apps Script, which writes a reference once, so calling again is safe. Like /agent-mcp it is private to this
 * program: a key made at start-up opens it, and the web server in front does not forward it.
 */
@Configuration
public class WorkspaceMcpConfig {
    public static final String PATH = "/workspace-mcp";
    /** A CV of 5 MB, in base64 inside JSON. */
    private static final int MAX_REQUEST_BYTES = 8 * 1024 * 1024;

    /** The key to this server. */
    public record Access(String token) {
        @Override
        public String toString() {
            return "Access[hidden]";
        }
    }

    @Bean
    Access workspaceMcpAccess() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return new Access(HexFormat.of().formatHex(bytes));
    }

    @Bean
    FilterRegistrationBean<Filter> workspaceMcpLock(Access access) {
        byte[] expected = ("Bearer " + access.token()).getBytes(StandardCharsets.UTF_8);
        Filter lock = (request, response, chain) -> {
            String given = ((HttpServletRequest) request).getHeader("Authorization");
            if (given == null || !MessageDigest.isEqual(expected, given.getBytes(StandardCharsets.UTF_8)))
                ((HttpServletResponse) response).sendError(401, "This endpoint is private.");
            else chain.doFilter(request, response);
        };
        var registration = new FilterRegistrationBean<>(lock);
        registration.setName("workspaceMcpLock");
        registration.addUrlPatterns(PATH);
        return registration;
    }

    @Bean
    ServletRegistrationBean<HttpServletStatelessServerTransport> workspaceMcpServlet(AppsScript sheet, Trace trace, ObjectMapper json) {
        var transport = HttpServletStatelessServerTransport.builder().messageEndpoint(PATH).maxRequestSize(MAX_REQUEST_BYTES).build();
        List<SyncToolSpecification> tools = new ArrayList<>();
        tools.add(write(json, trace, sheet, "add_reservation", "Add a workshop reservation",
                "Adds a workshop reservation to the Inscriptions tab of the event's Sheet, once per reference.", null,
                props(Map.of(), "reservedAt", "session", "title", "date", "start", "room", "name", "email", "company", "source"),
                List.of("id", "title", "name", "email")));
        tools.add(write(json, trace, sheet, "add_meeting_request", "Add a meeting request",
                "Adds a meeting request to the Rendez-vous tab of the event's Sheet, once per reference.", "contact",
                props(Map.of(), "receivedAt", "name", "company", "role", "email", "phone", "topic", "message"),
                List.of("id", "name", "email")));
        tools.add(write(json, trace, sheet, "add_application", "Add an application with its CV",
                "Puts the CV in the event's Drive folder and adds the application, with a link to the file, to the CV tab. "
                        + "Once per reference.", "resume",
                props(Map.of("mimeType", Map.of("type", "string", "enum", List.of("application/pdf", "application/msword",
                                "application/vnd.openxmlformats-officedocument.wordprocessingml.document")),
                        "base64", Map.of("type", "string", "maxLength", MAX_REQUEST_BYTES)),
                        "receivedAt", "name", "email", "phone", "profile", "experience", "linkedin"),
                List.of("id", "name", "email", "mimeType", "base64")));
        McpStatelessSyncServer server = McpServer.sync(transport)
                .serverInfo("company-workspace", "0.1.0")
                .capabilities(McpSchema.ServerCapabilities.builder().tools(false).build())
                .tools(tools)
                .build();
        var registration = new ServletRegistrationBean<>(transport, PATH) {
            @Override
            public String toString() {
                return "workspace MCP " + server.getServerInfo().name();
            }
        };
        registration.setName("workspaceMcp");
        return registration;
    }

    /** The reference, the given fields as text, and any field that needs more than text. */
    private static Map<String, Object> props(Map<String, Object> special, String... fields) {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("id", Map.of("type", "string", "minLength", 1, "maxLength", 40));
        for (String field : fields) properties.put(field, Map.of("type", "string", "maxLength", 2000));
        properties.putAll(special);
        return properties;
    }

    /**
     * One write tool. Its answer says what the queue should do next: OK (written, or there already), RETRY (the Sheet
     * could not take it now) or DROP (it never will, a bad file say).
     */
    private static SyncToolSpecification write(ObjectMapper json, Trace trace, AppsScript sheet, String name, String title,
                                               String description, String type, Map<String, Object> properties, List<String> required) {
        var definition = McpSchema.Tool.builder(name, McpConfig.schema(properties, required)).title(title).description(description)
                .annotations(McpSchema.ToolAnnotations.builder().readOnlyHint(false).destructiveHint(false)
                        .idempotentHint(true).openWorldHint(true).build())
                .build();
        return SyncToolSpecification.builder().tool(definition).callHandler((context, request) -> {
            Map<String, Object> body = new LinkedHashMap<>();
            if (type != null) body.put("type", type);
            if (request.arguments() != null)
                request.arguments().forEach((key, value) -> { if (properties.containsKey(key)) body.put(key, value); });
            // a CV goes through Drive and can take up to a minute
            SheetSync.Result result = sheet.send(body, Duration.ofSeconds("resume".equals(type) ? 90 : 20));
            // what was written never goes to the trace, only that it was tried
            trace.log("Acme Workspace (MCP)", name, result == SheetSync.Result.OK);
            try {
                return McpSchema.CallToolResult.builder().addTextContent(json.writeValueAsString(Map.of("result", result.name())))
                        .isError(result != SheetSync.Result.OK).build();
            } catch (JsonProcessingException e) {
                return McpSchema.CallToolResult.builder().addTextContent("{\"result\":\"RETRY\"}").isError(true).build();
            }
        }).build();
    }
}
