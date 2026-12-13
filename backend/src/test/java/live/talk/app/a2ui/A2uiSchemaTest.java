package live.talk.app.a2ui;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

/** The official schema must accept what we build and refuse what is not in our catalog. */
class A2uiSchemaTest {
    private final ObjectMapper json = new ObjectMapper();

    private Surface vote() {
        Surface s = new Surface("vote-v1");
        s.data().putArray("options").add("Every day").add("Rarely");
        ObjectNode option = s.add("o1", "VoteOption").put("icon", "🔎");
        option.set("label", Surface.path("/options/0"));
        option.set("action", Surface.event("vote", Surface.context().put("pollId", "v1").put("option", 1)));
        s.group("choices", "Choices", "o1");
        s.text("q", "Heading", "How often?");
        s.group("root", "Column", "q", "choices");
        return s;
    }

    @Test
    void whatWeBuildIsValidA2ui() throws Exception {
        A2uiSchema schema = new A2uiSchema();
        assertThat(schema.problemsToRenderer(vote().create())).isEmpty();
        for (var message : vote().update()) assertThat(schema.problemsToRenderer(message)).isEmpty();
    }

    @Test
    void unknownComponentsAndPropertiesAreRefused() throws Exception {
        A2uiSchema schema = new A2uiSchema();
        Surface unknown = vote();
        unknown.add("x", "Iframe").put("url", "https://evil.example");
        assertThat(schema.problemsToRenderer(unknown.create())).isNotEmpty();
        Surface extra = vote();
        extra.add("x", "Text").put("text", "hi").put("html", "<script>");
        assertThat(schema.problemsToRenderer(extra.create())).isNotEmpty();
        var wrongVersion = ((ObjectNode) vote().create()).put("version", "0.8");
        assertThat(schema.problemsToRenderer(wrongVersion)).isNotEmpty();
    }

    @Test
    void anActionFromThePhoneIsChecked() throws Exception {
        A2uiSchema schema = new A2uiSchema();
        String good = "{\"version\":\"1.0\",\"action\":{\"name\":\"vote\",\"surfaceId\":\"s\",\"sourceComponentId\":\"o1\","
                + "\"timestamp\":\"2026-11-30T10:00:00Z\",\"context\":{\"option\":1}}}";
        assertThat(schema.problemsToAgent(json.readTree(good))).isEmpty();
        assertThat(schema.problemsToAgent(json.readTree("{\"version\":\"1.0\",\"action\":{\"name\":\"vote\"}}"))).isNotEmpty();
    }
}
