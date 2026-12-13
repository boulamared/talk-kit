package live.talk.app.core;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app")
public record AppProps(String secret, String speakerKey, boolean secureCookie, boolean trustCfHeader, Rate rate, Agent agent) {
    public record Rate(int perSessionPerMinute, int perIpPerMinute, int newSessionsPerIpPerMinute, int chatPerSessionPerMinute) {}

    public record Agent(boolean enabled, String provider, Ollama ollama, Anthropic anthropic, LiteLlm litellm, Google google, int maxConcurrent, int queueWaitSeconds,
                        int timeoutSeconds, int maxTurnsPerHour) {}

    public record Ollama(String baseUrl, String model) {}

    public record LiteLlm(String baseUrl, String apiKey, String model) {
        @Override
        public String toString() {
            return "LiteLlm[model=" + model + "]";
        }
    }

    /** Google's Gemini API, called directly with the key from your own Google project. */
    public record Google(String apiKey, String baseUrl, String model, String thinking) {
        @Override
        public String toString() { // never let the key reach a log
            return "Google[model=" + model + ", thinking=" + thinking + "]";
        }
    }

    public record Anthropic(String apiKey, String baseUrl, String model, String effort, boolean fallbacks) {
        @Override
        public String toString() { // never let the key reach a log
            return "Anthropic[model=" + model + ", effort=" + effort + "]";
        }
    }
}
