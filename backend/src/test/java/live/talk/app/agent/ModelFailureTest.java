package live.talk.app.agent;

import static org.assertj.core.api.Assertions.assertThat;

import dev.langchain4j.exception.RateLimitException;
import org.junit.jupiter.api.Test;

class ModelFailureTest {
    @Test
    void aBusyProviderIsWaitedForAsLongAsItAsksButNotForever() {
        assertThat(ModelFailure.retryAfterMillis(new RateLimitException("tokens per minute, try again in 1.2225s"))).isEqualTo(1722);
        assertThat(ModelFailure.retryAfterMillis(new RateLimitException("try again in 250ms"))).isEqualTo(750);
        assertThat(ModelFailure.retryAfterMillis(new RateLimitException("try again in 2m10s"))).isEqualTo(12_000);
        assertThat(ModelFailure.retryAfterMillis(new RateLimitException("slow down"))).isEqualTo(3_000);
        assertThat(ModelFailure.retryAfterMillis(new IllegalStateException("boom"))).isEqualTo(-1);
    }
}
