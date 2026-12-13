package live.talk.app;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import live.talk.app.a2ui.A2uiSchema;
import live.talk.app.a2ui.Cards;
import live.talk.app.agent.AgentTools;
import live.talk.app.agent.AskTheDeck;
import live.talk.app.agent.ScreenDirector;
import live.talk.app.services.PollService;
import live.talk.app.services.ResultsService;
import live.talk.app.services.WeatherService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.*;

/** Everything the server sends to a phone must be valid A2UI, and the cards must hang together. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.datasource.url=jdbc:sqlite:target/test-a2ui.db", "app.agent.enabled=false"})
class A2uiFlowTest {
    @Autowired TestRestTemplate http;
    @Autowired PollService polls;
    @Autowired A2uiSchema schema;
    @Autowired Cards cards;
    @Autowired ObjectMapper json;

    private String newCookie() {
        return http.getForEntity("/api/session", String.class).getHeaders().getFirst("Set-Cookie").split(";")[0];
    }

    private HttpHeaders headers(String cookie) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-AEM", "1");
        headers.set("Cookie", cookie);
        return headers;
    }

    private ResponseEntity<JsonNode> act(String cookie, String name, String surface, Map<String, ?> context) {
        var body = Map.of("version", "1.0", "action", Map.of("name", name, "surfaceId", surface,
                "sourceComponentId", "x", "timestamp", Instant.now().toString(), "context", context));
        return http.exchange("/api/a2ui/action", HttpMethod.POST, new HttpEntity<>(body, headers(cookie)), JsonNode.class);
    }

    private JsonNode one(String cookie, String name, String surface, Map<String, ?> context) {
        var response = act(cookie, name, surface, context);
        assertThat(response.getStatusCode()).as(name + " " + response.getBody()).isEqualTo(HttpStatus.OK);
        response.getBody().get("messages").forEach(this::valid);
        return response.getBody().get("messages").get(0);
    }

    private void valid(JsonNode message) {
        assertThat(schema.problemsToRenderer(message)).as(message.toString()).isEmpty();
        if (message.has("createSurface")) {
            JsonNode surface = message.get("createSurface");
            hangsTogether(surface.get("components"), surface.path("dataModel"));
        }
    }

    /** Beyond the schema: there is a root, every child exists and every bound value is in the data model. */
    private void hangsTogether(JsonNode components, JsonNode data) {
        Set<String> ids = new HashSet<>();
        components.forEach(c -> assertThat(ids.add(c.get("id").asText())).as("duplicate " + c.get("id")).isTrue());
        assertThat(ids).contains("root");
        components.forEach(c -> {
            c.path("children").forEach(child -> assertThat(ids).contains(child.asText()));
            c.properties().forEach(p -> {
                if (p.getValue().has("@path"))
                    assertThat(data.at(p.getValue().get("@path").asText()).isMissingNode())
                            .as(c.get("component") + " " + p.getValue()).isFalse();
            });
        });
    }

    private static String id(JsonNode create) {
        return create.at("/createSurface/surfaceId").asText();
    }

    private static String offerId(JsonNode create) {
        for (JsonNode c : create.at("/createSurface/components"))
            if (c.path("id").asText().equals("d_yes")) return c.at("/action/event/context/offerId").asText();
        throw new AssertionError("no confirm button in " + create);
    }

    private JsonNode state(String cookie) {
        return http.exchange("/api/state", HttpMethod.GET, new HttpEntity<>(headers(cookie)), JsonNode.class).getBody();
    }

    @Test
    void aVoteGoesFromCardToConfirmToResult() {
        String cookie = newCookie();
        polls.reset("v2"); // the test database is kept between runs
        polls.show("v2", true);
        JsonNode live = state(cookie).get("cards").get(0);
        assertThat(live.get("kind").asText()).isEqualTo("vote");
        valid(live.get("create"));
        live.get("update").forEach(this::valid);

        JsonNode confirm = one(cookie, "vote", live.get("id").asText(), Map.of("pollId", "v2", "option", 1));
        // nothing is recorded by the tap
        assertThat(state(cookie).at("/results/total").asInt()).isZero();
        JsonNode done = one(cookie, "confirm", id(confirm), Map.of("offerId", offerId(confirm)));
        assertThat(done.at("/updateDataModel/surfaceId").asText()).isEqualTo(id(confirm));
        assertThat(state(cookie).at("/results/total").asInt()).isEqualTo(1);
        // the same yes cannot count twice
        assertThat(one(cookie, "confirm", id(confirm), Map.of("offerId", offerId(confirm))).toString()).doesNotContain("recorded.");
        assertThat(state(cookie).at("/results/total").asInt()).isEqualTo(1);

        polls.show("v2", false);
        JsonNode result = state(cookie).get("cards").get(0);
        assertThat(result.get("kind").asText()).isEqualTo("result");
        valid(result.get("create"));
        result.get("update").forEach(this::valid);
        assertThat(result.at("/create/createSurface/dataModel/total").asInt()).isEqualTo(1);
        // a card from a closed question cannot be used
        polls.show("v4", true);
        assertThat(act(cookie, "vote", live.get("id").asText(), Map.of("pollId", "v2", "option", 1)).getStatusCode().value())
                .isEqualTo(422);
    }

    @Test
    void theOtherCardsAreValidA2ui() {
        String cookie = newCookie();
        polls.show("v1", true);
        for (String name : new String[] {"welcome", "about", "mcp", "results"}) one(cookie, name, "chip", Map.of());
        JsonNode invoice = one(cookie, "invoice", "chip", Map.of("invoiceId", "2026-10"));
        assertThat(invoice.toString()).contains("Pay 480 MAD");
        JsonNode pay = one(cookie, "pay", id(invoice), Map.of("invoiceId", "2026-10"));
        one(cookie, "cancel", id(pay), Map.of("offerId", offerId(pay)));
        JsonNode question = one(cookie, "question", "chip", Map.of("text", "How long did it take?"));
        assertThat(question.toString()).contains("How long did it take?");
    }

    @Test
    void theCompanionCardsAreValidA2uiAndUseOnlyHttpsLinks() {
        String cookie = newCookie();
        List<JsonNode> all = new ArrayList<>();
        for (String name : new String[] {"menu", "calendar", "company", "join", "contact"}) all.add(one(cookie, name, "chip", Map.of()));
        for (String section : new String[] {"africa", "expertise", "clients"})
            all.add(one(cookie, "company", "chip", Map.of("section", section)));
        for (String path : new String[] {"student", "junior", "experienced"})
            all.add(one(cookie, "join", "chip", Map.of("path", path)));
        for (String reason : new String[] {"jobs", "business", "follow", "speakers"})
            all.add(one(cookie, "contact", "chip", Map.of("reason", reason)));
        // the card shown when no city is set; the weather button itself would call the real provider
        JsonNode ask = cards.pickCity("city-test", true).create();
        valid(ask);
        all.add(ask);
        for (JsonNode card : all)
            for (JsonNode component : card.at("/createSurface/components"))
                if (component.has("url")) assertThat(component.get("url").asText()).startsWith("https://");
        assertThat(all.get(1).toString()).contains("TalkSlot", "2026-12-12");
        assertThat(act(cookie, "join", "chip", Map.of("path", "ceo")).getStatusCode().value()).isEqualTo(422);

        var day = new WeatherService.Day("2026-12-12", 8, 17, 10, "Clear", "☀️");
        for (WeatherService.Day eventDay : new WeatherService.Day[] {day, null}) {
            var forecast = new WeatherService.Forecast("Casablanca", "Morocco", 18, "Clear", "☀️", 8, List.of(day), eventDay, "tip");
            valid(cards.companion(new AgentTools.Widget("weather", forecast)).create());
        }
    }

    @Test
    void theDisputeCardShowsBothLegsOfTheA2aTask() {
        for (String answer : new String[] {"confirm", "decline"}) {
            String cookie = newCookie();
            JsonNode dispute = one(cookie, "dispute", "chip", Map.of("invoiceId", "2026-10"));
            assertThat(dispute.toString()).contains("Partner Billing Agent", "input-required", "AgentCard");
            var response = act(cookie, answer, id(dispute), Map.of("offerId", offerId(dispute)));
            JsonNode messages = response.getBody().get("messages");
            messages.forEach(this::valid);
            assertThat(messages.toString()).contains("completed", "Receipt", answer.equals("confirm") ? "accepted" : "declined");
            hangsTogether(find(messages, "updateComponents").get("components"), find(messages, "updateDataModel").get("value"));
        }
        JsonNode rejected = one(newCookie(), "dispute", "chip", Map.of("invoiceId", "2026-09"));
        assertThat(rejected.toString()).contains("rejected").doesNotContain("d_yes");
    }

    private static JsonNode find(JsonNode messages, String kind) {
        for (JsonNode m : messages) if (m.has(kind)) return m.get(kind);
        throw new AssertionError(kind);
    }

    @Test
    void anythingThatIsNotAKnownActionIsRefused() {
        String cookie = newCookie();
        assertThat(act(cookie, "commit_vote", "chip", Map.of()).getStatusCode().value()).isEqualTo(422);
        var notAnAction = http.exchange("/api/a2ui/action", HttpMethod.POST,
                new HttpEntity<>(Map.of("version", "1.0", "error", Map.of()), headers(cookie)), JsonNode.class);
        assertThat(notAnAction.getStatusCode().value()).isEqualTo(422);
    }

    @Test
    void aiDesignsBecomeA2uiWithTheServicesNumbers() throws Exception {
        var lines = List.of(new ResultsService.Line("A", 3, 75), new ResultsService.Line("B", 1, 25));
        var results = new ResultsService.Results("v1", "Opening vote", "Which?", 4, lines, "");
        var design = json.readTree("""
                {"mood":"split","components":[{"type":"Headline","text":"h"},{"type":"Insight","text":"i"},
                 {"type":"Chart","style":"donut","highlight":1},{"type":"Spotlight","option":2,"text":"s"},
                 {"type":"Versus","first":1,"second":2,"text":"v"},{"type":"Provocation","text":"p"}]}""");
        var ready = new ScreenDirector.Screen("v1", "ready", "ai", design, 2100L);
        var surface = cards.result("result-test", results, ready);
        valid(surface.create());
        surface.update().forEach(this::valid);
        assertThat(surface.create().at("/createSurface/dataModel/results/0/percent").asInt()).isEqualTo(75);

        var recapDesign = json.readTree("{\"headline\":\"h\",\"closing\":\"c\",\"lines\":[{\"vote\":1,\"text\":\"t\"}]}");
        var recap = cards.recap("recap-test", new ScreenDirector.Recap(List.of(results),
                new ScreenDirector.Screen("recap", "ready", "ai", recapDesign, 900L)));
        valid(recap.create());
        assertThat(recap.create().toString()).contains("RecapLine", "75%");
    }

    @Test
    void theModelsScreenIsExpandedIntoValidA2ui() throws Exception {
        polls.show("v4", true);
        var screen = json.readTree("""
                {"components":[{"id":"my-top","component":"Column","children":["t","v","r","i","b"]},
                 {"id":"t","component":"Text","text":"Here"},{"id":"v","component":"VoteChoices"},
                 {"id":"r","component":"ResultsChart"},{"id":"i","component":"InvoiceView","invoiceId":"2026-10"},
                 {"id":"b","component":"Button","label":"More","action":{"event":{"name":"ask","context":{"text":"More"}}}}]}""");
        var surface = cards.agentScreen("agent-test", "amina-9", screen);
        valid(surface.create());
        assertThat(surface.create().toString()).contains("VoteOption", "ResultChart", "\"Invoice\"");
    }

    @Test
    void theBigScreenHasItsOwnCatalog() throws Exception {
        var lines = List.of(new ResultsService.Line("A", 3, 75), new ResultsService.Line("B", 1, 25));
        var results = new ResultsService.Results("v1", "Opening vote", "Which?", 4, lines, "");
        var design = json.readTree("{\"mood\":\"split\",\"components\":[{\"type\":\"Headline\",\"text\":\"h\"},"
                + "{\"type\":\"Chart\",\"style\":\"podium\"},{\"type\":\"Versus\",\"first\":1,\"second\":2,\"text\":\"v\"}]}");
        var result = cards.stageResult("stage-result-test", results, new ScreenDirector.Screen("v1", "ready", "ai", design, 900L));
        onStage(result.create());
        result.update().forEach(m -> assertThat(schema.problemsToStage(m)).isEmpty());

        // the count of an open vote and the recap slide come from the same catalog
        var tally = cards.stageTally("stage-tally-test", results, null);
        onStage(tally.create());
        tally.update().forEach(m -> assertThat(schema.problemsToStage(m)).isEmpty());
        assertThat(tally.create().toString()).contains("TallyBoard", "LiveCount", "\"percent\":75");
        var recap = cards.stageRecap("stage-recap", new ScreenDirector.Recap(List.of(results), null));
        onStage(recap.create());
        recap.update().forEach(m -> assertThat(schema.problemsToStage(m)).isEmpty());
        assertThat(recap.create().toString()).contains("RecapBoard", "RecapLine", "\"percent\":75");

        // the phone's live bar, before the talk and during it
        var points = List.of("one", "two");
        for (var vote : new live.talk.app.services.TalkService.VoteInfo[] {null,
                new live.talk.app.services.TalkService.VoteInfo("v1", "open", "Which?", null, null),
                new live.talk.app.services.TalkService.VoteInfo("v1", "coming", null, null, null),
                new live.talk.app.services.TalkService.VoteInfo("v1", "closed", "Which?", 4,
                        List.of(new live.talk.app.services.TalkService.VoteLine("A", 100)))}) {
            var bar = cards.nowBar(new live.talk.app.services.TalkService.Now("live",
                    new live.talk.app.services.TalkService.Slide(2, 9, "slide", "Chapter", "Title", points, false,
                            "Takeaway", List.of(), vote)));
            valid(bar.create());
            bar.update().forEach(this::valid);
        }
        valid(cards.nowBar(new live.talk.app.services.TalkService.Now("waiting", null)).create());

        var draft = new AskTheDeck.Draft("abc12345", 1, "Where do limits live?", "ready", true, "In the service", "steps",
                List.of(new AskTheDeck.Line("MCP", "Limits live in the service, not in the prompt")), "And yours?", results, 800L);
        var slide = cards.askedSlide(draft).create();
        onStage(slide);
        assertThat(slide.toString()).contains("Limits live in the service, not in the prompt", "\"Quote\"", "\"Points\"");
        onStage(cards.askedSlide(new AskTheDeck.Draft("abc12346", 1, "Who will win?", "ready", false, "Not covered", "cards",
                List.of(), null, null, 1L)).create());

        // neither catalog accepts the other's components
        assertThat(schema.problemsToRenderer(slide)).isNotEmpty();
        var button = new live.talk.app.a2ui.Surface("s", live.talk.app.a2ui.Surface.STAGE_CATALOG);
        button.button("root", "Tap", true, "vote", live.talk.app.a2ui.Surface.context());
        assertThat(schema.problemsToStage(button.create())).isNotEmpty();
    }

    private void onStage(JsonNode message) {
        assertThat(schema.problemsToStage(message)).as(message.toString()).isEmpty();
        hangsTogether(message.at("/createSurface/components"), message.at("/createSurface/dataModel"));
    }

    @Test
    void aDraftIsPrivateAndNeedsTheSpeakerKey() {
        String cookie = newCookie();
        for (String path : new String[] {"/api/speaker/slide", "/api/speaker/slide/show", "/api/speaker/slide/hide"}) {
            var response = http.exchange(path, HttpMethod.POST,
                    new HttpEntity<>(Map.of("questionId", 1, "draftId", "x"), headers(cookie)), String.class);
            assertThat(response.getStatusCode().value()).as(path).isEqualTo(403);
        }
        assertThat(http.exchange("/api/speaker/slide", HttpMethod.GET, new HttpEntity<>(headers(cookie)), String.class)
                .getStatusCode().value()).isEqualTo(403);
        assertThat(state(cookie).toString()).doesNotContain("A question from the room");
    }

    @Test
    void nobodyCanVoteUntilTheVoteIsOpen() {
        String cookie = newCookie();
        polls.reset("v4"); // a new round, never opened
        polls.show("v4", false); // on the big screen, not open yet
        assertThat(state(cookie).get("cards").toString()).doesNotContain("VoteOption");
        assertThat(state(cookie).at("/state/opened").asBoolean()).isFalse();
        // before the vote opens, Live results is a card that says so, with no figures on it
        var early = act(cookie, "results", "chip", Map.of());
        assertThat(early.getStatusCode().value()).isEqualTo(200);
        assertThat(early.getBody().toString()).contains("Live results").doesNotContain("ResultChart");
        var tap = act(cookie, "vote", "chip", Map.of("pollId", "v4", "option", 1));
        assertThat(tap.getStatusCode().value()).isEqualTo(422);
        assertThat(tap.getBody().path("error").asText()).isEqualTo("No vote is open right now.");
        assertThat(http.exchange("/api/propose/vote", HttpMethod.POST,
                new HttpEntity<>(Map.of("option", 1), headers(cookie)), String.class).getStatusCode().value()).isEqualTo(422);

        // a vote left open in the database does not survive a restart
        polls.show("v4", true);
        assertThat(state(cookie).get("cards").toString()).contains("VoteOption");
        polls.closeLeftOpen();
        assertThat(polls.state().open()).isFalse();
        assertThat(state(cookie).get("cards").toString()).doesNotContain("VoteOption");
    }
}
