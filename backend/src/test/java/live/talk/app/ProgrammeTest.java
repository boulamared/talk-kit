package live.talk.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import live.talk.app.a2ui.A2uiSchema;
import live.talk.app.a2ui.Cards;
import live.talk.app.agent.AgentTools;
import live.talk.app.core.RuleException;
import live.talk.app.programme.ProgrammeService;
import live.talk.app.programme.SheetSync;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The programme, the reservation rules, the open stand endpoint, and the ops sheet. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:sqlite:target/test-programme.db", "app.agent.enabled=false",
        "app.event-lock=true", "app.speaker-key=test-speaker", "app.programme.seats.cooking=2"})
class ProgrammeTest {
    @Autowired ProgrammeService programme;
    @Autowired JdbcClient db;
    @Autowired Cards cards;
    @Autowired A2uiSchema schema;
    @Autowired ObjectMapper json;
    @Autowired AgentTools tools;
    @LocalServerPort int port;

    @Autowired live.talk.app.programme.SheetOutbox outbox;
    @Autowired live.talk.app.programme.AppsScript script;
    @Autowired SheetSync sync;

    @BeforeEach
    void empty() {
        db.sql("DELETE FROM reservation").update();
        db.sql("DELETE FROM sheet_outbox").update();
    }

    private ProgrammeService.Row reserve(String session, String email) {
        return programme.reserve(session, "Amina Test", email, "Acme", true, "landing");
    }

    @Test
    void theProgrammeHasTheDayAndEverythingButTheEasyTalkTakesReservations() {
        var day = programme.programme();
        assertThat(day.sessions()).extracting(s -> s.session().id())
                .containsExactly("fashion", "mindset", "cooking", "easy-talk", "agents-demo", "quiz");
        assertThat(programme.bookableIds()).containsExactly("fashion", "mindset", "cooking", "agents-demo", "quiz");
        assertThat(programme.bookable("fashion").seats()).isEqualTo(8);
        assertThat(programme.bookable("quiz").seats()).isEqualTo(50);
        assertThat(day.sessions()).filteredOn(s -> !s.session().bookable()).allMatch(s -> s.seatsLeft() == null);
        assertThatThrownBy(() -> reserve("easy-talk", "a@b.ma")).hasMessageContaining("free access");
    }

    @Test
    void theRulesAreCheckedInCode() {
        assertThatThrownBy(() -> programme.reserve("fashion", "A", "a@b.ma", "X", true, "chat")).hasMessageContaining("full name");
        assertThatThrownBy(() -> programme.reserve("fashion", "Amina", "not-an-email", "X", true, "chat")).hasMessageContaining("e-mail");
        assertThatThrownBy(() -> programme.reserve("fashion", "Amina", "a@b.ma", " ", true, "chat")).hasMessageContaining("company");
        assertThatThrownBy(() -> programme.reserve("fashion", "Amina", "a@b.ma", "X", false, "chat")).hasMessageContaining("consent");

        reserve("fashion", "Amina@B.ma");
        assertThatThrownBy(() -> reserve("fashion", "amina@b.ma")).hasMessageContaining("already has a place");
        // cooking (11:30-12:10) runs during fashion (10:30-12:10)
        assertThatThrownBy(() -> reserve("cooking", "amina@b.ma")).hasMessageContaining("Workshop: design with AI at the same time");

        reserve("cooking", "one@b.ma");
        reserve("cooking", "two@b.ma");
        assertThatThrownBy(() -> reserve("cooking", "three@b.ma")).isInstanceOf(RuleException.class).hasMessageContaining("full");
        assertThat(programme.bookable("cooking").seatsLeft()).isZero();
        assertThat(programme.counts()).extracting(ProgrammeService.Count::reserved).containsExactly(1, 0, 2, 0, 0);
    }

    private HttpResponse<String> post(String path, String body) throws IOException, InterruptedException {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json").header("X-AEM", "1")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void theStandPageWorksWithoutTheEventCodeAndNothingElseDoes() throws Exception {
        var client = HttpClient.newHttpClient();
        var get = client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/programme")).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(get.statusCode()).isEqualTo(200);
        assertThat(get.body()).contains("Workshop: ship in small steps").doesNotContain("@");

        var booked = post("/api/programme/reserve", "{\"sessionId\":\"fashion\",\"name\":\"Amina Test\",\"email\":\"amina@b.ma\","
                + "\"company\":\"Acme\",\"consent\":true,\"source\":\"landing\"}");
        assertThat(booked.statusCode()).isEqualTo(200);
        JsonNode reply = json.readTree(booked.body());
        assertThat(reply.path("id").asText()).startsWith("R-");
        assertThat(booked.body()).doesNotContain("amina@b.ma", "Amina Test");
        assertThat(db.sql("SELECT source FROM reservation").query(String.class).single()).isEqualTo("landing");

        assertThat(post("/api/programme/reserve", "{\"sessionId\":\"fashion\",\"name\":\"B\",\"email\":\"x\",\"company\":\"\",\"consent\":true}")
                .statusCode()).isEqualTo(422);
        // the rest of the app stays shut to anyone without the event code
        assertThat(post("/api/chat", "{\"message\":\"hi\"}").statusCode()).isEqualTo(403);
    }

