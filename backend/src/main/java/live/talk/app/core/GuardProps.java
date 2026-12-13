package live.talk.app.core;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The front guard: a decision model behind the gateway's /v1/systemone route. Off while model is empty.
 * blockAbove is the injection probability from which a message is stopped; it has to be tuned per model.
 */
@ConfigurationProperties("app.guard")
public record GuardProps(String model, String baseUrl, String apiKey, double blockAbove, int timeoutMillis) {
    public boolean configured() {
        return filled(model) && filled(baseUrl) && filled(apiKey);
    }

    private static boolean filled(String value) {
        return value != null && !value.isBlank();
    }

    @Override
    public String toString() { // never let the key reach a log
        return "Guard[model=" + model + ", blockAbove=" + blockAbove + "]";
    }
}
