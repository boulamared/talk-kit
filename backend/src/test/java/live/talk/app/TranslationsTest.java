package live.talk.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import live.talk.app.services.Translations;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/** The phone in French or Arabic, without the talk's text ever being sent whole. */
@SpringBootTest(properties = {"spring.datasource.url=jdbc:sqlite:target/test-i18n.db", "app.agent.enabled=false"})
class TranslationsTest {
    @Autowired Translations translations;

    @Test
    void theTalksTextIsOnlyGivenForTextsThePhoneAlreadyHas() {
        String question = "Do you know who Douglas Engelbart is?";
        assertThat(translations.common("fr")).doesNotContainKey(question);
        assertThat(translations.lookup("fr", List.of(question))).containsEntry(question, "Savez-vous qui est Douglas Engelbart ?");
        assertThat(translations.size("ar", true)).isGreaterThan(150);
    }

    @Test
    void piecesBetweenDotsAreTranslatedLongestFirst() {
        // "DemoConf · 12 December 2026" is one text of the talk, "Go deeper" one of the app's
        assertThat(translations.lookup("fr", List.of("Go deeper · How interfaces changed", "The plan · nothing known")))
                .containsEntry("Go deeper · How interfaces changed", "Aller plus loin · Comment les interfaces ont changé")
                .containsEntry("The plan · nothing known", "Le programme · nothing known");
        assertThat(translations.lookup("fr", List.of("DemoConf · 12 December 2026")).values())
                .containsExactly("DemoConf · 12 décembre 2026");
        assertThat(translations.lookup("fr", List.of("Nothing like this"))).isEmpty();
        assertThat(translations.lookup("de", List.of("The plan"))).isEmpty();
    }
}
