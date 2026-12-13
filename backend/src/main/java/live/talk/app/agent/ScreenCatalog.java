package live.talk.app.agent;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import live.talk.app.services.ResultsService;

/**
 * The catalog for screens everyone sees. The model chooses components, their order and the words.
 * It never supplies options or numbers: components point at an option by position and the client binds
 * the real text and counts. Digits are refused in all model-written text so it cannot invent figures.
 */
public final class ScreenCatalog {
    private static final Pattern FIGURES = Pattern.compile("[\\p{N}%٪<>]");
    /** Protocol names that happen to contain a digit; they are not figures. */
    private static final Pattern NAMES = Pattern.compile("\\b(A2A|A2UI)\\b");
    private static final Pattern WORDS = Pattern.compile("[\\p{L}\\p{N}<>]");
    private static final Pattern MAJORITY = Pattern.compile("(?i)\\b(majority|mostly|dominat\\w*|overwhelming\\w*)\\b"
            // "most" opening a sentence speaks for most of the room: "Most rely on search"
            + "|(?<=^|[.!?:;]\\s{0,3})most\\s+(?!(common|popular|chosen|picked|selected|frequent|often|cited|named)\\b)\\p{L}"
            // and so does "most of", or "here, most still search". Superlatives are left alone: "the most votes",
            // "what matters most?", "what would help most this week?"
            + "|\\bmost\\s+(of|in\\s+(the|this)\\s+room)\\b"
            + "|(?<!\\b(the|a|its|their|your|our)\\s)(?<!['’]s\\s)\\bmost\\s+"
            + "(people|respondents|participants|attendees|voters|developers|teams|here|us|you|still|now|rely|use|ask|say|pick|choose|prefer|want|see|think|do|are|have)\\b");
    private static final Pattern TIE = Pattern.compile(
            "(?i)\\b(tie|ties|tied|evenly|even split|equal|equally|dead heat|neck and neck)\\b");
    // counts written out ("twelve votes", "nine each") would get past the digit check
    private static final Pattern SPELLED = Pattern.compile("(?i)\\b(two|three|four|five|six|seven|eight|nine|ten|eleven|twelve"
            + "|\\w+teen|twenty|thirty|forty|fifty|sixty|seventy|eighty|ninety|hundred|dozen)"
            + "(-\\w+)?\\s+(votes?|people|each|respondents|participants|voters|of (you|them)|percent)\\b|\\bpercent\\b");
    // the same three checks for screens written in French
    private static final Pattern MAJORITY_FR = Pattern.compile(
            "(?iU)\\b(majorité|majoritaires?|majoritairement|la plupart|écrasante?|dominent|domine largement)\\b");
    private static final Pattern TIE_FR = Pattern.compile(
            "(?iU)\\b(égalité|ex[ -]?[æa]e?quo|à parts égales|au coude[ -]à[ -]coude)\\b");
    private static final Pattern SPELLED_FR = Pattern.compile("(?iU)\\b(deux|trois|quatre|cinq|six|sept|huit|neuf|dix|onze"
            + "|douze|treize|quatorze|quinze|seize|vingt|trente|quarante|cinquante|soixante|cent|douzaine)"
            + "(-\\w+)*\\s+(votes?|voix|personnes|participants|votants|d'entre (vous|eux)|pour ?cent)\\b|\\bpour ?cent\\b");
    private static final Set<String> LAYOUTS = Set.of("cards", "grid", "spectrum");
    private static final Set<String> CHARTS = Set.of("bars", "donut", "podium");
    private static final Set<String> MOODS = Set.of("consensus", "split", "close", "surprise");

    private record Shape(Set<String> required, Set<String> optional) {}

    private static final Map<String, Shape> RESULT_TYPES = Map.of(
            "Headline", new Shape(Set.of("text"), Set.of()),
            "Insight", new Shape(Set.of("text"), Set.of()),
            "Chart", new Shape(Set.of("style"), Set.of("highlight")),
            "Spotlight", new Shape(Set.of("option", "text"), Set.of()),
            "Versus", new Shape(Set.of("first", "second", "text"), Set.of()),
            "Provocation", new Shape(Set.of("text"), Set.of()));

