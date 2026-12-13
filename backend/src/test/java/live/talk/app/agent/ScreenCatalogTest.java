package live.talk.app.agent;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import live.talk.app.services.ResultsService;
import org.junit.jupiter.api.Test;

class ScreenCatalogTest {
    private final ObjectMapper json = new ObjectMapper();

    private boolean result(String components) throws Exception {
        return ScreenCatalog.resultProblem(json.readTree("{\"mood\":\"split\",\"components\":[" + components + "]}"), 4).isEmpty();
    }

    private static final String CHART = "{\"type\":\"Chart\",\"style\":\"donut\",\"highlight\":2}";

    @Test
    void acceptsAGroundedScreen() throws Exception {
        assertThat(result("{\"type\":\"Headline\",\"text\":\"Search is fading\"}," + CHART)).isTrue();
    }

    @Test
    void refusesInventedFiguresInAnyScript() throws Exception {
        for (String text : new String[] {"Fully 80 of you", "Most people: 80%", "Asking AI, twelve votes", "A tie, nine each", "Fifty percent agree", "حوالي ٨٠ منكم", "½ of the room"})
            assertThat(result("{\"type\":\"Insight\",\"text\":\"" + text + "\"}," + CHART)).as(text).isFalse();
    }

    @Test
    void refusesUnknownComponentsBadOptionsExtraKeysAndMissingChart() throws Exception {
        assertThat(result("{\"type\":\"Html\",\"text\":\"x\"}," + CHART)).isFalse();
        assertThat(result("{\"type\":\"Spotlight\",\"option\":9,\"text\":\"x\"}," + CHART)).isFalse();
        assertThat(result("{\"type\":\"Insight\",\"text\":\"x\",\"votes\":\"many\"}," + CHART)).isFalse();
        assertThat(result("{\"type\":\"Headline\",\"text\":\"a\"},{\"type\":\"Insight\",\"text\":\"b\"}")).isFalse();
        assertThat(result(CHART + "," + CHART)).isFalse();
    }

    @Test
    void recapCoversEveryVoteOnceWithoutFigures() throws Exception {
        String ok = "{\"headline\":\"h\",\"closing\":\"c\",\"lines\":[{\"vote\":1,\"text\":\"a\"},{\"vote\":2,\"text\":\"b\"}]}";
        assertThat(ScreenCatalog.recapProblem(json.readTree(ok), 2)).isEmpty();
        assertThat(ScreenCatalog.recapProblem(json.readTree(ok), 3)).isPresent();
        assertThat(ScreenCatalog.recapProblem(json.readTree(ok.replace("\"vote\":2", "\"vote\":1")), 2)).isPresent();
        assertThat(ScreenCatalog.recapProblem(json.readTree(ok.replace("\"b\"", "\"9 of you\"")), 2)).isPresent();
    }

    @Test
    void majorityAndTieWordingMustMatchTheCounts() {
        var half = results(12, 7, 5);
        var over = results(13, 7, 4);
        assertThat(ScreenCatalog.claimProblem("Most of the room now asks AI.", half)).isPresent();
        assertThat(ScreenCatalog.claimProblem("Security concerns dominate.", half)).isPresent();
        assertThat(ScreenCatalog.claimProblem("The most common answer is asking AI.", half)).isEmpty();
        assertThat(ScreenCatalog.claimProblem("A clear majority asks AI.", over)).isEmpty();
        assertThat(ScreenCatalog.claimProblem("The room is tied between asking AI and searching.", half)).isPresent();
        assertThat(ScreenCatalog.claimProblem("The room is tied between the two.", results(9, 9, 5))).isEmpty();
        assertThat(ScreenCatalog.shape(half)).contains("exactly half").contains("not a tie");
    }

    @Test
    void mostIsOnlyForMoreThanHalf() {
        var leading = results(28, 18, 10, 4); // the leader has under half
        for (String text : new String[] {"Most rely on Google or Stack Overflow daily", "Most of the room now asks AI.",
                "A habit holds. Most still search.", "Here, most still search.", "The room mostly searches.",
                "Most in the room search.", "Search wins: most use it daily.", "\"Most developers search.\""})
            assertThat(ScreenCatalog.claimProblem(text, leading)).as(text).isPresent();
        for (String text : new String[] {"The most common answer is search.", "The room’s most popular pick.",
                "Most common: search.", "Search drew the most votes.", "Which tool do you use most often?",
                "What would help your team most this week?", "What matters most?", "What would you trust most with your data?"})
            assertThat(ScreenCatalog.claimProblem(text, leading)).as(text).isEmpty();
        assertThat(ScreenCatalog.claimProblem("Most rely on search daily.", results(31, 18, 10, 1))).isEmpty();

        // an option quoted as it is written is not a claim
        var quoted = new ResultsService.Results("v3", "k", "q", 10, java.util.List.of(
                new ResultsService.Line("Mostly I ask AI to summarize", 4, 40),
                new ResultsService.Line("I read it all", 3, 30), new ResultsService.Line("I skim", 3, 30)), "");
        assertThat(ScreenCatalog.claimProblem("“Mostly I ask AI to summarize” comes first.", quoted)).isEmpty();
        assertThat(ScreenCatalog.claimProblem("People mostly skim.", quoted)).isPresent();
    }

    @Test
    void theRecapHeadlineMayClaimAMajorityOnlyIfEveryVoteHadOne() throws Exception {
        var recap = json.readTree("{\"headline\":\"Most have moved to AI\",\"closing\":\"c\","
                + "\"lines\":[{\"vote\":1,\"text\":\"a\"},{\"vote\":2,\"text\":\"b\"}]}");
        var over = results(13, 7, 4);
        assertThat(ScreenCatalog.recapClaimProblem(recap, java.util.List.of(over, over))).isEmpty();
        assertThat(ScreenCatalog.recapClaimProblem(recap, java.util.List.of(over, results(12, 7, 5))))
                .hasValueSatisfying(problem -> assertThat(problem).startsWith("headline"));
    }

    private static ResultsService.Results results(int... counts) {
        int total = java.util.Arrays.stream(counts).sum();
        var lines = java.util.Arrays.stream(counts).mapToObj(n -> new ResultsService.Line("o", n, 0)).toList();
        return new ResultsService.Results("v1", "k", "q", total, lines, "");
    }

    @Test
    void voteScreenCannotAddOrRewordOptions() throws Exception {
        String ok = "{\"layout\":\"grid\",\"hook\":\"Be honest\",\"icons\":[\"🔍\",\"🗓️\",\"🌵\",\"🤖\"]}";
        assertThat(ScreenCatalog.voteProblem(json.readTree(ok), 4)).isEmpty();
        assertThat(ScreenCatalog.voteProblem(json.readTree(ok), 3)).isPresent();
        assertThat(ScreenCatalog.voteProblem(json.readTree(ok.replace("🔍", "Pick me")), 4)).isPresent();
        assertThat(ScreenCatalog.voteProblem(json.readTree(ok.replace("{", "{\"options\":[\"x\"],")), 4)).isPresent();
    }
}
