package live.talk.app.services;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import live.talk.app.core.Trace;
import org.springframework.stereotype.Service;

/**
 * Developer jokes and excuses, from a short list written and checked by hand, so nothing unsafe can come out.
 * The model picks the kind and the language; the line itself comes from here.
 */
@Service
public class HumourService {
    public record Line(String kind, String language, String text) {}

    private static final List<String> JOKES_EN = List.of(
            "There are 10 kinds of people: those who understand binary and those who don't.",
            "A QA engineer walks into a bar. Orders 1 beer. Orders 0 beers. Orders -1 beers. Orders a lizard. The first real customer asks where the toilets are, and the bar catches fire.",
            "Why do programmers prefer dark mode? Because light attracts bugs.",
            "It works on my machine. Then we'll ship your machine.",
            "I would tell you a UDP joke, but you might not get it.",
            "The two hardest problems in computing: cache invalidation, naming things, and off-by-one errors.",
            "A Scrum Master's favourite exercise? Daily stand-up.",
            "Our sprint velocity is great. We just never say in which direction.",
            "An AI agent walks into a bar. It asks for the tools menu first.",
            "Weeks of coding can save you hours of planning.");
    private static final List<String> JOKES_FR = List.of(
            "Il y a 10 types de personnes : celles qui comprennent le binaire et les autres.",
            "Pourquoi les développeurs préfèrent le mode sombre ? Parce que la lumière attire les bugs.",
            "Ça marche sur ma machine. Alors on livre ta machine.",
            "Le sport préféré d'un Scrum Master ? Le daily stand-up.",
            "Des semaines de code peuvent vous faire gagner des heures de réflexion.",
            "Un agent IA entre dans un bar. Il demande d'abord la liste des outils.");
    private static final List<String> EXCUSES_EN = List.of(
            "It worked in staging.",
            "That's not a bug, it's an undocumented feature.",
            "The cache must be stale. Have you tried clearing it?",
            "Someone must have changed the config.",
            "It's a timezone issue.",
            "The ticket didn't say it had to work on Mondays.",
            "The AI wrote that part.",
            "It must be DNS. It's always DNS.",
            "I didn't touch that file. Well, not today.",
            "The tests passed. Locally. Once.");
    private static final List<String> EXCUSES_FR = List.of(
            "Ça marchait en recette.",
            "Ce n'est pas un bug, c'est une fonctionnalité non documentée.",
            "Le cache doit être périmé. Tu as essayé de le vider ?",
            "Quelqu'un a dû changer la config.",
            "C'est un problème de fuseau horaire.",
            "C'est l'IA qui a écrit cette partie.",
            "C'est forcément le DNS. C'est toujours le DNS.");

    private final Trace trace;

    public HumourService(Trace trace) {
        this.trace = trace;
    }

    /** kind: joke or excuse; anything else is a joke. French when asked, English otherwise. */
    public Line pick(String kind, String language) {
        boolean excuse = "excuse".equalsIgnoreCase(kind);
        boolean french = language != null && language.toLowerCase().startsWith("fr");
        List<String> list = excuse ? (french ? EXCUSES_FR : EXCUSES_EN) : (french ? JOKES_FR : JOKES_EN);
        trace.log("HumourService", excuse ? "dev_excuse" : "dev_joke", true);
        return new Line(excuse ? "excuse" : "joke", french ? "French" : "English",
                list.get(ThreadLocalRandom.current().nextInt(list.size())));
    }
}
