package live.talk.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import java.net.URI;
import java.util.Map;
import live.talk.app.services.PollService;
import live.talk.app.services.ResultsService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.*;

/** Drives /mcp with the official SDK's client, as an outside MCP host would. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.datasource.url=jdbc:sqlite:target/test-mcp.db", "app.agent.enabled=false"})
class McpTest {
    @LocalServerPort int port;
    @Autowired TestRestTemplate http;
    @Autowired PollService polls;
    @Autowired ResultsService results;

    private McpSyncClient connect() {
        McpSyncClient client = McpClient.sync(
                HttpClientStreamableHttpTransport.builder("http://127.0.0.1:" + port).endpoint("/mcp").build()).build();
        client.initialize();
        return client;
    }

    private static String text(McpSchema.CallToolResult result) {
        return ((McpSchema.TextContent) result.content().get(0)).text();
    }

    @Test
    void aClientListsReadOnlyToolsOnlyAndCanCallThem() {
        try (McpSyncClient client = connect()) {
            var tools = client.listTools().tools();
            assertThat(tools).extracting(McpSchema.Tool::name).containsExactlyInAnyOrder(
                    "current_poll", "results", "get_topic", "list_invoices", "explain_invoice", "company_talks", "company_info",
                    "join_company", "contact_company", "company_search", "weather", "talk_now", "talk_catch_up", "programme");
            assertThat(tools).filteredOn(t -> Boolean.TRUE.equals(t.annotations().openWorldHint()))
                    .extracting(McpSchema.Tool::name).containsExactly("weather");
            assertThat(text(client.callTool(new McpSchema.CallToolRequest("company_talks", Map.of()))))
                    .contains("Talking to interfaces");
            assertThat(text(client.callTool(new McpSchema.CallToolRequest("company_search", Map.of("query", "internships")))))
                    .contains("apprenticeships");
            assertThat(client.callTool(new McpSchema.CallToolRequest("company_search", Map.of("query", "salary grid"))).isError()).isTrue();
            // refused before anything is sent anywhere
            assertThat(client.callTool(new McpSchema.CallToolRequest("weather", Map.of("city", "x/../?a=1"))).isError()).isTrue();
            assertThat(tools).allMatch(t -> t.annotations().readOnlyHint());
            var invoice = client.callTool(new McpSchema.CallToolRequest("explain_invoice", Map.of("invoice_id", "2026-10")));
            assertThat(invoice.isError()).isFalse();
            assertThat(text(invoice)).contains("Data bundle 5GB");
        }
    }

    @Test
    void thereIsNoWayToVoteOrPay() {
        polls.show("v1", true);
        polls.reset("v1");
        try (McpSyncClient client = connect()) {
            for (String name : new String[] {"pay_invoice", "propose_payment", "propose_vote", "commit_vote"}) {
                Throwable refused = catchThrowable(() -> {
                    var result = client.callTool(new McpSchema.CallToolRequest(name, Map.of("option_number", 1)));
                    if (Boolean.TRUE.equals(result.isError())) throw new IllegalStateException(text(result));
                });
                assertThat(refused).as(name).isNotNull();
            }
        }
        assertThat(results.compute("v1").total()).isZero();
    }

    @Test
    void badArgumentsComeBackAsToolErrorsOrRefusals() {
        try (McpSyncClient client = connect()) {
            Throwable refused = catchThrowable(() -> {
                var result = client.callTool(new McpSchema.CallToolRequest("explain_invoice", Map.of("invoice_id", "../../etc")));
                if (Boolean.TRUE.equals(result.isError())) throw new IllegalStateException(text(result));
            });
            assertThat(refused).isNotNull();
        }
    }

    @Test
    void otherWebsitesAndOversizedRequestsAreRefused() {
        String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}";
        assertThat(post(body, "https://evil.example").getStatusCode().value()).isEqualTo(403);
        assertThat(post(body, "http://localhost:" + port).getStatusCode()).isEqualTo(HttpStatus.OK);
        String huge = body.replace("}", ",\"params\":{\"cursor\":\"" + "x".repeat(40_000) + "\"}}");
        assertThat(post(huge, null).getStatusCode().is4xxClientError()).isTrue();
    }

    private ResponseEntity<String> post(String body, String origin) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("Accept", "application/json, text/event-stream");
        if (origin != null) headers.set("Origin", origin);
        // TestRestTemplate's default client drops Origin, so the request uses the JDK client
        var request = java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://localhost:" + port + "/mcp"))
                .header("Content-Type", "application/json").header("Accept", "application/json, text/event-stream")
                .POST(java.net.http.HttpRequest.BodyPublishers.ofString(body));
        if (origin != null) request.header("Origin", origin);
        try {
            var response = java.net.http.HttpClient.newHttpClient().send(request.build(),
                    java.net.http.HttpResponse.BodyHandlers.ofString());
            return ResponseEntity.status(response.statusCode()).body(response.body());
        } catch (java.io.IOException | InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void theCompanionsOwnServerIsClosedToEveryoneElse() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("Accept", "application/json, text/event-stream");
        String list = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}";
        // the escaped spelling reaches the same address and must meet the same lock
        for (String path : new String[] {"/agent-mcp", "/agent%2Dmcp", "/workspace-mcp", "/workspace%2Dmcp"}) {
            for (String key : new String[] {null, "Bearer guess"}) {
                if (key != null) headers.set("Authorization", key);
                else headers.remove("Authorization");
                var answer = http.exchange(URI.create("http://127.0.0.1:" + port + path), HttpMethod.POST,
                        new HttpEntity<>(list, headers), String.class);
                assertThat(answer.getStatusCode().value()).as(path).isIn(401, 400, 404);
                assertThat(String.valueOf(answer.getBody())).doesNotContain("propose_vote", "add_application");
            }
        }
    }
}

