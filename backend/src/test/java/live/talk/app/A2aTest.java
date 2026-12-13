package live.talk.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import live.talk.app.agent.AgentTools;
import live.talk.app.core.Pending;
import live.talk.app.core.RuleException;
import live.talk.app.partner.PartnerEndpoint;
import live.talk.app.services.InvoiceService;
import live.talk.app.services.PartnerDesk;
import live.talk.app.services.PendingActions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/** Both ends of A2A over real HTTP: the official SDK client in our desk, the SDK server behind the partner. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.datasource.url=jdbc:sqlite:target/test-a2a.db", "app.agent.enabled=false"})
class A2aTest {
    @LocalServerPort int port;
    @Autowired PartnerDesk desk;
    @Autowired PendingActions pending;
    @Autowired PartnerEndpoint endpoint;
    @Autowired InvoiceService invoices;
    @Autowired ObjectMapper json;
    @Autowired AgentTools tools;

    private HttpResponse<String> http(HttpRequest.Builder request) throws Exception {
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest.Builder to(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
    }

    @Test
    void theAgentCardAdvertisesTheSkillAndTheInterface() throws Exception {
        var card = json.readTree(http(to("/a2a/partner/.well-known/agent-card.json")).body());
        assertThat(card.path("name").asText()).isEqualTo("Partner Billing Agent");
        assertThat(card.path("skills").get(0).path("id").asText()).isEqualTo("open-dispute");
        assertThat(card.path("capabilities").path("streaming").asBoolean()).isTrue();
        assertThat(card.path("supportedInterfaces").get(0).path("protocolBinding").asText()).isEqualTo("JSONRPC");
        assertThat(card.toString()).doesNotContain(endpoint.token());
    }

    @Test
    void aTaskPausesForAPersonAndCompletesOnTheirYes() {
        var first = desk.dispute("amina-1", "2026-10");
        assertThat(first.state()).isEqualTo("input-required");
        assertThat(first.states()).extracting(PartnerDesk.State::state).contains("input-required");
        assertThat(first.says()).contains("80 MAD");
        assertThat(first.receipt()).isNull();
        assertThat(first.wire().toString()).contains("SendStreamingMessage", "TASK_STATE_INPUT_REQUIRED")
                .doesNotContain(endpoint.token());

        var offer = pending.offer("amina-1", PartnerDesk.offerOf(first).orElseThrow());
        // another device cannot give the yes
        assertThatThrownBy(() -> pending.confirm("someone-else", offer.id())).isInstanceOf(RuleException.class);
        assertThat(pending.confirm("amina-1", offer.id())).contains("80 MAD credit");
        var second = desk.last("amina-1");
        assertThat(second.taskId()).isEqualTo(first.taskId());
        assertThat(second.state()).isEqualTo("completed");
        assertThat(second.receipt().get("outcome")).isEqualTo("accepted");
        assertThatThrownBy(() -> pending.confirm("amina-1", offer.id())).isInstanceOf(RuleException.class);
        // the partner cannot touch our invoices
        assertThat(invoices.list("amina-1").wallet()).isEqualTo(500);
    }

    @Test
    void aNoIsSentToThePartnerAndNothingIsCredited() {
        var first = desk.dispute("amina-2", "2026-10");
        var offer = pending.offer("amina-2", PartnerDesk.offerOf(first).orElseThrow());
        assertThat(pending.decline("amina-2", offer.id())).contains("without a credit");
        assertThat(desk.last("amina-2").receipt().get("outcome")).isEqualTo("declined");
    }

    @Test
    void theModelsToolCanOnlyDelegateAndThenWaitsForThePerson() {
        var turn = new AgentTools.Turn("amina-4");
        var call = ToolExecutionRequest.builder().name("ask_partner_to_dispute").arguments("{\"invoice_id\":\"2026-10\"}").build();
        assertThat(tools.execute(call, turn)).contains("input-required", "awaiting_human_confirmation");
        assertThat(turn.proposal()).isInstanceOf(Pending.PartnerReply.class);
        assertThat(desk.last("amina-4").receipt()).isNull();
        String taskId = desk.last("amina-4").taskId();
        // a second call in the same turn is refused before another task is opened
        assertThat(tools.execute(call, turn)).contains("error");
        assertThat(desk.last("amina-4").taskId()).isEqualTo(taskId);
    }

    @Test
    void anInvoiceWithoutTheChargeIsRejected() {
        var exchange = desk.dispute("amina-3", "2026-09");
        assertThat(exchange.state()).isEqualTo("rejected");
        assertThat(PartnerDesk.offerOf(exchange)).isEmpty();
        assertThatThrownBy(() -> desk.dispute("amina-3", "x\"; drop")).isInstanceOf(RuleException.class);
    }

    @Test
    void tasksNeedTheCredentialAndStaySmall() throws Exception {
        String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"SendMessage\",\"params\":{}}";
        assertThat(http(to("/a2a/partner").POST(HttpRequest.BodyPublishers.ofString(body))).statusCode()).isEqualTo(401);
        assertThat(http(to("/a2a/partner").header("Authorization", "Bearer guess")
                .POST(HttpRequest.BodyPublishers.ofString(body))).statusCode()).isEqualTo(401);
        assertThat(http(to("/a2a/partner").header("Authorization", "Bearer " + endpoint.token())
                .POST(HttpRequest.BodyPublishers.ofString("x".repeat(20_000)))).statusCode()).isEqualTo(413);
    }
}
