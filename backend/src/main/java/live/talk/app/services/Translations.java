package live.talk.app.services;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;

/**
 * The phone's text in French and Arabic, keyed by the English text it replaces. The big screen stays in the
 * speaker's language; each phone shows what it receives in the language its owner picked.
 *
 * Two sets. The common set (the app's own words, the cards, the programme) is sent whole to any phone. The talk's
 * set (slides, votes, topics) is never sent whole: a phone asks for the texts it already has, so a translation
 * can never tell it anything the big screen has not shown.
 */
@Service
public class Translations {
    public static final Set<String> LANGUAGES = Set.of("fr", "ar");
    private static final String SEPARATOR = " · ";

    private final Map<String, Map<String, String>> common = new LinkedHashMap<>();
    private final Map<String, Map<String, String>> talk = new LinkedHashMap<>();

    public Translations(ObjectMapper json) throws IOException {
        for (String lang : LANGUAGES) {
            common.put(lang, load(json, "i18n/common." + lang + ".json"));
            talk.put(lang, load(json, "i18n/talk." + lang + ".json"));
        }
    }

    private static Map<String, String> load(ObjectMapper json, String path) throws IOException {
        try (InputStream in = Translations.class.getClassLoader().getResourceAsStream(path)) {
            if (in == null) return Map.of();
            Map<String, String> all = json.readValue(in, new TypeReference<LinkedHashMap<String, String>>() {});
            Map<String, String> kept = new LinkedHashMap<>();
            all.forEach((english, translated) -> {
                // keys starting with "$" are comments for whoever edits the file
                if (!english.startsWith("$") && translated != null && !translated.isBlank()) kept.put(normal(english), translated);
            });
            return kept;
        }
    }

    /** The app's own words, the cards and the programme, for a phone to keep. Keys may hold {n} or {*}. */
    public Map<String, String> common(String lang) {
        return common.getOrDefault(lang, Map.of());
    }

    /**
     * Translations of texts the phone already shows. A text made of pieces joined by " · " is translated piece by
     * piece, the longest run of pieces that has a translation first: "Go deeper · How interfaces changed" is two
     * pieces, "DemoConf · 12 December 2026" is one. Texts with no translation at all are left out.
     */
    public Map<String, String> lookup(String lang, List<String> texts) {
        Map<String, String> found = new LinkedHashMap<>();
        if (!LANGUAGES.contains(lang)) return found;
        for (String text : texts) {
            String[] parts = normal(text).split(" · ", -1);
            StringBuilder out = new StringBuilder();
            boolean any = false;
            for (int i = 0; i < parts.length; ) {
                int end = parts.length;
                String translated = null;
                for (; end > i; end--) {
                    translated = one(lang, String.join(SEPARATOR, java.util.Arrays.copyOfRange(parts, i, end)));
                    if (translated != null) break;
                }
                if (out.length() > 0) out.append(SEPARATOR);
                if (translated != null) { out.append(translated); any = true; i = end; }
                else out.append(parts[i++]);
            }
            if (any) found.put(text, out.toString());
        }
        return found;
    }

    private String one(String lang, String text) {
        String translated = talk.get(lang).get(text);
        return translated != null ? translated : common.get(lang).get(text);
    }

    /** Spaces as the screen shows them. */
    static String normal(String text) {
        return text.strip().replaceAll("\\s+", " ");
    }

    /** How many English texts each set covers, for the tests. */
    public int size(String lang, boolean ofTheTalk) {
        return (ofTheTalk ? talk : common).getOrDefault(lang, Map.of()).size();
    }
}
