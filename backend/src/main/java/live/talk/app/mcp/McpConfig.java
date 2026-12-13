package live.talk.app.mcp;

import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.server.McpStatelessSyncServer;
import io.modelcontextprotocol.server.transport.HttpServletStatelessServerTransport;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.stream.IntStream;
import live.talk.app.core.RuleException;
import live.talk.app.services.ContentService;
import live.talk.app.services.InvoiceService;
import live.talk.app.services.CompanyService;
import live.talk.app.services.TalkService;
import live.talk.app.services.WeatherService;
import live.talk.app.services.PollService;
import live.talk.app.services.ResultsService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The headless services as a real MCP server at /mcp (Streamable HTTP, stateless). It is public, so it is
 * least privilege: read-only tools and no way to vote, ask or pay. Invoices are those of the made-up
 * customer and never reflect any attendee's demo payment. {@link McpGuardFilter} guards the endpoint.
 */
@Configuration
public class McpConfig {
    public static final String PATH = "/mcp";
    /** A session id no cookie can produce, so MCP callers see the untouched demo account. */
    private static final String DEMO_SESSION = "mcp:demo";
    private static final int MAX_REQUEST_BYTES = 16 * 1024;

    private final ObjectMapper json;

    public McpConfig(ObjectMapper json) {
        this.json = json;
    }

    @Bean
    HttpServletStatelessServerTransport mcpTransport() {
        return HttpServletStatelessServerTransport.builder().messageEndpoint(PATH).maxRequestSize(MAX_REQUEST_BYTES).build();
    }

    @Bean
    ServletRegistrationBean<HttpServletStatelessServerTransport> mcpServlet(HttpServletStatelessServerTransport transport) {
        var registration = new ServletRegistrationBean<>(transport, PATH);
        registration.setName("mcp");
        return registration;
    }

    @Bean(destroyMethod = "close")
    McpStatelessSyncServer mcpServer(HttpServletStatelessServerTransport transport, PollService polls, ResultsService results,
                                     InvoiceService invoices, ContentService content,
                                     CompanyService company, WeatherService weather, TalkService talk,
                                     live.talk.app.programme.ProgrammeService programme) {
        // MCP callers have no identity here: whoever they are, they see the untouched demo account
        List<SyncToolSpecification> tools = new java.util.ArrayList<>(readTools(request -> DEMO_SESSION, polls, results, invoices, content,
                company, weather, talk));
        tools.add(programmeTool(programme));
        return McpServer.sync(transport)
                .serverInfo("demo-conf-services", "0.1.0")
                .instructions("Read-only tools of the DemoConf talk demo. Nothing here can vote or pay.")
                .capabilities(McpSchema.ServerCapabilities.builder().tools(false).build())
                .tools(tools)
                .build();
    }

    /** The read tools, the same on both servers. caller says whose demo account a request is about. */
    List<SyncToolSpecification> readTools(Function<McpSchema.CallToolRequest, String> caller, PollService polls,
                                          ResultsService results, InvoiceService invoices, ContentService content,
                                          CompanyService company, WeatherService weather, TalkService talk) {
        return List.of(
                tool("current_poll", "The vote on the big screen",
                        "PollService: the vote currently on the big screen, with numbered options.",
                        schema(Map.of(), List.of()), args -> currentPoll(polls)),
                tool("results", "Vote results",
                        "ResultsService: live results of a poll (default: the one on screen).",
                        schema(Map.of("poll_id", choice(polls.all().stream().map(PollService.Poll::id).toList())), List.of()),
                        args -> {
                            if (text(args, "poll_id") == null && polls.state().pollId() == null)
                                throw new RuleException("No vote is on the big screen. Pass a poll_id.");
                            return results.results(text(args, "poll_id"));
                        }),
                tool("get_topic", "Talk content", "TalkService: the talk's content on one topic, once the talk has shown it.",
                        schema(Map.of("topic", choice(content.names())), List.of("topic")),
                        args -> talk.topic(text(args, "topic"))),
                personalTool("list_invoices", "Demo invoices",
                        "InvoiceService: invoices and wallet of Amina, a made-up demo customer.",
                        schema(Map.of(), List.of()), (args, request) -> invoices.list(caller.apply(request))),
                personalTool("explain_invoice", "Why an invoice changed",
                        "InvoiceService: line items of one demo invoice and why it changed.",
                        schema(Map.of("invoice_id", choice(List.of("2026-09", "2026-10"))), List.of("invoice_id")),
                        (args, request) -> invoices.explain(caller.apply(request), text(args, "invoice_id"))),
                tool("talk_now", "Where the talk is",
                        "TalkService: the slide on the big screen, with only what it has revealed.",
                        schema(Map.of(), List.of()), args -> talk.tracedNow()),
                tool("talk_catch_up", "Catch up on the talk",
                        "TalkService: what the talk has covered so far and how closed votes went.",
                        schema(Map.of(), List.of()), args -> talk.catchUp()),
                tool("company_talks", "Acme's talks", "CompanyService: Acme's talks at the event and the days left.",
                        schema(Map.of(), List.of()), args -> company.talks()),
                tool("company_info", "About Acme", "CompanyService: facts about Acme, the Acme company in Casablanca, from a dated snapshot of company.com.",
                        schema(Map.of("section", choice(company.sections())), List.of()),
                        args -> company.about(text(args, "section"))),
                tool("company_search", "Search Acme's information",
                        "CompanyService: the lines of Acme's information that match some English keywords.",
                        schema(Map.of("query", Map.of("type", "string", "maxLength", 200)), List.of("query")),
                        args -> company.search(text(args, "query"))),
                tool("join_company", "Join Acme", "CompanyService: career paths and the official careers page.",
                        schema(Map.of("path", choice(company.careerPathNames())), List.of()),
                        args -> company.careers(text(args, "path"))),
                tool("contact_company", "Contact Acme", "CompanyService: the official ways to reach Acme. It sends no message.",
                        schema(Map.of("reason", choice(CompanyService.REASONS)), List.of()),
                        args -> company.contact(text(args, "reason"))),
                openWorld(tool("weather", "Weather", "WeatherService: live weather and forecast for a city, from Open-Meteo.com (CC BY 4.0).",
                        schema(Map.of("city", Map.of("type", "string", "maxLength", 40)), List.of()),
                        args -> weather.forecast(text(args, "city")))));
    }

