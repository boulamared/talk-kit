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

/** A two-step tool turn against a fake Gemini API on localhost: the thought signature must go back. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {"spring.datasource.url=jdbc:sqlite:target/test-google.db"})
class GoogleRequestTest {
    @Autowired AgentTools tools;
    @Autowired AppProps props;
    @Autowired ObjectMapper json;

    @Test
    void toolTurnGoesToGeminiWithItsThoughtSignature() throws IOException {
        List<JsonNode> requests = new ArrayList<>();
        List<String> paths = new ArrayList<>();
        List<String> keys = new ArrayList<>();
        String toolTurn = "data: {\"candidates\":[{\"content\":{\"role\":\"model\",\"parts\":[{\"functionCall\":{\"name\":\"get_topic\","
                + "\"args\":{\"topic\":\"a2ui\"}},\"thoughtSignature\":\"c2lnLTE=\"}]},\"finishReason\":\"STOP\"}],"
                + "\"usageMetadata\":{\"promptTokenCount\":10,\"candidatesTokenCount\":5,\"totalTokenCount\":15}}\n\n";
        String answer = "data: {\"candidates\":[{\"content\":{\"role\":\"model\",\"parts\":[{\"text\":\"Screens as data.\"}]},"
                + "\"finishReason\":\"STOP\"}],\"usageMetadata\":{\"promptTokenCount\":20,\"candidatesTokenCount\":4,\"totalTokenCount\":24}}\n\n";
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.add(json.readTree(exchange.getRequestBody()));
            paths.add(exchange.getRequestURI().getPath());
            keys.add(exchange.getRequestHeaders().getFirst("x-goog-api-key"));
            byte[] body = (requests.size() == 1 ? toolTurn : answer).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            var a = props.agent();
            var google = new AppProps.Google("test-key", "http://127.0.0.1:" + server.getAddress().getPort() + "/v1beta", "gemini-test", "low");
            var config = new AppProps.Agent(true, "google", a.ollama(), a.anthropic(), a.litellm(), google, 1, 1, 10, 100);
            var service = new AgentService(new AppProps(props.secret(), props.speakerKey(), false, false, props.rate(), config),
                    tools, Models.create(config));
            assertThat(service.reply("s", "Explain A2UI", new AgentTools.Turn("s"), t -> {}, () -> {})).isEqualTo("Screens as data.");
        } finally {
            server.stop(0);
        }
        assertThat(paths).containsOnly("/v1beta/models/gemini-test:streamGenerateContent").hasSize(2);
        assertThat(keys).containsOnly("test-key");
        assertThat(requests.get(0).at("/tools/0/functionDeclarations").size()).isEqualTo(34);
        assertThat(requests.get(0).at("/generationConfig/thinkingConfig/thinkingLevel").asText()).isEqualToIgnoringCase("low");
        assertThat(requests.get(1).toString()).contains("c2lnLTE=").contains("functionResponse");
        assertThat(config().toString()).doesNotContain("test-key");
    }

    private static AppProps.Google config() {
        return new AppProps.Google("test-key", null, "gemini-test", "low");
    }
}
