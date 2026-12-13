package live.talk.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import live.talk.app.a2ui.A2uiSchema;
import live.talk.app.a2ui.Cards;
import live.talk.app.agent.AgentTools;
import live.talk.app.core.RuleException;
import live.talk.app.services.DeckService;
import live.talk.app.services.PollService;
import live.talk.app.services.TalkService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/** The phones must never be told anything the big screen has not shown. Slides are counted from 0 when moving. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {"spring.datasource.url=jdbc:sqlite:target/test-talk.db", "app.agent.enabled=false", "app.speaker-key=test-speaker"})
class TalkTest {
    private static final int STORY = 7, VOTE = 8, LATER = 15;

    @Autowired live.talk.app.core.AppProps app;
    @Autowired TalkService talk;
    @Autowired DeckService deck;
    @Autowired PollService polls;
    @Autowired Cards cards;
    @Autowired A2uiSchema schema;
    @Autowired ObjectMapper json;

    private void move(int slide, int step) {
        deck.move(slide, step, "slide", "test");
    }

    @BeforeEach
    void startOver() {
        move(0, 0);
        polls.reset("h2");
    }

    @Test
    void theServersCopyMatchesTheSlides() throws IOException, NoSuchAlgorithmException {
        Path slides = Path.of("../frontend/src/deck/slides.html");
        assumeTrue(Files.exists(slides));
        assertThat(talk.sourceHash())
                .as("slides.html changed: run python3 scripts/export-deck.py")
                .isEqualTo(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(slides))));
    }

    @Test
    void everyKindOfSlideCanBeTheCurrentOne() throws IOException {
        // the screens send each slide's own type: an open question or the closing questions must move the room too
        String source = Files.readString(Path.of("../frontend/src/deck/slides.html"));
        for (String type : new String[] {"slide", "vote", "recap", "open", "questions", "join"}) {
            deck.move(3, 0, type, "test");
            assertThat(deck.position().view()).isEqualTo(type);
        }
        assertThat(source).contains("data-type=\"open\"", "data-type=\"questions\"");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> deck.move(3, 0, "<script>", "test"))
                .isInstanceOf(live.talk.app.core.RuleException.class);
    }

    @Autowired live.talk.app.services.SpeakerNotes speakerNotes;

    @Test
    void theServersNotesMatchTheSlides() throws IOException, NoSuchAlgorithmException {
        Path slides = Path.of("../frontend/src/deck/slides.html");
        assumeTrue(Files.exists(slides));
        assertThat(speakerNotes.sourceHash())
                .as("slides.html changed: run python3 scripts/export-deck.py")
                .isEqualTo(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(slides))));
        String html = Files.readString(slides);
        assertThat(speakerNotes.all()).hasSize(html.split("<section", -1).length - 1);
        assertThat(speakerNotes.all().stream().filter(n -> !n.isEmpty()).count())
                .isEqualTo(html.split("<aside class=\"notes\"", -1).length - 1);
    }

    @Test
    void onlyWhatWasRevealedIsTold() throws IOException {
        move(STORY, 2);
        TalkService.Slide slide = talk.now().slide();
        assertThat(slide.points()).hasSize(2);
        assertThat(slide.points().get(1)).startsWith("1970s");
        assertThat(slide.complete()).isFalse();
        assertThat(slide.takeaway()).isNull();
        assertThat(slide.notes()).isEmpty();
        String everything = json.writeValueAsString(talk.now()) + json.writeValueAsString(talk.catchUp());
        assertThat(everything).doesNotContain("2007: Tap", "1980s: Point", "count my vote fifty times", "notes\":\"");
        assertThatThrownBy(() -> talk.slide(LATER + 1)).isInstanceOf(RuleException.class);

        // stepping back does not take away what the room has seen
        move(STORY, 6);
        move(STORY, 1);
        assertThat(talk.now().slide().points()).hasSize(6);
        move(LATER, 0);
        assertThat(talk.slide(STORY + 1).points()).hasSize(6);
        assertThat(talk.slide(STORY + 1).takeaway()).contains("less translating");
    }

    @Test
    void aSlideFlippedPastTellsNothing() {
        move(LATER, 0);
        move(STORY, 0);
        assertThat(talk.catchUp().covered()).extracting(TalkService.Item::number).doesNotContain(LATER + 1);
        assertThatThrownBy(() -> talk.slide(LATER + 1)).isInstanceOf(RuleException.class);
    }

    @Test
    void nothingAfterTheCurrentSlideIsToldEvenIfTheSpeakerWasAheadBefore() {
        move(STORY, 6);
        move(LATER, 4);
        move(STORY, 6);
        assertThat(talk.slide(STORY + 1).points()).hasSize(6);
        assertThatThrownBy(() -> talk.slide(LATER + 1)).isInstanceOf(RuleException.class);
        assertThat(talk.catchUp().covered()).extracting(TalkService.Item::number).allMatch(n -> n <= STORY + 1);
        // slides before the current one stay available
        move(LATER, 0);
        assertThat(talk.slide(STORY + 1).points()).hasSize(6);
    }

    @Test
    void aTopicIsToldOnlyOnceItsSlideWasShown() {
        assertThatThrownBy(() -> talk.topic("story")).isInstanceOf(RuleException.class);
        move(STORY, 2);
        assertThatThrownBy(() -> talk.topic("story")).isInstanceOf(RuleException.class);
        move(STORY, 6);
        assertThat(talk.topic("story").points()).isNotEmpty();
        assertThatThrownBy(() -> talk.topic("guardrails")).isInstanceOf(RuleException.class);
        move(0, 0);
        assertThatThrownBy(() -> talk.topic("story")).isInstanceOf(RuleException.class);
    }

    @Test
    void aVoteIsHiddenUntilOpenedAndItsFiguresUntilClosed() throws IOException {
        polls.show("h2", false);
        move(VOTE, 0);
        String question = polls.find("h2").orElseThrow().q();
        assertThat(talk.now().slide().title()).isEqualTo("A vote is coming up");
        assertThat(json.writeValueAsString(talk.now())).doesNotContain(question, "already ask AI");

        polls.show("h2", true);
        polls.commit("voter", polls.propose(1));
        assertThat(talk.now().slide().vote().state()).isEqualTo("open");
        assertThat(talk.now().slide().vote().results()).isNull();
        assertThat(talk.catchUp().votes()).isEmpty();

        polls.show("h2", false);
        assertThat(talk.catchUp().votes()).singleElement()
                .satisfies(v -> assertThat(v.results().get(0).percent()).isEqualTo(100));
        card("catchup", talk.catchUp());
        card("slide", talk.now());

        polls.reset("h2");
        assertThat(talk.catchUp().votes()).isEmpty();
    }

    @Autowired live.talk.app.web.SpeakerController speaker;
    @Autowired live.talk.app.services.QuestionService questions;

    @Test
    void startingOverWipesVotesQuestionsAndWhatWasSeen() {
        polls.show("h2", true);
        polls.commit("voter", polls.propose(1));
        move(STORY, 6);
        speaker.resetAll(app.speakerKey(), "127.0.0.1");
        assertThat(polls.counts("h2")).containsOnly(0);
        assertThat(polls.state().pollId()).isNull();
        assertThat(questions.count()).isZero();
        assertThat(deck.position().slide()).isZero();
        assertThat(talk.catchUp().covered()).isEmpty();
    }

    @Test
    void startingOverForgetsARehearsal() {
        move(STORY, 5);
        move(LATER, 3);
        move(0, 0);
        assertThat(talk.catchUp().covered()).isEmpty();
        assertThatThrownBy(() -> talk.slide(STORY + 1)).isInstanceOf(RuleException.class);
    }

    @Test
    void everySlideFullyShownMakesAValidCard() {
        for (int i = 0; i < talk.now().slide().total(); i++) {
            move(i, 20);
            card("slide", talk.now());
        }
        card("catchup", talk.catchUp());
        assertThat(talk.catchUp().covered()).hasSizeGreaterThan(15);
    }

    private void card(String kind, Object data) {
        var message = cards.companion(new AgentTools.Widget(kind, data)).create();
        assertThat(schema.problemsToRenderer(message)).as(message.toString()).isEmpty();
    }
}