    @Test
    void theCardsPassTheA2uiSchemaAndTheAgentNeverSeesWhoReserved() {
        reserve("fashion", "amina@b.ma");
        assertThat(schema.problemsToRenderer(cards.programme("p", programme.programme()).create())).isEmpty();
        assertThat(schema.problemsToRenderer(cards.reserveForm("r", programme.bookable("fashion")).create())).isEmpty();
        assertThat(cards.programme("p", programme.programme()).create().toString()).doesNotContain("amina@b.ma");

        var turn = new AgentTools.Turn("x");
        String shown = tools.execute(dev.langchain4j.agent.tool.ToolExecutionRequest.builder().id("1").name("show_programme").arguments("{}").build(), turn);
        assertThat(shown).contains("Workshop: design with AI").doesNotContain("amina@b.ma", "Amina");
        String form = tools.execute(dev.langchain4j.agent.tool.ToolExecutionRequest.builder().id("2").name("reserve_workshop")
                .arguments("{\"session_id\":\"cooking\"}").build(), turn);
        assertThat(form).contains("questions_started");
        assertThat(turn.widgets()).extracting(AgentTools.Widget::kind).containsExactly("reserve");
        var screen = cards.agentScreen("a", "x", json.valueToTree(java.util.Map.of("components", List.of(
                java.util.Map.of("id", "root", "component", "ProgrammeCard")))), turn.fetched()).create();
        assertThat(schema.problemsToRenderer(screen)).isEmpty();

        // a screen with only a heading still shows the programme the tool fetched
        var bare = cards.agentScreen("b", "x", json.valueToTree(java.util.Map.of("components", List.of(
                java.util.Map.of("id", "root", "component", "Heading", "text", "Programme Workshops")))), turn.fetched()).create();
        assertThat(schema.problemsToRenderer(bare)).isEmpty();
        assertThat(bare.toString()).contains("Programme Workshops", "Workshop: design with AI");
    }

    @Test
    void everyPhoneButtonGetsAnIconFromWhatItDoes() {
        var menu = cards.menu("m").create().toString();
        assertThat(menu).contains("\"icon\":\"calendar\"", "\"icon\":\"pin\"");
        var welcome = cards.welcome("w", true).create();
        assertThat(schema.problemsToRenderer(welcome)).isEmpty();
        for (JsonNode c : welcome.path("createSurface").path("components"))
            if (c.path("component").asText().equals("Button")) {
                assertThat(c.has("icon")).as(c.toString()).isTrue();
                assertThat(c.path("label").asText()).doesNotStartWith("⏪").doesNotStartWith("✨").doesNotStartWith("📍");
            }
    }

    static HttpServer sheet;
    static final List<JsonNode> rows = new CopyOnWriteArrayList<>();
    static final AtomicBoolean up = new AtomicBoolean(true);

    @AfterAll
    static void stop() {
        if (sheet != null) sheet.stop(0);
    }

