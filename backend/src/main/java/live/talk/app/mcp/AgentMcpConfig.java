package live.talk.app.mcp;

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
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import live.talk.app.core.Pending;
import live.talk.app.core.RuleException;
import live.talk.app.services.Applications;
import live.talk.app.services.ContentService;
import live.talk.app.services.InvoiceService;
import live.talk.app.services.CompanyService;
import live.talk.app.services.PollService;
import live.talk.app.services.QuestionService;
import live.talk.app.services.ResultsService;
import live.talk.app.services.Signups;
import live.talk.app.services.TalkService;
import live.talk.app.services.WeatherService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The MCP server the companion itself uses, at /agent-mcp: the public read tools, plus the ones that act
 * for one person. It is private to this program: a key made at start-up and never written anywhere opens it,
 * and the web server in front does not forward it. Even here no tool writes anything: propose_* tools hand
 * back a proposal that only the person's own tap can confirm.
 */
@Configuration
public class AgentMcpConfig {
    public static final String PATH = "/agent-mcp";
    /** Where a request says whose it is. Set by the agent's code, never by the model, which only fills arguments. */
    public static final String CALLER = "aem/caller";

    /** The key to this server. */
    public record Access(String token) {
        @Override
        public String toString() {
            return "Access[hidden]";
        }
    }

    @Bean
    Access agentMcpAccess() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return new Access(HexFormat.of().formatHex(bytes));
    }

    @Bean
    FilterRegistrationBean<Filter> agentMcpLock(Access access) {
        byte[] expected = ("Bearer " + access.token()).getBytes(StandardCharsets.UTF_8);
        Filter lock = (request, response, chain) -> {
            String given = ((HttpServletRequest) request).getHeader("Authorization");
            if (given == null || !MessageDigest.isEqual(expected, given.getBytes(StandardCharsets.UTF_8)))
                ((HttpServletResponse) response).sendError(401, "This endpoint is private.");
            else chain.doFilter(request, response);
        };
        var registration = new FilterRegistrationBean<>(lock);
        registration.setName("agentMcpLock");
        registration.addUrlPatterns(PATH);
        return registration;
    }

    @Bean
    ServletRegistrationBean<HttpServletStatelessServerTransport> agentMcpServlet(
            McpConfig shared, ObjectMapper json, PollService polls, QuestionService questions, ResultsService results,
            InvoiceService invoices, ContentService content, CompanyService company, WeatherService weather,
            TalkService talk, Applications applications, Signups signups, live.talk.app.programme.ProgrammeService programme) {
        var transport = HttpServletStatelessServerTransport.builder().messageEndpoint(PATH).maxRequestSize(16 * 1024).build();
        List<SyncToolSpecification> tools = new ArrayList<>(shared.readTools(AgentMcpConfig::caller, polls, results,
                invoices, content, company, weather, talk));
        tools.add(shared.programmeTool(programme));
        tools.add(shared.personalTool("propose_vote", "Propose a vote",
                "PollService: propose a vote by option number. Records nothing until the person confirms.",
                McpConfig.schema(Map.of("option_number", Map.of("type", "integer")), List.of("option_number")),
                (args, request) -> proposal(json, polls.propose(((Number) args.get("option_number")).intValue()))));
        tools.add(shared.personalTool("propose_question", "Propose a question",
                "QuestionService: propose a question for the speakers. Sends nothing until the person confirms.",
                McpConfig.schema(Map.of("text", Map.of("type", "string")), List.of()),
                (args, request) -> proposal(json, questions.propose(caller(request),
                        args.get("text") instanceof String value ? value : ""))));
        tools.add(shared.personalTool("propose_payment", "Propose paying an invoice",
                "InvoiceService: propose paying a demo invoice. Pays nothing until the person confirms.",
                McpConfig.schema(Map.of("invoice_id", Map.of("type", "string")), List.of()),
                (args, request) -> proposal(json, invoices.propose(caller(request),
                        args.get("invoice_id") instanceof String value ? value : ""))));
        tools.add(shared.personalTool("propose_application", "Start an application to Acme",
                "ApplicationService: checks that the person attached a CV and can still apply, and names the form the phone "
                        + "shows next. Sends nothing: the phone asks for the details and sends them only on the person's yes.",
                McpConfig.schema(Map.of("path", Map.of("type", "string", "maxLength", 20)), List.of()),
                (args, request) -> {
                    String path = args.get("path") instanceof String value ? value : "";
                    Map<String, Object> form = new java.util.LinkedHashMap<>();
                    form.put("type", "form");
                    form.put("form", "cvform");
                    form.put("fileName", applications.ready(caller(request), path).name());
                    form.put("path", path);
                    return form;
                }));
        tools.add(shared.personalTool("propose_sign_up", "Propose adding the person to a talk",
                "EventService: propose adding the person to the list of one of Acme's talks. Nothing is added until they confirm.",
                McpConfig.schema(Map.of("talk_id", Map.of("type", "string", "maxLength", 60)), List.of()),
                (args, request) -> proposal(json, signups.propose(caller(request),
                        args.get("talk_id") instanceof String value ? value : ""))));
        McpStatelessSyncServer server = McpServer.sync(transport)
                .serverInfo("demo-conf-agent-tools", "0.1.0")
                .capabilities(McpSchema.ServerCapabilities.builder().tools(false).build())
                .tools(tools)
                .build();
        var registration = new ServletRegistrationBean<>(transport, PATH) {
            @Override
            public String toString() {
                return "agent MCP " + server.getServerInfo().name();
            }
        };
        registration.setName("agentMcp");
        return registration;
    }

    private static String caller(McpSchema.CallToolRequest request) {
        if (request.meta() != null && request.meta().get(CALLER) instanceof String who && !who.isBlank()) return who;
        throw new RuleException("The request does not say who it is for.");
    }

    private static Map<String, Object> proposal(ObjectMapper json, Pending pending) {
        return Map.of("type", pending.type(), "proposal", json.valueToTree(pending));
    }
}
