package live.talk.app.agent;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import live.talk.app.core.AppProps;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/** Runs a two-step tool turn against a fake Anthropic API on localhost. No key, no network, no cost. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {"spring.datasource.url=jdbc:sqlite:target/test-anthropic.db"})
class AnthropicRequestTest {
    @Autowired AgentTools tools;
    @Autowired AppProps props;
    @Autowired ObjectMapper json;

    private static String event(String name, String data) {
        return "event: " + name + "\ndata: " + data + "\n\n";
    }

    private static String message(String stopReason, String... blocks) {
        return event("message_start", "{\"type\":\"message_start\",\"message\":{\"id\":\"m\",\"type\":\"message\",\"role\":\"assistant\",\"model\":\"claude-opus-5-5\",\"content\":[],\"usage\":{\"input_tokens\":1,\"output_tokens\":1}}}")
                + String.join("", blocks)
                + event("message_delta", "{\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"" + stopReason + "\"},\"usage\":{\"output_tokens\":5}}")
                + event("message_stop", "{\"type\":\"message_stop\"}");
    }

    private static String block(int index, String start, String... deltas) {
        StringBuilder out = new StringBuilder(event("content_block_start",
                "{\"type\":\"content_block_start\",\"index\":" + index + ",\"content_block\":" + start + "}"));
        for (String delta : deltas)
            out.append(event("content_block_delta", "{\"type\":\"content_block_delta\",\"index\":" + index + ",\"delta\":" + delta + "}"));
        return out.append(event("content_block_stop", "{\"type\":\"content_block_stop\",\"index\":" + index + "}")).toString();
    }

    @Test
    void toolTurnSendsTheExpectedRequestAndReplaysThinking() throws IOException {
        List<JsonNode> requests = new ArrayList<>();
        List<String> betas = new ArrayList<>();
        String toolTurn = message("tool_use",
                block(0, "{\"type\":\"thinking\",\"thinking\":\"\",\"signature\":\"\"}", "{\"type\":\"signature_delta\",\"signature\":\"sig-123\"}"),
                block(1, "{\"type\":\"tool_use\",\"id\":\"t1\",\"name\":\"get_topic\",\"input\":{}}",
                        "{\"type\":\"input_json_delta\",\"partial_json\":\"{\\\"topic\\\":\\\"a2ui\\\"}\"}"));
        String answer = message("end_turn",
                block(0, "{\"type\":\"text\",\"text\":\"\"}", "{\"type\":\"text_delta\",\"text\":\"Screens as data.\"}"));
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.add(json.readTree(exchange.getRequestBody()));
            betas.add(exchange.getRequestHeaders().getFirst("anthropic-beta"));
            byte[] body = (requests.size() == 1 ? toolTurn : answer).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            var config = new AppProps.Agent(true, "anthropic", props.agent().ollama(), new AppProps.Anthropic("test-key",
                    "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/", "claude-opus-5-5", "low", true), props.agent().litellm(), props.agent().google(), 1, 1, 10, 100);
            var service = new AgentService(new AppProps(props.secret(), props.speakerKey(), false, false, props.rate(), config),
                    tools, Models.create(config));
            assertThat(service.reply("s", "Explain A2UI", new AgentTools.Turn("s"), t -> {}, () -> {})).isEqualTo("Screens as data.");
        } finally {
            server.stop(0);
        }
        assertThat(requests).hasSize(2);
        JsonNode first = requests.get(0);
        assertThat(first.path("model").asText()).isEqualTo("claude-opus-5-5");
        assertThat(first.at("/output_config/effort").asText()).isEqualTo("low");
        assertThat(first.path("fallbacks").asText()).isEqualTo("default");
        assertThat(betas.get(0)).isEqualTo("server-side-fallback-2026-07-01");
        assertThat(first.has("temperature")).isFalse();
        assertThat(first.has("thinking")).isFalse();
        assertThat(first.has("tool_choice") && !first.at("/tool_choice/type").asText().equals("auto")).isFalse();
        assertThat(first.path("tools")).hasSize(34);
        assertThat(first.toString()).contains("cache_control");
        JsonNode replayed = requests.get(1).at("/messages/1/content");
        assertThat(replayed.get(0).path("type").asText()).isEqualTo("thinking");
        assertThat(replayed.get(0).path("signature").asText()).isEqualTo("sig-123");
        assertThat(requests.get(1).at("/messages/2/content/0/type").asText()).isEqualTo("tool_result");
    }
}
