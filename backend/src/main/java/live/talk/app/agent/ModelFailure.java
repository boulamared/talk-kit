package live.talk.app.agent;

import dev.langchain4j.exception.RateLimitException;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Says why a model call failed. A provider's error text can repeat what attendees typed, so it is never
 * logged: only the failure type and, for a rate limit, phrases matching a fixed pattern.
 */
final class ModelFailure {
    private static final Pattern LIMIT = Pattern.compile(
            "(?:requests|tokens) per (?:second|minute|hour|day)|try again in (?:\\d{1,6}(?:\\.\\d{1,6})?(?:ms|h|m|s)){1,4}",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern STATUS = Pattern.compile("\"status\"\\s*:\\s*\"([A-Z_]{3,40})\"");

    private ModelFailure() {}

    static boolean rateLimited(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause())
            if (cause instanceof RateLimitException) return true;
        return false;
    }

    private static final Pattern WAIT = Pattern.compile("try again in ((?:\\d{1,6}(?:\\.\\d{1,6})?(?:ms|h|m|s)){1,4})", Pattern.CASE_INSENSITIVE);
    private static final Pattern PART = Pattern.compile("(\\d{1,6}(?:\\.\\d{1,6})?)(ms|h|m|s)", Pattern.CASE_INSENSITIVE);

    /** How long to wait before asking again after a rate limit, from what the provider said; -1 when it was not one. */
    static long retryAfterMillis(Throwable error) {
        if (!rateLimited(error)) return -1;
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            Matcher found = WAIT.matcher(String.valueOf(cause.getMessage()));
            if (!found.find()) continue;
            double millis = 0;
            Matcher part = PART.matcher(found.group(1));
            while (part.find()) {
                double amount = Double.parseDouble(part.group(1));
                millis += switch (part.group(2).toLowerCase()) {
                    case "ms" -> amount;
                    case "s" -> amount * 1000;
                    case "m" -> amount * 60_000;
                    default -> amount * 3_600_000;
                };
            }
            return (long) Math.min(12_000, millis + 500);
        }
        return 3_000;
    }

    static String describe(Throwable error) {
        if (!rateLimited(error)) {
            Throwable cause = error;
            while (cause.getCause() != null) cause = cause.getCause();
            String name = cause.getClass().getSimpleName();
            // only the status code and the provider's fixed status word (such as UNAVAILABLE), never its text
            if (cause instanceof dev.langchain4j.exception.HttpException http) {
                Matcher status = STATUS.matcher(String.valueOf(http.getMessage()));
                return name + " " + http.statusCode() + (status.find() ? " " + status.group(1) : "");
            }
            return name;
        }
        Set<String> details = new LinkedHashSet<>();
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            Matcher found = LIMIT.matcher(String.valueOf(cause.getMessage()));
            while (found.find()) details.add(found.group().toLowerCase());
        }
        return "rate limited by the model provider"
                + (details.isEmpty() ? " (it did not say which limit)" : " (" + String.join(", ", details) + ")");
    }
}