    @Test
    void reservationsReachTheSheetAndWaitWhenItIsDown() throws Exception {
        sheet = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        sheet.createContext("/exec", exchange -> {
            JsonNode body = json.readTree(exchange.getRequestBody());
            byte[] answer = (up.get() && body.path("secret").asText().equals("s3cret") ? "{\"ok\":true}" : "{\"ok\":false}")
                    .getBytes(StandardCharsets.UTF_8);
            if (up.get()) rows.add(body);
            exchange.sendResponseHeaders(up.get() ? 200 : 500, answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
        });
        sheet.start();
        // a local stand-in for the Apps Script (the real setting only takes https addresses), reached the real way:
        // the queue calls the Acme Workspace MCP tools, which call the script
        var url = live.talk.app.programme.AppsScript.class.getDeclaredField("url");
        var secret = live.talk.app.programme.AppsScript.class.getDeclaredField("secret");
        url.setAccessible(true);
        secret.setAccessible(true);
        url.set(script, "http://127.0.0.1:" + sheet.getAddress().getPort() + "/exec");
        secret.set(script, "s3cret");
        try {
            sheetRoundTrip();
        } finally {
            url.set(script, "");
            secret.set(script, "");
        }
        assertThatThrownBy(() -> new live.talk.app.programme.AppsScript(json, "http://sheet.example", "x")).isInstanceOf(IllegalStateException.class);
    }

    private void sheetRoundTrip() {
        assertThat(sync.channel()).isEqualTo("Acme Workspace MCP");

        up.set(false);
        reserve("fashion", "amina@b.ma");
        sync.flush();
        assertThat(programme.waiting()).isEqualTo(1);

        up.set(true);
        sync.flush();
        assertThat(programme.waiting()).isZero();
        assertThat(rows).singleElement().satisfies(row -> {
            assertThat(row.path("email").asText()).isEqualTo("amina@b.ma");
            assertThat(row.path("title").asText()).startsWith("Workshop: design with AI");
            assertThat(row.path("source").asText()).isEqualTo("landing");
        });

        // a meeting request goes in the Sheet's contact format, then leaves nothing personal behind here
        rows.clear();
        up.set(false);
        String id = outbox.contact("phone-1", "Amina Test", "Amina@B.ma", "Acme", "jobs", "Talking about\nagents", true);
        sync.flush();
        assertThat(outbox.waiting()).isEqualTo(1);
        up.set(true);
        sync.flush();
        assertThat(outbox.waiting()).isZero();
        assertThat(rows).singleElement().satisfies(row -> {
            assertThat(row.path("type").asText()).isEqualTo("contact");
            assertThat(row.path("id").asText()).isEqualTo(id);
            assertThat(row.path("secret").asText()).isEqualTo("s3cret");
            assertThat(row.path("email").asText()).isEqualTo("amina@b.ma");
            assertThat(row.path("topic").asText()).startsWith("Carrière");
            assertThat(row.path("message").asText()).isEqualTo("Talking about\nagents");
        });
        assertThat(db.sql("SELECT body FROM sheet_outbox").query(String.class).single()).isEmpty();
        // the largest CV the phone takes (5 MB) fits through the MCP call, in the script's resume format
        rows.clear();
        byte[] cv = new byte[live.talk.app.services.CvStaging.MAX_BYTES];
        java.util.Arrays.fill(cv, (byte) 'x');
        db.sql("INSERT INTO sheet_outbox (id, kind, session_id, body, at) VALUES (?,?,?,?,?)").params("CV-APP-BIGFILE1", "resume", "phone-2",
                "{\"type\":\"resume\",\"id\":\"CV-APP-BIGFILE1\",\"name\":\"Amina Test\",\"email\":\"a@b.ma\",\"phone\":\"\","
                        + "\"profile\":\"junior\",\"experience\":\"\",\"linkedin\":\"\",\"mimeType\":\"application/pdf\",\"base64\":\""
                        + java.util.Base64.getEncoder().encodeToString(cv) + "\"}", System.currentTimeMillis()).update();
        sync.flush();
        assertThat(rows).singleElement().satisfies(row -> {
            assertThat(row.path("type").asText()).isEqualTo("resume");
            assertThat(java.util.Base64.getDecoder().decode(row.path("base64").asText())).hasSize(cv.length);
        });
        assertThat(outbox.waiting()).isZero();
        // the calls went over MCP, and the trace says which tool, never who
        assertThat(db.sql("SELECT svc || ' ' || tool FROM event WHERE svc LIKE 'Acme Workspace%'").query(String.class).list())
                .contains("Acme Workspace (MCP) add_reservation", "Acme Workspace (MCP) add_meeting_request",
                        "Acme Workspace (MCP) add_application");
    }

    @Test
    void aMeetingRequestIsCheckedInCodeAndLimitedPerPhone() throws Exception {
        assertThatThrownBy(() -> outbox.contact("p", "A", "a@b.ma", "X", "business", "Hi there", true)).hasMessageContaining("full name");
        assertThatThrownBy(() -> outbox.contact("p", "Amina", "nope", "X", "business", "Hi there", true)).hasMessageContaining("e-mail");
        assertThatThrownBy(() -> outbox.contact("p", "Amina", "a@b.ma", " ", "business", "Hi there", true)).hasMessageContaining("company");
        assertThatThrownBy(() -> outbox.contact("p", "Amina", "a@b.ma", "X", "business", " ", true)).hasMessageContaining("talk about");
        assertThatThrownBy(() -> outbox.contact("p", "Amina", "a@b.ma", "X", "spam", "Hi there", true)).hasMessageContaining("topic");
        assertThatThrownBy(() -> outbox.contact("p", "Amina", "a@b.ma", "X", "business", "Hi there", false)).hasMessageContaining("consent");
        for (int i = 0; i < live.talk.app.programme.SheetOutbox.PER_PERSON; i++)
            outbox.contact("p", "Amina", "a@b.ma", "X", "business", "Hi there", true);
        assertThatThrownBy(() -> outbox.contact("p", "Amina", "a@b.ma", "X", "business", "Hi there", true)).hasMessageContaining("already sent");
        // the endpoint is for people in the room: without the event code it is shut like the chat
        assertThat(post("/api/programme/contact", "{\"name\":\"Amina\",\"email\":\"a@b.ma\",\"company\":\"X\",\"topic\":\"business\","
                + "\"message\":\"Hi\",\"consent\":true}").statusCode()).isEqualTo(403);
    }

    @Test
    void theAgentStartsAMeetingRequestButNeverSeesItsDetails() {
        var turn = new AgentTools.Turn("x");
        String said = tools.execute(dev.langchain4j.agent.tool.ToolExecutionRequest.builder().id("1").name("request_meeting")
                .arguments("{\"topic\":\"partnership\"}").build(), turn);
        assertThat(said).contains("questions_started", "never ask");
        assertThat(turn.widgets()).extracting(AgentTools.Widget::kind).containsExactly("meeting");
        assertThat(schema.problemsToRenderer(cards.meetingForm("m", "partnership").create())).isEmpty();
        assertThat(cards.meetingForm("m", "anything").create().toString()).contains("\"topic\":\"other\"");
    }
}
