package live.talk.app.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import live.talk.app.core.RuleException;
import live.talk.app.services.TalkService;
import org.junit.jupiter.api.Test;

class SlideExplainerTest {
    private static TalkService.Slide slide(boolean complete) {
        return new TalkService.Slide(6, 29, "slide", "Chapter", "Title", List.of("17 taps."), complete, null, List.of(), null);
    }

    @Test
    void aFullRoomAskingCostsOneModelCall() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        var explainer = new SlideExplainer(source -> {
            calls.incrementAndGet();
            return new SlideExplainer.Explanation("It takes 17 taps.", "People give up.");
        }, () -> true, 5);
        try (var room = Executors.newVirtualThreadPerTaskExecutor()) {
            var answers = room.invokeAll(IntStream.range(0, 100)
                    .<java.util.concurrent.Callable<String>>mapToObj(i -> () -> explainer.explain(slide(true)).plain()).toList());
            for (var answer : answers) assertThat(answer.get()).isEqualTo("It takes 17 taps.");
        }
        assertThat(calls).hasValue(1);
    }

    @Test
    void anUnfinishedSlideIsNotExplainedAndAFailureCanBeRetried() {
        AtomicInteger calls = new AtomicInteger();
        var explainer = new SlideExplainer(source -> {
            if (calls.incrementAndGet() == 1) throw new IllegalStateException("down");
            return new SlideExplainer.Explanation("ok", "ok");
        }, () -> true, 5);
        assertThatThrownBy(() -> explainer.explain(slide(false))).isInstanceOf(RuleException.class);
        assertThat(calls).hasValue(0);
        assertThatThrownBy(() -> explainer.explain(slide(true))).isInstanceOf(RuleException.class);
        assertThat(explainer.explain(slide(true)).plain()).isEqualTo("ok");
    }

    @Test
    void numbersTheSlideNeverHadAreRefused() {
        assertThat(SlideExplainer.problem(new SlideExplainer.Explanation("17 taps", "fine"), "- 17 taps.")).isNull();
        for (String made : new String[] {"Saves 90% of time", "7 taps", "170 taps"})
            assertThat(SlideExplainer.problem(new SlideExplainer.Explanation(made, "fine"), "- 17 taps.")).as(made).isNotNull();
    }
}
