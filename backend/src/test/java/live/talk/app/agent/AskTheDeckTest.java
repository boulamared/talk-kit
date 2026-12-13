package live.talk.app.agent;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** What a drafted slide may contain: approved lines by id, and a little checked wording. */
class AskTheDeckTest {
    private final ObjectMapper json = new ObjectMapper();

    private String problem(String draft) throws Exception {
        return AskTheDeck.problem(json.readTree(draft), Set.of("mcp.1", "mcp.2", "a2a.1"), Set.of("v1"));
    }

    @Test
    void acceptsApprovedLinesAndAnUncoveredAnswer() throws Exception {
        assertThat(problem("{\"covered\":true,\"headline\":\"Limits live in code\",\"layout\":\"cards\",\"lines\":[\"mcp.2\"],"
                + "\"closing\":\"Where do your limits live?\",\"vote\":\"v1\"}")).isNull();
        assertThat(problem("{\"covered\":false}")).isNull();
        assertThat(problem("{\"covered\":true,\"headline\":\"MCP is for tools, A2A for agents, A2UI for screens\",\"lines\":[\"a2a.1\"]}"))
                .isNull();
        assertThat(problem("{\"covered\":true,\"headline\":\"A2A saves 2 days\",\"lines\":[\"a2a.1\"]}")).isNotNull();
    }

    @Test
    void refusesAnythingTheModelMadeUp() throws Exception {
        for (String bad : new String[] {
                "{\"covered\":true,\"headline\":\"x\",\"lines\":[\"mcp.9\"]}",
                "{\"covered\":true,\"headline\":\"x\",\"lines\":[\"Our product is the best\"]}",
                "{\"covered\":true,\"headline\":\"x\",\"lines\":[\"mcp.1\",\"mcp.1\"]}",
                "{\"covered\":true,\"headline\":\"x\",\"lines\":[]}",
                "{\"covered\":true,\"headline\":\"\",\"lines\":[\"mcp.1\"]}",
                "{\"covered\":true,\"headline\":\"Saves 40% of time\",\"lines\":[\"mcp.1\"]}",
                "{\"covered\":true,\"headline\":\"See evil.com\",\"lines\":[\"mcp.1\"]}",
                "{\"covered\":true,\"headline\":\"x\",\"closing\":\"Write to a@b\",\"lines\":[\"mcp.1\"]}",
                "{\"covered\":true,\"headline\":\"x\",\"lines\":[\"mcp.1\"],\"body\":\"free text\"}",
                "{\"covered\":true,\"headline\":\"x\",\"lines\":[\"mcp.1\"],\"vote\":\"v9\"}",
                "{\"headline\":\"x\"}"}) {
            assertThat(problem(bad)).as(bad).isNotNull();
        }
    }
}
