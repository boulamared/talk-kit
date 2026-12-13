package live.talk.app.services;

import live.talk.app.core.Changes;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import live.talk.app.core.RuleException;
import org.springframework.stereotype.Service;

/**
 * Where the talk is, so the big screen, the speaker's remote and the phones agree, and how much of each
 * slide has been on screen. Kept in memory. Going back to the very start of the cover forgets what was
 * seen, so a rehearsal does not count once the talk starts over.
 */
@Service
public class DeckService {
    /** view: slide, vote or recap. by: the screen that moved, so it can ignore its own echo. */
    public record Position(int slide, int step, String view, String by, long rev) {}

    private final Changes changes;
    private volatile Position position = new Position(0, 0, "slide", "", 0);

    public DeckService(Changes changes) {
        this.changes = changes;
    }

    private volatile boolean joinShown;

    /** Whether the big join code covers the slide, for people arriving in the middle of the talk. */
    public boolean joinShown() {
        return joinShown;
    }

    public synchronized void showJoin(boolean show) {
        joinShown = show;
        changes.bump();
    }

    private final Map<Integer, Integer> reached = new ConcurrentHashMap<>();

    /**
     * The most points revealed on a slide while it was on screen, or -1 if it never was. A slide after the one
     * on screen now counts as never shown, even if the speaker was ahead earlier (a rehearsal, a skip, or a
     * flip forward and back): the room hears about the slides up to where the talk is, and nothing after.
     */
    public int reached(int slide) {
        if (slide > position.slide()) return -1;
        return reached.getOrDefault(slide, -1);
    }

    public Position position() {
        return position;
    }

    public synchronized void move(int slide, int step, String view, String by) {
        if (slide < 0 || slide > 500 || step < 0 || step > 100 || view == null || !view.matches("slide|vote|recap|open|usage|questions|join|guard|command")
                || by == null || by.length() > 40) throw new RuleException("Unknown slide position.");
        if (slide == 0 && step == 0) reached.clear();
        reached.merge(slide, step, Math::max);
        joinShown = false;
        position = new Position(slide, step, view, by, position.rev() + 1);
        changes.bump();
    }
}
