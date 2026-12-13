package live.talk.app.core;

/** A business rule refused the request. The message is safe to show to attendees and to the model. */
public class RuleException extends RuntimeException {
    public RuleException(String message) {
        super(message);
    }
}
