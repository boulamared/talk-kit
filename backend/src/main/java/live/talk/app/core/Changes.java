package live.talk.app.core;

import java.util.concurrent.atomic.AtomicLong;
import org.springframework.stereotype.Component;

/** Version counter for public data; the live stream pushes a new snapshot when it moves. */
@Component
public class Changes {
    private final AtomicLong version = new AtomicLong();

    public void bump() {
        version.incrementAndGet();
    }

    public long version() {
        return version.get();
    }
}