    public static Optional<String> voteProblem(JsonNode screen, int options) {
        if (!onlyKeys(screen, Set.of("layout", "hook", "icons"))) return Optional.of("allowed keys: layout, hook, icons");
        if (!LAYOUTS.contains(screen.path("layout").asText())) return Optional.of("layout must be cards, grid or spectrum");
        String textProblem = text(screen.get("hook"), 120);
        if (textProblem != null) return Optional.of("hook " + textProblem);
        JsonNode icons = screen.path("icons");
        if (!icons.isArray() || icons.size() != options) return Optional.of("icons must have exactly " + options + " entries");
        for (JsonNode icon : icons) {
            String value = icon.asText("");
            if (!icon.isTextual() || value.isBlank() || value.length() > 8 || WORDS.matcher(value).find())
                return Optional.of("each icon must be a single emoji");
        }
        return Optional.empty();
    }

    public static Optional<String> resultProblem(JsonNode screen, int options) {
        if (!onlyKeys(screen, Set.of("mood", "components"))) return Optional.of("allowed keys: mood, components");
        if (!MOODS.contains(screen.path("mood").asText())) return Optional.of("mood must be consensus, split, close or surprise");
        JsonNode components = screen.path("components");
        if (!components.isArray() || components.size() < 2 || components.size() > 5)
            return Optional.of("components must be a list of 2 to 5 items");
        int charts = 0;
        for (JsonNode c : components) {
            String type = c.path("type").asText("");
            Shape shape = RESULT_TYPES.get(type);
            if (shape == null) return Optional.of("unknown component type");
            Set<String> allowed = new HashSet<>(shape.required());
            allowed.addAll(shape.optional());
            allowed.add("type");
            if (!onlyKeys(c, allowed)) return Optional.of(type + " allows only: " + allowed);
            for (String key : shape.required())
                if (!c.hasNonNull(key)) return Optional.of(type + " needs " + key);
            if (c.has("text")) {
                String problem = text(c.get("text"), type.equals("Headline") ? 90 : 220);
                if (problem != null) return Optional.of(type + " text " + problem);
            }
            for (String key : new String[] {"option", "first", "second", "highlight"})
                if (c.has(key) && (!c.get(key).isInt() || c.get(key).asInt() < 1 || c.get(key).asInt() > options))
                    return Optional.of(key + " must be an option number from 1 to " + options);
            if (type.equals("Chart")) {
                charts++;
                if (!CHARTS.contains(c.path("style").asText())) return Optional.of("Chart style must be bars, donut or podium");
            }
        }
        return charts == 1 ? Optional.empty() : Optional.of("include exactly one Chart");
    }

    public static Optional<String> recapProblem(JsonNode screen, int votes) {
        if (!onlyKeys(screen, Set.of("headline", "lines", "closing"))) return Optional.of("allowed keys: headline, lines, closing");
        String problem = text(screen.get("headline"), 90);
        if (problem != null) return Optional.of("headline " + problem);
        problem = text(screen.get("closing"), 160);
        if (problem != null) return Optional.of("closing " + problem);
        JsonNode lines = screen.path("lines");
        if (!lines.isArray() || lines.size() != votes) return Optional.of("lines must have exactly " + votes + " entries");
        for (int i = 0; i < votes; i++) {
            JsonNode line = lines.get(i);
            if (!onlyKeys(line, Set.of("vote", "text")) || !line.path("vote").isInt() || line.path("vote").asInt() != i + 1)
                return Optional.of("each line is {vote, text}, in vote order");
            problem = text(line.get("text"), 130);
            if (problem != null) return Optional.of("line text " + problem);
        }
        return Optional.empty();
    }

    /**
     * The claims about the figures that code can check by their wording: a majority needs more than half
     * the votes, and a tie needs the two leading options to be equal. Other readings are not verified.
     */
    public static Optional<String> claimProblem(String text, ResultsService.Results results) {
        int[] top = top(results);
        if (!hasMajority(results) && claimsMajority(text, results))
            return Optional.of(NO_MAJORITY);
        if (top[0] != top[1] && (TIE.matcher(text).find() || TIE_FR.matcher(text).find()))
            return Optional.of("the two leading options are not tied, so do not claim a tie or an even split");
        return Optional.empty();
    }

