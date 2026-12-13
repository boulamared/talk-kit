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

/** A two-step tool turn against a fake OpenAI-compatible gateway on localhost. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {"spring.datasource.url=jdbc:sqlite:target/test-litellm.db"})
class LiteLlmRequestTest {
    @Autowired AgentTools tools;
    @Autowired AppProps props;
    @Autowired ObjectMapper json;

    private static String chunk(String delta, String finish) {
        return "data: {\"id\":\"c\",\"object\":\"chat.completion.chunk\",\"model\":\"m\",\"choices\":[{\"index\":0,\"delta\":"
                + delta + ",\"finish_reason\":" + finish + "}]}\n\n";
    }

    @Test
    void toolTurnGoesThroughTheGateway() throws IOException {
        List<JsonNode> requests = new ArrayList<>();
        List<String> paths = new ArrayList<>();
        String toolTurn = chunk("{\"role\":\"assistant\",\"tool_calls\":[{\"index\":0,\"id\":\"t1\",\"type\":\"function\",\"function\":{\"name\":\"get_topic\",\"arguments\":\"{\\\"topic\\\":\\\"a2ui\\\"}\"}}]}", "null")
                + chunk("{}", "\"tool_calls\"") + "data: [DONE]\n\n";
        String answer = chunk("{\"role\":\"assistant\",\"content\":\"Screens as data.\"}", "null")
                + chunk("{}", "\"stop\"") + "data: [DONE]\n\n";
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.add(json.readTree(exchange.getRequestBody()));
            paths.add(exchange.getRequestURI().getPath());
            byte[] body = (requests.size() == 1 ? toolTurn : answer).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            var a = props.agent();
            var gateway = new AppProps.LiteLlm("http://127.0.0.1:" + server.getAddress().getPort() + "/v1", "test-key", "some-model");
            var config = new AppProps.Agent(true, "litellm", a.ollama(), a.anthropic(), gateway, a.google(), 1, 1, 10, 100);
            var service = new AgentService(new AppProps(props.secret(), props.speakerKey(), false, false, props.rate(), config),
                    tools, Models.create(config));
            assertThat(service.reply("s", "Explain A2UI", new AgentTools.Turn("s"), t -> {}, () -> {})).isEqualTo("Screens as data.");
        } finally {
            server.stop(0);
        }
        assertThat(paths).containsExactly("/v1/chat/completions", "/v1/chat/completions");
        assertThat(requests.get(0).path("model").asText()).isEqualTo("some-model");
        assertThat(requests.get(0).path("tools")).hasSize(34);
        assertThat(requests.get(0).has("temperature")).isFalse();
        assertThat(requests.get(1).at("/messages/3/role").asText()).isEqualTo("tool");
    }
}
