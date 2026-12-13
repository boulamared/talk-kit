package live.talk.app.services;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import live.talk.app.core.Pending;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = {"spring.datasource.url=jdbc:sqlite:target/test-limits.db", "app.agent.enabled=false"})
class LimitAndExpiryTest {
    @Autowired PendingActions pending;

    @Test
    void paymentLimitAndWallet() {
        assertThat(InvoiceService.limitRefusal(2001, 5000)).isEqualTo("Above the 2000 MAD limit.");
        assertThat(InvoiceService.limitRefusal(2000, 5000)).isNull();
        assertThat(InvoiceService.limitRefusal(501, 500)).contains("Not enough");
        assertThat(InvoiceService.limitRefusal(500, 500)).isNull();
    }

    @Test
    void pendingActionExpiresAfterTwoMinutes() {
        var offer = pending.offer("s", new Pending.Question("Will this expire after two minutes?"));
        pending.setClock(Clock.offset(Clock.systemUTC(), Duration.ofSeconds(121)));
        try {
            assertThatThrownBy(() -> pending.confirm("s", offer.id())).hasMessageContaining("expired");
        } finally {
            pending.setClock(Clock.systemUTC());
        }
    }
}
