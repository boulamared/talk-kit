package live.talk.app.agent;

import dev.langchain4j.model.anthropic.AnthropicStreamingChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.googleai.GeminiThinkingConfig;
import dev.langchain4j.model.googleai.GoogleAiGeminiStreamingChatModel;
import dev.langchain4j.model.ollama.OllamaStreamingChatModel;
import dev.langchain4j.model.openai.OpenAiStreamingChatModel;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import live.talk.app.core.AppProps;

/** The one place that knows which model vendor is behind the Front Agent. */
final class Models {
    static StreamingChatModel create(AppProps.Agent config) {
        Duration timeout = Duration.ofSeconds(config.timeoutSeconds());
        return switch (config.provider()) {
            case "ollama" -> OllamaStreamingChatModel.builder()
                    .baseUrl(config.ollama().baseUrl()).modelName(config.ollama().model())
                    .temperature(0.2).numCtx(8192).numPredict(900).timeout(timeout)
                    .build();
            case "litellm" -> OpenAiStreamingChatModel.builder()
                    .baseUrl(config.litellm().baseUrl()).apiKey(config.litellm().apiKey()).modelName(config.litellm().model())
                    // no temperature: several models behind a gateway reject it
                    .maxTokens(4000).timeout(timeout)
                    .build();
            case "google" -> google(config.google(), timeout);
            case "anthropic" -> anthropic(config.anthropic(), timeout);
            case "mock" -> MockChatModel.fromEnv();
            default -> throw new IllegalStateException("AGENT_PROVIDER must be ollama, litellm, google, anthropic or mock");
        };
    }

    private static StreamingChatModel google(AppProps.Google config, Duration timeout) {
        var builder = GoogleAiGeminiStreamingChatModel.builder()
                .apiKey(config.apiKey()).modelName(config.model())
                // thinking counts against this limit
                .maxOutputTokens(4000)
                // Gemini's thought signatures must go back with each tool result of one turn
                .returnThinking(true).sendThinking(true)
                .timeout(timeout);
        if (config.baseUrl() != null && !config.baseUrl().isBlank()) builder.baseUrl(config.baseUrl());
        if (config.thinking() != null && !config.thinking().isBlank())
            builder.thinkingConfig(GeminiThinkingConfig.builder().thinkingLevel(config.thinking()).build());
        return builder.build();
    }

    private static StreamingChatModel anthropic(AppProps.Anthropic config, Duration timeout) {
        Map<String, Object> extra = new LinkedHashMap<>();
        // thinking stays at the model default; effort is the speed and cost control. No temperature.
        extra.put("output_config", Map.of("effort", config.effort()));
        var builder = AnthropicStreamingChatModel.builder()
                .baseUrl(config.baseUrl()).apiKey(config.apiKey()).modelName(config.model())
                // thinking counts against this limit
                .maxTokens(4000)
                // thinking blocks must go back unchanged between the tool calls of one turn
                .returnThinking(true).sendThinking(true)
                .cacheSystemMessages(true).cacheTools(true)
                .timeout(timeout);
        if (config.fallbacks()) {
            extra.put("fallbacks", "default");
            builder.customHeaders(Map.of("anthropic-beta", "server-side-fallback-2026-07-01"));
        }
        return builder.customParameters(extra).build();
    }

    private Models() {}
}