    private static final String NO_MAJORITY = "no option has more than half the votes, so do not write \"most\", "
            + "\"mostly\", \"majority\" or claim dominance; say the option leads or is the most common answer";

    /**
     * The recap's lines are each held to their own vote. Its headline and closing speak about all the votes,
     * so they may claim a majority only when every vote had one. Call it after recapProblem has passed.
     */
    public static Optional<String> recapClaimProblem(JsonNode screen, List<ResultsService.Results> voted) {
        for (int i = 0; i < voted.size(); i++) {
            Optional<String> problem = claimProblem(screen.path("lines").path(i).path("text").asText(), voted.get(i));
            if (problem.isPresent()) return Optional.of("line " + (i + 1) + ": " + problem.get());
        }
        if (voted.stream().allMatch(ScreenCatalog::hasMajority)) return Optional.empty();
        for (String part : new String[] {"headline", "closing"}) {
            String words = screen.path(part).asText();
            if (voted.stream().anyMatch(r -> !hasMajority(r) && claimsMajority(words, r)))
                return Optional.of(part + ": " + NO_MAJORITY);
        }
        return Optional.empty();
    }

    private static boolean hasMajority(ResultsService.Results results) {
        return top(results)[0] * 2 > results.total();
    }

    /** An option quoted word for word is not a claim: one of them may well begin "Mostly". */
    private static boolean claimsMajority(String text, ResultsService.Results results) {
        String words = text;
        for (var line : results.results())
            words = Pattern.compile("(?<!\\p{L})" + Pattern.quote(line.option()) + "(?!\\p{L})",
                    Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(words).replaceAll("this answer");
        // each text is checked as its own sentence, quotes aside
        String bare = words.replaceAll("[\"“”‘«»]", "").strip();
        return MAJORITY.matcher(bare).find() || MAJORITY_FR.matcher(bare).find();
    }

    /** What the numbers say, computed here so the model does not have to work it out. */
    public static String shape(ResultsService.Results results) {
        int[] top = top(results);
        if (top[0] == top[1]) return "the leading options are tied";
        if (top[0] * 2 > results.total()) return "one option has a majority";
        String size = top[0] * 2 == results.total() ? "exactly half the votes" : "less than half the votes";
        boolean close = (top[0] - top[1]) * 10 <= results.total();
        return "one option leads with " + size + (close ? ", only narrowly" : ", clearly ahead of the next") + "; this is not a tie";
    }

    private static int[] top(ResultsService.Results results) {
        int[] sorted = results.results().stream().mapToInt(ResultsService.Line::votes).sorted().toArray();
        return new int[] {sorted[sorted.length - 1], sorted.length > 1 ? sorted[sorted.length - 2] : 0};
    }

    private static boolean onlyKeys(JsonNode node, Set<String> allowed) {
        if (node == null || !node.isObject()) return false;
        var names = node.fieldNames();
        while (names.hasNext()) if (!allowed.contains(names.next())) return false;
        return true;
    }

    private static boolean statesFigures(String text) {
        String words = NAMES.matcher(text).replaceAll("");
        return FIGURES.matcher(words).find() || SPELLED.matcher(words).find() || SPELLED_FR.matcher(words).find();
    }

    /** Model-written words on a shared screen: short, with no figures of its own. Blank is allowed. */
    static String wordingProblem(String text, int max) {
        if (text.length() > max) return "is too long (max " + max + " characters)";
        return statesFigures(text) ? "must not state counts or percentages, in digits or in words" : null;
    }

    private static String text(JsonNode node, int max) {
        if (node == null || !node.isTextual() || node.asText().isBlank()) return "is required";
        if (node.asText().length() > max) return "is too long (max " + max + " characters)";
        return statesFigures(node.asText())
                ? "must not state counts or percentages, in digits or in words; the app shows the numbers" : null;
    }

    private ScreenCatalog() {}
}
