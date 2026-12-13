package live.talk.app.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import live.talk.app.core.RuleException;
import live.talk.app.core.Trace;
import org.junit.jupiter.api.Test;

class CvCoachTest {
    private static final String CV = "Sam Martin. Senior developer. Responsible for the payment system, with a team of 6 engineers. "
            + "Worked on releases and made them faster. Java, Kotlin, SQL.";
    private final ObjectMapper json = new ObjectMapper();

    private String answer(String rewriteBefore, String rewriteAfter) {
        return """
            {"headline":"A solid CV that undersells results.",
             "dimensions":[{"name":"Clarity","level":"good","note":"Easy to read."},{"name":"Impact","level":"work","note":"Few figures."},
                           {"name":"Skills","level":"strong","note":"Clear stack."},{"name":"Structure","level":"good","note":"Logical order."}],
             "strengths":[{"title":"Clear stack","detail":"Java, Kotlin and SQL are named."},{"title":"Leadership","detail":"A team of 6 is mentioned."}],
             "improvements":[{"title":"Show results","how":"Say by how much releases got faster."},{"title":"Add a summary","how":"Two lines at the top."}],
             "missing":["Links to your work"],
             "rewrites":[{"before":"%s","after":"%s"}]}
            """.formatted(rewriteBefore, rewriteAfter);
    }

    private CvCoach coach(String reply, List<CvCoach.Brief> seen) {
        return new CvCoach(brief -> {
            seen.add(brief);
            try {
                JsonNode node = json.readTree(reply);
                String problem = CvCoach.problem(node, brief.cv());
                return problem == null ? node : null;
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }, () -> true, mock(Trace.class));
    }

    @Test
    void aGoodReviewComesBackWithItsPartsAndTheLanguageIsAsked() {
        List<CvCoach.Brief> seen = new ArrayList<>();
        CvCoach.Review review = coach(answer("Worked on releases and made them faster.", "Cut the release time by [number] percent."), seen).review(CV, "fr");
        assertThat(review.strengths()).hasSize(2);
        assertThat(review.improvements()).extracting(CvCoach.Point::title).contains("Show results");
        assertThat(review.dimensions()).extracting(CvCoach.Dimension::name).containsExactly("Clarity", "Impact", "Skills", "Structure");
        assertThat(review.rewrites()).hasSize(1);
        assertThat(seen.get(0).language()).isEqualTo("French");
        assertThat(seen.get(0).cv()).isEqualTo(CV);
    }

    @Test
    void aRewriteMustQuoteTheCvAndInventNoFigure() throws Exception {
        assertThat(CvCoach.problem(json.readTree(answer("A line that is not in the CV.", "Better.")), CV)).contains("word for word");
        assertThat(CvCoach.problem(json.readTree(answer("Worked on releases and made them faster.", "Cut release time by 40 percent.")), CV)).contains("invent");
        // a figure the CV itself has is fine
        assertThat(CvCoach.problem(json.readTree(answer("a team of 6 engineers", "Led a team of 6 engineers.")), CV)).isNull();
    }

    @Test
    void anAnswerOutsideTheShapeIsRefused() throws Exception {
        assertThat(CvCoach.problem(json.readTree("{\"headline\":\"x\",\"dimensions\":[],\"strengths\":[],\"improvements\":[],\"missing\":[],\"rewrites\":[]}"), CV))
                .isNotNull();
    }

    @Test
    void whenTheModelGivesNothingUsefulThePersonIsToldToTryAgain() {
        CvCoach coach = new CvCoach(brief -> null, () -> true, mock(Trace.class));
        assertThatThrownBy(() -> coach.review(CV, "en")).isInstanceOf(RuleException.class).hasMessageContaining("Try again");
    }

    @Test
    void withoutAModelThereIsNoReview() {
        CvCoach coach = new CvCoach(brief -> { throw new AssertionError("no model"); }, () -> false, mock(Trace.class));
        assertThat(coach.available()).isFalse();
        assertThatThrownBy(() -> coach.review(CV, "en")).isInstanceOf(RuleException.class).hasMessageContaining("not available");
    }
}
