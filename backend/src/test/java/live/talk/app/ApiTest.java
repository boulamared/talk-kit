package live.talk.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import live.talk.app.services.PollService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.datasource.url=jdbc:sqlite:target/test-api.db", "app.agent.enabled=false", "app.speaker-key=test-speaker-key"})
class ApiTest {
    @Autowired TestRestTemplate http;
    @Autowired PollService polls;
    @Autowired live.talk.app.services.DeckService deck;

    private String newCookie() {
        return http.getForEntity("/api/session", String.class).getHeaders().getFirst("Set-Cookie").split(";")[0];
    }

    private ResponseEntity<Map> post(String url, String cookie, Object body, String speakerKey) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-AEM", "1");
        if (cookie != null) headers.set("Cookie", cookie);
        if (speakerKey != null) headers.set("X-Speaker-Key", speakerKey);
        return http.exchange(url, HttpMethod.POST, new HttpEntity<>(body, headers), Map.class);
    }

    @Test
    void buttonsOnlyVotingWorksWithTheAgentOff() {
        polls.show("v1", true);
        String cookie = newCookie();
        var offer = post("/api/propose/vote", cookie, Map.of("option", 2), null);
        assertThat(offer.getStatusCode()).isEqualTo(HttpStatus.OK);
        String id = (String) offer.getBody().get("id");
        assertThat(post("/api/confirm/" + id, newCookie(), Map.of(), null).getStatusCode().value()).isEqualTo(422);
        assertThat(post("/api/confirm/" + id, cookie, Map.of(), null).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(post("/api/confirm/" + id, cookie, Map.of(), null).getStatusCode().value()).isEqualTo(422);
    }

    @Test
    void forgedOrMissingCookieAndMissingHeaderAreRefused() {
        assertThat(post("/api/propose/vote", null, Map.of("option", 1), null).getStatusCode().value()).isEqualTo(401);
        assertThat(post("/api/propose/vote", "aem_sid=forged.value", Map.of("option", 1), null).getStatusCode().value()).isEqualTo(401);
        HttpHeaders headers = new HttpHeaders();
        headers.set("Cookie", newCookie());
        headers.setContentType(MediaType.APPLICATION_JSON);
        assertThat(http.exchange("/api/propose/vote", HttpMethod.POST, new HttpEntity<>(Map.of("option", 1), headers), String.class)
                .getStatusCode().value()).isEqualTo(403);
    }

    @Test
    void speakerEndpointsNeedTheKey() {
        String cookie = newCookie();
        var body = Map.of("pollId", "h2", "open", true);
        assertThat(post("/api/speaker/poll", cookie, body, null).getStatusCode().value()).isEqualTo(403);
        assertThat(post("/api/speaker/poll", cookie, body, "wrong").getStatusCode().value()).isEqualTo(403);
        assertThat(post("/api/speaker/poll", cookie, body, "test-speaker-key").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(polls.state().pollId()).isEqualTo("h2");
        var move = Map.of("slide", 3, "step", 0, "view", "vote", "by", "test");
        assertThat(post("/api/speaker/deck", cookie, move, null).getStatusCode().value()).isEqualTo(403);
        assertThat(post("/api/speaker/deck", cookie, move, "test-speaker-key").getStatusCode()).isEqualTo(HttpStatus.OK);
        var bad = Map.of("slide", -1, "step", 0, "view", "vote", "by", "test");
        assertThat(post("/api/speaker/deck", cookie, bad, "test-speaker-key").getStatusCode().value()).isEqualTo(422);
    }

    @Test
    void theJoinCodeIsPutUpByTheSpeakerAndTakenDownByTheNextMove() {
        String cookie = newCookie();
        assertThat(post("/api/speaker/join", cookie, Map.of("show", true), null).getStatusCode().value()).isEqualTo(403);
        assertThat(post("/api/speaker/join", cookie, Map.of("show", true), "test-speaker-key").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(deck.joinShown()).isTrue();
        post("/api/speaker/deck", cookie, Map.of("slide", 2, "step", 0, "view", "slide", "by", "test"), "test-speaker-key");
        assertThat(deck.joinShown()).isFalse();
    }

    @Test
    void aFastRunThroughTheSlidesIsNeverThrottled() {
        String cookie = newCookie();
        // twice the per-device allowance of 60 requests a minute
        for (int i = 0; i < 120; i++) {
            var move = Map.of("slide", 1 + i % 5, "step", 0, "view", "slide", "by", "fast");
            assertThat(post("/api/speaker/deck", cookie, move, "test-speaker-key").getStatusCode()).isEqualTo(HttpStatus.OK);
        }
        // everything else from the same device is still limited (ordinary calls, so that the shared
        // wrong-key allowance, which other tests rely on, is left alone)
        HttpHeaders headers = new HttpHeaders();
        headers.set("Cookie", cookie);
        int last = 0;
        for (int i = 0; i < 61; i++)
            last = http.exchange("/api/polls", HttpMethod.GET, new HttpEntity<>(headers), String.class).getStatusCode().value();
        assertThat(last).isEqualTo(429);
    }
}
