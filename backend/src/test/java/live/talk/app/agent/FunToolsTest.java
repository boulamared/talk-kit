package live.talk.app.agent;

import static org.assertj.core.api.Assertions.assertThat;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import java.util.List;
import live.talk.app.a2ui.A2uiSchema;
import live.talk.app.a2ui.Cards;
import live.talk.app.core.AppProps;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/** The developer joke card and the trace card: lines from the checked list, and the trace only of a past answer. */
@SpringBootTest(properties = {"spring.datasource.url=jdbc:sqlite:target/test-fun.db"})
class FunToolsTest {
    @Autowired AgentTools tools;
    @Autowired AppProps props;
    @Autowired Cards cards;
    @Autowired A2uiSchema schema;

    private static ToolExecutionRequest call(String name, String args) {
        return ToolExecutionRequest.builder().id(name).name(name).arguments(args).build();
    }

    private StreamingChatModel scripted(AiMessage... answers) {
        return new StreamingChatModel() {
            int i;

            @Override
            public void doChat(ChatRequest request, StreamingChatResponseHandler handler) {
                handler.onCompleteResponse(ChatResponse.builder().aiMessage(answers[Math.min(i++, answers.length - 1)]).build());
            }
        };
    }

    private void valid(AgentTools.Widget widget) {
        var message = cards.companion(widget).create();
        assertThat(schema.problemsToRenderer(message)).as(message.toString()).isEmpty();
    }

    @Test
    void aJokeComesFromTheListInTheAskedLanguageAndMakesAValidCard() {
        for (String kind : new String[] {"joke", "excuse"})
            for (String language : new String[] {"English", "French"}) {
                AgentTools.Turn turn = new AgentTools.Turn("fun");
                assertThat(tools.execute(call("dev_humour", "{\"kind\":\"" + kind + "\",\"language\":\"" + language + "\"}"), turn))
                        .contains("card_shown");
                AgentTools.Widget widget = turn.widgets().get(0);
                assertThat(widget.kind()).isEqualTo("humour");
                assertThat(widget.data().toString()).contains(language);
                valid(widget);
            }
    }

    @Test
    void theTraceShowsThePreviousAnswerOnlyAndNotItself() {
        var service = new AgentService(props, tools, scripted(
                AiMessage.from(List.of(call("dev_humour", "{\"kind\":\"joke\"}"))), AiMessage.from("Ha!"),
                AiMessage.from(List.of(call("show_my_trace", "{}"))), AiMessage.from("Here is how."),
                AiMessage.from(List.of(call("show_my_trace", "{}"))), AiMessage.from("Again.")));
        AgentTools.Turn first = new AgentTools.Turn("tracer");
        assertThat(tools.execute(call("show_my_trace", "{}"), first)).contains("Nothing to show yet");

        service.reply("tracer", "tell me a joke", new AgentTools.Turn("tracer"), t -> {}, () -> {});
        AgentTools.Turn asked = new AgentTools.Turn("tracer");
        service.reply("tracer", "how did you do that?", asked, t -> {}, () -> {});
        AgentTools.Widget trace = asked.widgets().get(0);
        assertThat(trace.kind()).isEqualTo("trace");
        assertThat(trace.data().toString()).contains("dev_humour").doesNotContain("show_my_trace");
        valid(trace);

        // asking twice still explains the joke, not the first trace
        AgentTools.Turn again = new AgentTools.Turn("tracer");
        service.reply("tracer", "show me again", again, t -> {}, () -> {});
        assertThat(again.widgets().get(0).data().toString()).contains("dev_humour");
    }
}
