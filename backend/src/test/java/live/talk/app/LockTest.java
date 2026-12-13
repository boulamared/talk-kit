package live.talk.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import live.talk.app.services.DoorService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.datasource.url=jdbc:sqlite:target/test-lock.db", "app.agent.enabled=false",
                "app.speaker-key=test-speaker-key", "app.event-lock=true"})
class LockTest {
    private static final String KEY = "test-speaker-key";

    @Autowired TestRestTemplate http;
    @Autowired DoorService doors;
    @LocalServerPort int port;

    @BeforeEach
    void closed() {
        doors.setOpen(false);
    }

    private ResponseEntity<String> get(String url, String cookie) {
        HttpHeaders headers = new HttpHeaders();
        if (cookie != null) headers.set("Cookie", cookie);
        return http.exchange(url, HttpMethod.GET, new HttpEntity<>(headers), String.class);
    }

    private ResponseEntity<String> post(String url, String cookie, Object body, Map<String, String> more) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-AEM", "1");
        if (cookie != null) headers.set("Cookie", cookie);
        more.forEach(headers::set);
        return http.exchange(url, HttpMethod.POST, new HttpEntity<>(body, headers), String.class);
    }

    private static String cookie(ResponseEntity<?> response) {
        return response.getHeaders().getOrEmpty("Set-Cookie").stream().map(c -> c.split(";")[0])
                .collect(Collectors.joining("; "));
    }

    private ResponseEntity<String> enter(String code) {
        return post("/api/access", null, Map.of("code", code), Map.of());
    }

    private int mcp(String cookie, Map<String, String> more) {
        var headers = new java.util.HashMap<>(more);
        headers.put("Accept", "application/json, text/event-stream");
        return post("/mcp", cookie, Map.of("jsonrpc", "2.0", "id", 1, "method", "tools/list"), headers)
                .getStatusCode().value();
    }

    @Test
    void theSlidesOpenAndCloseWithTheDoorsOnlyForTheSpeakersBrowser() {
        // the speaker unlocks the console once with the key: that browser keeps the speaker's pass
        String stage = cookie(post("/api/access", null, Map.of("speakerKey", KEY), Map.of()));
        String speaker = stage + "; " + cookie(get("/api/session", stage));
        assertThat(get("/api/speaker/slides", speaker).getStatusCode().value()).as("doors closed").isEqualTo(403);
        doors.setOpen(true);
        assertThat(get("/api/speaker/slides", speaker).getStatusCode().value()).as("doors open").isEqualTo(200);
        assertThat(post("/api/speaker/deck", speaker, Map.of("slide", 0, "step", 0, "view", "slide", "by", "t"), Map.of())
                .getStatusCode().value()).isEqualTo(200);

        // a phone that got in with the room's code never gets the slides
        String phone = cookie(enter(doors.door().code()));
        phone = phone + "; " + cookie(get("/api/session", phone));
        assertThat(get("/api/speaker/slides", phone).getStatusCode().value()).isEqualTo(403);

        doors.setOpen(false);
        assertThat(get("/api/speaker/slides", speaker).getStatusCode().value()).as("doors closed again").isEqualTo(403);
    }

    @Test
    void theSpeakersBrowserOpensTheVotesByTheDoorsAndIsNeverThrottled() {
        String stage = cookie(post("/api/access", null, Map.of("speakerKey", KEY), Map.of()));
        String speaker = stage + "; " + cookie(get("/api/session", stage));
        doors.setOpen(true);
        assertThat(post("/api/speaker/poll", speaker, Map.of("pollId", "e1", "open", true), Map.of())
                .getStatusCode().value()).isEqualTo(200);
        assertThat(post("/api/speaker/poll", speaker, Map.of("pollId", "e1", "open", false), Map.of())
                .getStatusCode().value()).isEqualTo(200);
        // a fast run through the deck goes past the per-session limit (60 a minute) without a 429
        for (int i = 0; i < 80; i++)
            assertThat(get("/api/speaker/questions", speaker).getStatusCode().value()).as("call " + i).isEqualTo(200);
        // the doors closed, the pass alone opens nothing
        doors.setOpen(false);
        assertThat(post("/api/speaker/poll", speaker, Map.of("pollId", "e1", "open", true), Map.of())
                .getStatusCode().value()).isEqualTo(403);
    }

    @Test
    void withoutAPassNothingAnswersAndNoIdentityIsMade() {
        doors.setOpen(true);
        for (String url : new String[] {"/api/session", "/api/state", "/api/polls", "/api/stream", "/api/results/v1"}) {
            var refused = get(url, null);
            assertThat(refused.getStatusCode().value()).as(url).isEqualTo(403);
            assertThat(refused.getHeaders().getOrEmpty("Set-Cookie")).as(url).isEmpty();
        }
        assertThat(post("/api/propose/vote", null, Map.of("option", 1), Map.of()).getStatusCode().value()).isEqualTo(403);
        assertThat(post("/api/chat", null, Map.of("message", "hi"), Map.of()).getStatusCode().value()).isEqualTo(403);
        assertThat(get("/api/state", "aem_door=forged; aem_stage=forged").getStatusCode().value()).isEqualTo(403);
        assertThat(mcp(null, Map.of())).isEqualTo(403);
        var status = get("/api/access", null);
        assertThat(status.getBody()).contains("\"locked\":true", "\"admitted\":false")
                .doesNotContain(doors.door().code());
    }

    @Test
    void theCodeAdmitsOnlyWhileTheDoorsAreOpen() {
        assertThat(enter("WRONGONE").getStatusCode().value()).isEqualTo(403);
        var early = enter(doors.door().code().toLowerCase().substring(0, 4) + "-" + doors.door().code().substring(4));
        assertThat(early.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(early.getBody()).contains("\"admitted\":false", "\"open\":false", "\"waiting\":true");
        String pass = cookie(early);
        assertThat(get("/api/access", pass).getBody()).contains("\"waiting\":true");
        assertThat(early.getHeaders().getFirst("Set-Cookie")).contains("HttpOnly", "SameSite=Strict");
        assertThat(get("/api/session", pass).getStatusCode().value()).isEqualTo(403);

        doors.setOpen(true);
        var session = get("/api/session", pass);
        assertThat(session.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(get("/api/state", pass + "; " + cookie(session)).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(mcp(pass, Map.of())).isEqualTo(200);

        doors.setOpen(false);
        assertThat(get("/api/state", pass).getStatusCode().value()).isEqualTo(403);
        assertThat(mcp(pass, Map.of())).isEqualTo(403);
    }

    @Test
    void aNewCodeShutsOutEveryEarlierPass() {
        doors.setOpen(true);
        String old = doors.door().code();
        String door = cookie(enter(old));
        String pass = door + "; " + cookie(get("/api/session", door));
        assertThat(get("/api/state", pass).getStatusCode()).isEqualTo(HttpStatus.OK);
        doors.newCode();
        assertThat(doors.door().code()).isNotEqualTo(old).hasSize(8);
        assertThat(get("/api/state", pass).getStatusCode().value()).isEqualTo(403);
        assertThat(enter(old).getStatusCode().value()).isEqualTo(403);
        assertThat(mcp(null, Map.of("X-AEM-Code", old))).isEqualTo(403);
        assertThat(mcp(null, Map.of("X-AEM-Code", doors.door().code()))).isEqualTo(200);
        doors.setOpen(false);
        assertThat(mcp(null, Map.of("X-AEM-Code", doors.door().code()))).isEqualTo(403);
    }

    @Test
    void theSpeakerKeyOpensTheDoorsAndUnlocksTheSpeakersScreensWhileTheyAreClosed() {
        var open = Map.of("open", true);
        assertThat(post("/api/speaker/door", null, open, Map.of()).getStatusCode().value()).isEqualTo(403);
        assertThat(post("/api/speaker/door", null, open, Map.of("X-Speaker-Key", "wrong")).getStatusCode().value()).isEqualTo(403);
        assertThat(post("/api/speaker/door/code", null, Map.of(), Map.of()).getStatusCode().value()).isEqualTo(403);
        assertThat(doors.door().open()).isFalse();
        // a pass for the room is no speaker key
        doors.setOpen(true);
        String attendee = cookie(enter(doors.door().code()));
        String session = attendee + "; " + cookie(get("/api/session", attendee));
        assertThat(post("/api/speaker/door", session, open, Map.of()).getStatusCode().value()).isEqualTo(403);
        doors.setOpen(false);

        assertThat(post("/api/access", null, Map.of("speakerKey", "wrong"), Map.of()).getStatusCode().value()).isEqualTo(403);
        var stage = post("/api/access", null, Map.of("speakerKey", KEY), Map.of());
        assertThat(stage.getBody()).contains("\"admitted\":true", "\"open\":false");
        String screen = cookie(stage) + "; " + cookie(get("/api/session", cookie(stage)));
        var state = get("/api/state", screen);
        assertThat(state.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(state.getBody()).contains(doors.door().code());

        var opened = post("/api/speaker/door", screen, open, Map.of("X-Speaker-Key", KEY));
        assertThat(opened.getBody()).contains("\"open\":true", doors.door().code());
    }

    @Test
    void theNotesAreForTheSpeakerKeyAlone() {
        doors.setOpen(true);
        String attendee = cookie(enter(doors.door().code()));
        String phone = attendee + "; " + cookie(get("/api/session", attendee));
        assertThat(get("/api/speaker/notes", phone).getStatusCode().value()).isEqualTo(403);
        HttpHeaders headers = new HttpHeaders();
        headers.set("Cookie", phone);
        headers.set("X-Speaker-Key", KEY);
        var notes = http.exchange("/api/speaker/notes", HttpMethod.GET, new HttpEntity<>(headers), String.class);
        assertThat(notes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(notes.getBody()).startsWith("[");
    }

    @Test
    void theSlidesAreForTheSpeakerKeyAlone() {
        doors.setOpen(true);
        String attendee = cookie(enter(doors.door().code()));
        String phone = attendee + "; " + cookie(get("/api/session", attendee));
        assertThat(get("/api/speaker/slides", phone).getStatusCode().value()).isEqualTo(403);
        HttpHeaders headers = new HttpHeaders();
        headers.set("Cookie", phone);
        headers.set("X-Speaker-Key", KEY);
        var slides = http.exchange("/api/speaker/slides", HttpMethod.GET, new HttpEntity<>(headers), String.class);
        assertThat(slides.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(slides.getBody()).contains("<section").doesNotContain("<aside");
    }

    @Test
    void aLiveConnectionIsCutWhenTheDoorsClose() throws Exception {
        doors.setOpen(true);
        String pass = cookie(enter(doors.door().code()));
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/stream"))
                .header("Cookie", pass + "; " + cookie(get("/api/session", pass))).timeout(Duration.ofSeconds(20)).build();
        var response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofInputStream());
        assertThat(response.statusCode()).isEqualTo(200);
        var lines = new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8));
        CompletableFuture<String> events = new CompletableFuture<>();
        CompletableFuture<Void> first = new CompletableFuture<>();
        Thread.ofVirtual().start(() -> {
            StringBuilder names = new StringBuilder();
            try {
                for (String line; (line = lines.readLine()) != null; ) {
                    if (line.startsWith("event:")) names.append(line.substring(6)).append(' ');
                    if (names.indexOf("snapshot") >= 0) first.complete(null);
                }
                events.complete(names.toString()); // the server ended the stream
            } catch (java.io.IOException e) {
                events.completeExceptionally(e);
            }
        });
        first.get(10, TimeUnit.SECONDS);
        doors.setOpen(false);
        var names = Arrays.asList(events.get(10, TimeUnit.SECONDS).trim().split(" "));
        assertThat(names).contains("snapshot", "locked");
        // nothing follows the notice, in particular no snapshot of what happened after the doors closed
        assertThat(names.getLast()).isEqualTo("locked");
    }
}
