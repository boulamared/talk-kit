package live.talk.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import live.talk.app.agent.OpinionDesk;
import live.talk.app.core.RuleException;
import live.talk.app.services.Opinions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;

@SpringBootTest(properties = {"spring.datasource.url=jdbc:sqlite:target/test-opinions.db", "app.agent.enabled=false"})
class OpinionsTest {
    @Autowired Opinions opinions;
    @Autowired OpinionDesk desk;
    @Autowired JdbcClient db;

    String me = UUID.randomUUID().toString();

    @BeforeEach
    void clean() {
        db.sql("DELETE FROM opinion").update();
        opinions.setOpen(false);
        desk.reset();
    }

    @Test
    void answersOnlyWhileTheQuestionIsOpenAndAtMostTwoEach() {
        assertThatThrownBy(() -> opinions.propose(me, "Voice and agents everywhere")).isInstanceOf(RuleException.class)
                .hasMessageContaining("not open");
        opinions.setOpen(true);
        assertThatThrownBy(() -> opinions.propose(me, "short")).hasMessageContaining("a little more");
        opinions.commit(me, opinions.propose(me, "  Voice   and agents everywhere  "));
        opinions.commit(me, opinions.propose(me, "Screens that draw themselves"));
        assertThatThrownBy(() -> opinions.propose(me, "A third answer from me")).hasMessageContaining("already answered");
        assertThat(opinions.all()).extracting(Opinions.Entry::text).containsExactly("Voice and agents everywhere", "Screens that draw themselves");
    }

    @Test
    void nothingIsPublishedUntilTheSpeakerShowsIt() throws Exception {
        opinions.setOpen(true);
        opinions.commit(me, opinions.propose(me, "Voice and agents everywhere"));
        assertThatThrownBy(() -> desk.show(true)).hasMessageContaining("Sort the answers first");
        desk.start();
        for (int i = 0; i < 100 && !"ready".equals(desk.draft().status()); i++) Thread.sleep(50);
        assertThat(desk.draft().status()).isEqualTo("ready");
        assertThat(desk.board()).isNull();
        desk.show(true);
        assertThat(desk.board()).isNotNull();
        assertThat(desk.board().setAside()).isEmpty();
        desk.show(false);
        assertThat(desk.board()).isNull();
    }
}
