package live.talk.app.web;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Fixed one-minute windows, in memory (single instance). */
@Component
public class RateLimiter {
    private record Window(long minute, int count) {}

    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    public boolean allow(String key, int perMinute) {
        long now = System.currentTimeMillis() / 60_000;
        return windows.compute(key, (k, w) -> w == null || w.minute() != now
                ? new Window(now, 1) : new Window(now, w.count() + 1)).count() <= perMinute;
    }

    @Scheduled(fixedDelay = 120_000)
    void purge() {
        long now = System.currentTimeMillis() / 60_000;
        windows.values().removeIf(w -> w.minute() < now);
    }
}