    /** Acme's programme for the day, with places left in each workshop. Names and e-mails never come out of it. */
    SyncToolSpecification programmeTool(live.talk.app.programme.ProgrammeService programme) {
        return tool("programme", "Acme's programme",
                "ProgrammeService: Acme's sessions at the event (workshops, Espace Acme sessions, the Easy Talk), with places left in each one that takes reservations.",
                schema(Map.of(), List.of()), args -> programme.programme());
    }

    private static Object currentPoll(PollService polls) {
        PollService.State state = polls.current();
        if (state.pollId() == null) return Map.of("message", "No vote is on the big screen right now.");
        PollService.Poll poll = polls.find(state.pollId()).orElseThrow();
        return Map.of("pollId", poll.id(), "question", poll.q(), "open", state.open(), "options",
                IntStream.range(0, poll.o().size()).mapToObj(i -> Map.of("number", i + 1, "text", poll.o().get(i))).toList());
    }

    private static String text(Map<String, Object> args, String key) {
        return args.get(key) instanceof String value && !value.isBlank() ? value : null;
    }

    private static Map<String, Object> choice(List<String> values) {
        return Map.of("type", "string", "enum", values);
    }

    static Map<String, Object> schema(Map<String, Object> properties, List<String> required) {
        return Map.of("type", "object", "properties", properties, "required", required, "additionalProperties", false);
    }

    /** The one tool that reaches outside this server says so. */
    private static SyncToolSpecification openWorld(SyncToolSpecification tool) {
        McpSchema.Tool t = tool.tool();
        var definition = McpSchema.Tool.builder(t.name(), t.inputSchema()).title(t.title()).description(t.description())
                .annotations(McpSchema.ToolAnnotations.builder().readOnlyHint(true).destructiveHint(false)
                        .openWorldHint(true).build())
                .build();
        return SyncToolSpecification.builder().tool(definition).callHandler(tool.callHandler()).build();
    }

    private SyncToolSpecification tool(String name, String title, String description, Map<String, Object> input,
                                       Function<Map<String, Object>, Object> run) {
        return personalTool(name, title, description, input, (args, request) -> run.apply(args));
    }

    /** A tool whose answer depends on who is asking, which the request says outside its arguments. */
    SyncToolSpecification personalTool(String name, String title, String description, Map<String, Object> input,
                                       BiFunction<Map<String, Object>, McpSchema.CallToolRequest, Object> run) {
        var definition = McpSchema.Tool.builder(name, input).title(title).description(description)
                .annotations(McpSchema.ToolAnnotations.builder().readOnlyHint(true).destructiveHint(false)
                        .openWorldHint(false).build())
                .build();
        return SyncToolSpecification.builder().tool(definition).callHandler((context, request) -> {
            try {
                Object result = run.apply(request.arguments() == null ? Map.of() : request.arguments(), request);
                return McpSchema.CallToolResult.builder().addTextContent(json.writeValueAsString(result)).isError(false).build();
            } catch (RuleException e) {
                return McpSchema.CallToolResult.builder().addTextContent(e.getMessage()).isError(true).build();
            } catch (JsonProcessingException e) {
                return McpSchema.CallToolResult.builder().addTextContent("The result could not be written.").isError(true).build();
            }
        }).build();
    }
}
