package live.talk.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import live.talk.app.core.Pending;
import live.talk.app.core.RuleException;
import live.talk.app.services.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;

@SpringBootTest(properties = {"spring.datasource.url=jdbc:sqlite:target/test-services.db", "app.agent.enabled=false"})
class ServicesTest {
    @Autowired PollService polls;
    @Autowired QuestionService questions;
    @Autowired ResultsService results;
    @Autowired InvoiceService invoices;
    @Autowired PendingActions pending;
    @Autowired JdbcClient db;

    String me, other;

    @BeforeEach
    void clean() {
        for (String table : new String[] {"vote", "poll_round", "question", "payment", "event"}) db.sql("DELETE FROM " + table).update();
        polls.show("v1", true);
        me = UUID.randomUUID().toString();
        other = UUID.randomUUID().toString();
    }

    private int total(String poll) {
        return results.compute(poll).total();
    }

    @Test
    void oneVotePerPersonPerRoundAndChangeAllowedWhileOpen() {
        polls.commit(me, polls.propose(1));
        polls.commit(me, polls.propose(1));
        polls.commit(me, polls.propose(3));
        assertThat(polls.counts("v1")).containsExactly(0, 0, 1, 0);
        polls.commit(other, polls.propose(3));
        assertThat(total("v1")).isEqualTo(2);
    }

    @Test
    void fiftyConcurrentConfirmationsCountOnce() throws Exception {
        Pending.Vote vote = polls.propose(2);
        try (var pool = Executors.newFixedThreadPool(16)) {
            pool.invokeAll(IntStream.range(0, 50).<java.util.concurrent.Callable<Void>>mapToObj(i -> () -> {
                polls.commit(me, vote);
                return null;
            }).toList());
        }
        assertThat(total("v1")).isEqualTo(1);
    }

    @Test
    void closedPollIsRefusedAtProposeAndAtCommit() {
        Pending.Vote proposed = polls.propose(1);
        polls.show("v1", false);
        assertThatThrownBy(() -> polls.propose(1)).isInstanceOf(RuleException.class);
        assertThatThrownBy(() -> polls.commit(me, proposed)).hasMessage("The vote is closed.");
        assertThat(total("v1")).isZero();
    }

    @Test
    void optionOutOfRangeAndNoPollAreRefused() {
        assertThatThrownBy(() -> polls.propose(0)).hasMessageContaining("between 1 and 4");
        assertThatThrownBy(() -> polls.propose(5)).hasMessageContaining("between 1 and 4");
        polls.show(null, true);
        assertThatThrownBy(() -> polls.propose(1)).hasMessage("No vote is open right now.");
    }

    @Test
    void resetStartsANewRoundAndStaleProposalsAreRefused() {
        Pending.Vote old = polls.propose(1);
        polls.commit(me, old);
        polls.reset("v1");
        assertThat(total("v1")).isZero();
        assertThatThrownBy(() -> polls.commit(me, old)).isInstanceOf(RuleException.class);
        polls.commit(me, polls.propose(2));
        assertThat(total("v1")).isEqualTo(1);
    }

    @Test
    void questionLengthLimits() {
        assertThatThrownBy(() -> questions.propose(me, "  short  ")).hasMessageContaining("too short");
        assertThatThrownBy(() -> questions.propose(me, "x".repeat(281))).hasMessageContaining("too long");
        assertThat(questions.propose(me, "x".repeat(280)).text()).hasSize(280);
    }

    @Test
    void onlyQuestionsTheSpeakerPicksCanReachTheScreen() {
        questions.commit(me, questions.propose(me, "Which model would you pick for a bank?"));
        questions.commit(me, questions.propose(me, "How long did this take to build?"));
        assertThat(questions.picked()).isEmpty();
        var chosen = questions.inbox().stream().filter(q -> q.text().startsWith("Which model")).findFirst().orElseThrow();
        questions.pick(chosen.id(), true);
        assertThat(questions.picked()).containsExactly("Which model would you pick for a bank?");
        assertThat(questions.inbox().stream().filter(q -> q.picked()).count()).isEqualTo(1);
        questions.pick(chosen.id(), false);
        assertThat(questions.picked()).isEmpty();
        assertThatThrownBy(() -> questions.pick(-1, true)).hasMessageContaining("no longer there");
    }

    @Test
    void threeQuestionsPerPersonEvenWhenProposedEarlier() {
        Pending.Question spare = questions.propose(me, "What about data residency in Morocco?");
        for (String q : new String[] {"How do you test agents before release?", "Who owns the incident when it fails?",
                "Does voice work well in Darija today?"}) questions.commit(me, questions.propose(me, q));
        assertThatThrownBy(() -> questions.commit(me, spare)).hasMessageContaining("Limit reached");
        assertThat(questions.count()).isEqualTo(3);
    }

    @Test
    void nearDuplicatesAreRejectedAcrossPeople() {
        questions.commit(me, questions.propose(me, "How do you stop prompt injection in production?"));
        assertThatThrownBy(() -> questions.propose(other, "how do you stop PROMPT injection in production??"))
                .hasMessageContaining("similar");
        questions.commit(me, questions.propose(me, "كيف تمنعون حقن الأوامر في الإنتاج؟"));
        assertThatThrownBy(() -> questions.propose(other, "كيف تمنعون حقن الأوامر في الإنتاج"))
                .hasMessageContaining("similar");
    }

    @Test
    void paymentOnceWithWalletPerSession() {
        assertThatThrownBy(() -> invoices.propose(me, "2026-09")).hasMessage("Already paid.");
        assertThatThrownBy(() -> invoices.propose(me, "2099-01")).hasMessage("Unknown invoice.");
        Pending.Payment payment = invoices.propose(me, "2026-10");
        invoices.commit(me, payment);
        assertThat(invoices.wallet(me)).isEqualTo(20);
        assertThatThrownBy(() -> invoices.commit(me, payment)).hasMessage("Already paid.");
        assertThat(invoices.wallet(other)).isEqualTo(500);
    }

    @Test
    void pendingIdIsBoundToSessionAndSingleUse() {
        var offer = pending.offer(me, polls.propose(1));
        assertThatThrownBy(() -> pending.confirm(other, offer.id())).isInstanceOf(RuleException.class);
        assertThatThrownBy(() -> pending.confirm(me, offer.id() + "x")).isInstanceOf(RuleException.class);
        assertThat(pending.confirm(me, offer.id())).startsWith("Recorded");
        assertThatThrownBy(() -> pending.confirm(me, offer.id())).isInstanceOf(RuleException.class);
    }

    @Test
    void summaryDescribesTheLeader() {
        polls.commit(me, polls.propose(2));
        assertThat(results.compute("v1").summary()).startsWith("1 vote. Most common").contains("(100%)").endsWith("A strong consensus.");
    }
}
