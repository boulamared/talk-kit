package live.talk.app.web;

import java.util.List;
import java.util.Map;
import live.talk.app.agent.AgentService;
import live.talk.app.services.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api")
public class ApiController {
    public record VoteRequest(int option) {}

    public record QuestionRequest(String text) {}

    public record PaymentRequest(String invoiceId) {}


    private final PollService polls;
    private final QuestionService questions;
    private final ResultsService results;
    private final InvoiceService invoices;
    private final PendingActions pending;
    private final StreamHub hub;
    private final AgentService agent;

    public ApiController(PollService polls, QuestionService questions, ResultsService results, InvoiceService invoices,
                         PendingActions pending, StreamHub hub, AgentService agent) {
        this.polls = polls;
        this.questions = questions;
        this.results = results;
        this.invoices = invoices;
        this.pending = pending;
        this.hub = hub;
        this.agent = agent;
    }

    @GetMapping("/session")
    Map<String, Object> session() {
        return Map.of("agent", agent.enabled(), "hosted", agent.hosted());
    }

    @GetMapping("/polls")
    List<PollService.Poll> polls() {
        return polls.all();
    }

    @GetMapping("/stream")
    SseEmitter stream(@CookieValue(name = DoorCookies.DOOR, required = false) String door,
                      @CookieValue(name = DoorCookies.STAGE, required = false) String stage) {
        return hub.connect(door, stage);
    }

    @GetMapping("/state")
    StreamHub.Snapshot state() {
        return hub.snapshot();
    }

    @GetMapping("/results/{pollId}")
    ResultsService.Results results(@PathVariable String pollId) {
        return results.compute(pollId);
    }

    @GetMapping("/invoices/{id}")
    InvoiceService.Explanation invoice(@RequestAttribute(SessionFilter.SESSION) String session, @PathVariable String id) {
        return invoices.view(session, id);
    }

    // Buttons use the same propose -> confirm path as the agent, and work without the model.

    @PostMapping("/propose/vote")
    PendingActions.Offer vote(@RequestAttribute(SessionFilter.SESSION) String session, @RequestBody VoteRequest body) {
        return pending.offer(session, polls.propose(body.option()));
    }

    @PostMapping("/propose/question")
    PendingActions.Offer question(@RequestAttribute(SessionFilter.SESSION) String session, @RequestBody QuestionRequest body) {
        return pending.offer(session, questions.propose(session, body.text()));
    }

    @PostMapping("/propose/payment")
    PendingActions.Offer payment(@RequestAttribute(SessionFilter.SESSION) String session, @RequestBody PaymentRequest body) {
        return pending.offer(session, invoices.propose(session, body.invoiceId()));
    }

    @PostMapping("/confirm/{id}")
    Map<String, String> confirm(@RequestAttribute(SessionFilter.SESSION) String session, @PathVariable String id) {
        return Map.of("message", pending.confirm(session, id));
    }

    @PostMapping("/cancel/{id}")
    Map<String, String> cancel(@RequestAttribute(SessionFilter.SESSION) String session, @PathVariable String id) {
        pending.cancel(session, id);
        return Map.of("message", "Cancelled. Nothing was recorded.");
    }
}
