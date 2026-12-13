package live.talk.app.agent;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import dev.langchain4j.model.output.FinishReason;
import java.util.concurrent.ThreadLocalRandom;

/**
 * AGENT_PROVIDER=mock: a free stand-in for load tests. It answers every call with plain text after a delay like a
 * real model's (MOCK_LATENCY_MS, default 1500, with up to half again of jitter), and calls no tools. AI-designed
 * screens then fail their check and fall back to the standard ones, as they would if the model failed.
 */
final class MockChatModel implements StreamingChatModel {
    private final long latencyMillis;

    MockChatModel(long latencyMillis) {
        this.latencyMillis = latencyMillis;
    }

    static MockChatModel fromEnv() {
        String value = System.getenv("MOCK_LATENCY_MS");
        return new MockChatModel(value == null || value.isBlank() ? 1500 : Long.parseLong(value.trim()));
    }

    @Override
    public void doChat(ChatRequest request, StreamingChatResponseHandler handler) {
        try {
            long jitter = latencyMillis / 2 == 0 ? 0 : ThreadLocalRandom.current().nextLong(latencyMillis / 2);
            Thread.sleep(latencyMillis + jitter);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            handler.onError(e);
            return;
        }
        String text = "Mock reply: this is a load test, no model was called.";
        handler.onPartialResponse(text);
        handler.onCompleteResponse(ChatResponse.builder()
                .aiMessage(AiMessage.from(text)).finishReason(FinishReason.STOP).build());
    }
}
