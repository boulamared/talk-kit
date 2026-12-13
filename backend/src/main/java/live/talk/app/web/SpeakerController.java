package live.talk.app.web;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Map;
import live.talk.app.a2ui.A2uiSchema;
import live.talk.app.a2ui.Cards;
import live.talk.app.agent.AskTheDeck;
import live.talk.app.agent.OpinionDesk;
import live.talk.app.agent.UsageDesk;
import live.talk.app.core.AppProps;
import live.talk.app.core.RuleException;
import live.talk.app.services.DeckService;
import live.talk.app.services.DoorService;
import live.talk.app.services.InvoiceService;
import live.talk.app.services.Opinions;
import live.talk.app.services.PollService;
import live.talk.app.services.Applications;
import live.talk.app.services.QuestionService;
import live.talk.app.services.Signups;
import org.springframework.http.ResponseEntity;
import live.talk.app.services.SpeakerNotes;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** Poll control and question inbox, protected by the speaker key. */
@RestController
@RequestMapping("/api/speaker")
public class SpeakerController {
    public record PollRequest(String pollId, boolean open) {}

    public record ResetRequest(String pollId) {}

    public record PickRequest(long questionId, boolean picked) {}

    public record SwitchRequest(boolean on) {}

    /** The speaker's view of the open question: the state, every raw answer, and the sorted draft. */
    public record OpinionView(Opinions.State state, List<Opinions.Entry> answers, OpinionDesk.Board draft, boolean shown) {}

    /** The speaker's view of the usage slide: the draft with what went unanswered, and the card exactly as it would show. */
    public record UsageView(UsageDesk.Board draft, com.fasterxml.jackson.databind.JsonNode preview, boolean shown) {}

    public record DeckRequest(int slide, int step, String view, String by) {}

    private final AppProps props;
    private final RateLimiter limiter;
    private final PollService polls;
    private final QuestionService questions;
    private final DeckService deck;

    private final AskTheDeck asks;
    private final Cards cards;
    private final A2uiSchema schema;

    private final DoorService doors;
    private final SpeakerNotes notes;
    private final Applications applications;
    private final Signups signups;
    private final Opinions opinions;
    private final OpinionDesk opinionDesk;
    private final UsageDesk usageDesk;
    private final live.talk.app.services.Shop shop;
    private final InvoiceService invoices;
    private final live.talk.app.programme.ProgrammeService programme;
    private final live.talk.app.programme.SheetSync sheet;
    private final live.talk.app.programme.SheetOutbox outbox;
    private final live.talk.app.agent.LionPredictor lion;
    private final live.talk.app.agent.CommandCenter center;
    private final live.talk.app.agent.Fleet fleet;
    private final A2uiController a2ui;

    public SpeakerController(AppProps props, RateLimiter limiter, PollService polls, QuestionService questions, DeckService deck,
                             AskTheDeck asks, Cards cards, A2uiSchema schema, DoorService doors,
                             SpeakerNotes notes, Applications applications, Signups signups,
                             Opinions opinions, OpinionDesk opinionDesk, InvoiceService invoices,
                             live.talk.app.programme.ProgrammeService programme, live.talk.app.programme.SheetSync sheet,
                             live.talk.app.programme.SheetOutbox outbox, UsageDesk usageDesk,
                             live.talk.app.services.Shop shop, live.talk.app.agent.LionPredictor lion,
                             live.talk.app.agent.CommandCenter center, live.talk.app.agent.Fleet fleet, A2uiController a2ui) {
        this.a2ui = a2ui;
        this.fleet = fleet;
        this.center = center;
        this.lion = lion;
        this.shop = shop;
        this.usageDesk = usageDesk;
        this.programme = programme;
        this.outbox = outbox;
        this.sheet = sheet;
        this.invoices = invoices;
        this.opinions = opinions;
        this.opinionDesk = opinionDesk;
        this.applications = applications;
        this.signups = signups;
        this.doors = doors;
        this.notes = notes;
        this.asks = asks;
        this.cards = cards;
        this.schema = schema;
        this.deck = deck;
        this.props = props;
        this.limiter = limiter;
        this.polls = polls;
        this.questions = questions;
    }

    private static String stagePass() {
        if (!(org.springframework.web.context.request.RequestContextHolder.getRequestAttributes()
                instanceof org.springframework.web.context.request.ServletRequestAttributes attributes)) return null;
        jakarta.servlet.http.Cookie[] cookies = attributes.getRequest().getCookies();
        if (cookies == null) return null;
        for (jakarta.servlet.http.Cookie cookie : cookies) if (DoorCookies.STAGE.equals(cookie.getName())) return cookie.getValue();
        return null;
    }

    private void authorize(String key, String ip) {
        String expected = props.speakerKey();
        boolean ok = expected != null && !expected.isBlank() && key != null
                && MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), key.getBytes(StandardCharsets.UTF_8));
        if (ok) return;
        // the doors and the slides go together: while the doors are open, the browser where the speaker typed the key
        // (it holds the speaker's pass, a signed cookie) needs no key. The audience's pass never counts here
        if ((key == null || key.isBlank()) && doors.door().open() && doors.isStagePass(stagePass())) return;
        if (!limiter.allow("speaker-fail:" + ip, 10)) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
        throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Wrong speaker key.");
    }

    @GetMapping("/questions")
    List<QuestionService.Question> questions(@RequestHeader(value = "X-Speaker-Key", required = false) String key,
                                             @RequestAttribute(SessionFilter.CLIENT_IP) String ip) {
        authorize(key, ip);
        return questions.inbox();
    }

    @GetMapping("/opinions")
    OpinionView opinionView(@RequestHeader(value = "X-Speaker-Key", required = false) String key,
                            @RequestAttribute(SessionFilter.CLIENT_IP) String ip) {
        authorize(key, ip);
        return new OpinionView(opinions.state(), opinions.all(), opinionDesk.draft(), opinionDesk.shown());
    }

    @GetMapping("/usage")
    UsageView usageView(@RequestHeader(value = "X-Speaker-Key", required = false) String key,
                        @RequestAttribute(SessionFilter.CLIENT_IP) String ip) {
        authorize(key, ip);
        return usage();
    }

    /** The companion reads the night's usage and drafts the slide; nothing shows until the speaker says so. */
    @PostMapping("/usage/read")
    UsageView usageRead(@RequestHeader(value = "X-Speaker-Key", required = false) String key,
                        @RequestAttribute(SessionFilter.CLIENT_IP) String ip) {
        authorize(key, ip);
        usageDesk.start();
        return usage();
    }

    @PostMapping("/usage/show")
    UsageView usageShow(@RequestHeader(value = "X-Speaker-Key", required = false) String key,
                        @RequestAttribute(SessionFilter.CLIENT_IP) String ip, @RequestBody SwitchRequest body) {
        authorize(key, ip);
        usageDesk.show(body.on());
        return usage();
    }

    public record CommandRequest(String message) {}

    public record SettleRequest(String verb, String offerId) {}

    /** The agents in the room and what each is doing, for the fleet screen. No message or session id is in it. */
    @GetMapping("/fleet")
    live.talk.app.agent.Fleet.View fleet(@RequestHeader(value = "X-Speaker-Key", required = false) String key,
                                         @RequestAttribute(SessionFilter.CLIENT_IP) String ip) {
        authorize(key, ip);
        return fleet.view();
    }

    /** The command center: the speaker types a message, and the agent runs it while the big screen draws every step. */
    @PostMapping("/command")
    Map<String, Boolean> command(@RequestHeader(value = "X-Speaker-Key", required = false) String key,
                                 @RequestAttribute(SessionFilter.CLIENT_IP) String ip, @RequestBody CommandRequest body) {
        authorize(key, ip);
        center.start(body.message());
        return Map.of("ok", true);
    }

    /** The human tap on the stage: confirm or cancel what the agent proposed. */
    @PostMapping("/command/settle")
    Map<String, Boolean> commandSettle(@RequestHeader(value = "X-Speaker-Key", required = false) String key,
                                       @RequestAttribute(SessionFilter.CLIENT_IP) String ip, @RequestBody SettleRequest body) {
        authorize(key, ip);
        if (body.verb() == null || !body.verb().matches("confirm|cancel") || body.offerId() == null || body.offerId().length() > 200)
            throw new RuleException("Confirm or cancel.");
        center.settle(body.verb(), body.offerId());
        return Map.of("ok", true);
    }

    /** A tap on a screen of the answer (a game square, a button on a card): the app carries it out, as it does on a phone. */
    @PostMapping("/command/action")
    Map<String, Boolean> commandAction(@RequestHeader(value = "X-Speaker-Key", required = false) String key,
                                       @RequestAttribute(SessionFilter.CLIENT_IP) String ip, @RequestBody JsonNode body) {
        authorize(key, ip);
        String name = body.path("action").path("name").asText();
        String offerId = body.path("action").path("context").path("offerId").asText("");
        // the agent's own proposal waits for this tap: the command center settles it and tells the screen, step by step.
        // A confirm on a card the answer's own buttons made (Pay, Checkout) is carried out like on a phone, receipt and all
        if (name.matches("confirm|cancel|decline") && center.waiting() && !offerId.isEmpty()) {
            center.settle(name.equals("confirm") ? "confirm" : "cancel", offerId);
            return Map.of("ok", true);
        }
        // read before the tap uses it up
        var confirmed = name.equals("confirm") ? center.offered() : null;
        long began = System.nanoTime();
        A2uiController.Reply reply = a2ui.demo(live.talk.app.agent.CommandCenter.SESSION, body);
        center.apply(name, confirmed, reply.messages(), reply.mood(), (System.nanoTime() - began) / 1_000_000);
        return Map.of("ok", true);
    }

    @PostMapping("/command/clear")
    Map<String, Boolean> commandClear(@RequestHeader(value = "X-Speaker-Key", required = false) String key,
                                      @RequestAttribute(SessionFilter.CLIENT_IP) String ip) {
        authorize(key, ip);
        center.clear();
        return Map.of("ok", true);
    }

    /** Forgets the night's usage, after a rehearsal. */
    @PostMapping("/usage/clear")
    UsageView usageClear(@RequestHeader(value = "X-Speaker-Key", required = false) String key,
                         @RequestAttribute(SessionFilter.CLIENT_IP) String ip) {
        authorize(key, ip);
        usageDesk.reset(true);
        return usage();
    }

    private UsageView usage() {
        UsageDesk.Board draft = usageDesk.draft();
        boolean ready = draft != null && "ready".equals(draft.status());
        return new UsageView(draft, ready ? cards.stageUsage("usage-preview", draft).create() : null, usageDesk.shown());
    }

    @PostMapping("/opinions/open")
    Map<String, Boolean> opinionsOpen(@RequestHeader(value = "X-Speaker-Key", required = false) String key,
                                      @RequestAttribute(SessionFilter.CLIENT_IP) String ip, @RequestBody SwitchRequest body) {
        authorize(key, ip);
        opinions.setOpen(body.on());
        return Map.of("ok", true);
    }

    @PostMapping("/opinions/sort")
    Map<String, Boolean> opinionsSort(@RequestHeader(value = "X-Speaker-Key", required = false) String key,
                                      @RequestAttribute(SessionFilter.CLIENT_IP) String ip) {
        authorize(key, ip);
        opinionDesk.start();
        return Map.of("ok", true);
    }

    @PostMapping("/opinions/show")
    Map<String, Boolean> opinionsShow(@RequestHeader(value = "X-Speaker-Key", required = false) String key,
                                      @RequestAttribute(SessionFilter.CLIENT_IP) String ip, @RequestBody SwitchRequest body) {
        authorize(key, ip);
        opinionDesk.show(body.on());
        return Map.of("ok", true);
    }

    @PostMapping("/opinions/clear")
    Map<String, Boolean> opinionsClear(@RequestHeader(value = "X-Speaker-Key", required = false) String key,
                                       @RequestAttribute(SessionFilter.CLIENT_IP) String ip) {
        authorize(key, ip);
        opinions.setOpen(false);
        opinions.clear();
        opinionDesk.reset();
        return Map.of("ok", true);
    }

    @PostMapping("/questions/pick")
    Map<String, Boolean> pick(@RequestHeader(value = "X-Speaker-Key", required = false) String key,
                              @RequestAttribute(SessionFilter.CLIENT_IP) String ip, @RequestBody PickRequest body) {
        authorize(key, ip);
        questions.pick(body.questionId(), body.picked());
        return Map.of("ok", true);
    }

    @PostMapping("/poll")
    Map<String, Boolean> poll(@RequestHeader(value = "X-Speaker-Key", required = false) String key,
                              @RequestAttribute(SessionFilter.CLIENT_IP) String ip, @RequestBody PollRequest body) {
        authorize(key, ip);
        polls.show(body.pollId(), body.open());
        return Map.of("ok", true);
    }

    @PostMapping("/deck")
    Map<String, Boolean> deck(@RequestHeader(value = "X-Speaker-Key", required = false) String key,
                              @RequestAttribute(SessionFilter.CLIENT_IP) String ip, @RequestBody DeckRequest body) {
        authorize(key, ip);
        deck.move(body.slide(), body.step(), body.view(), body.by());
        return Map.of("ok", true);
    }

    public record JoinRequest(boolean show) {}

    @PostMapping("/join")
    Map<String, Boolean> join(@RequestHeader(value = "X-Speaker-Key", required = false) String key,
                              @RequestAttribute(SessionFilter.CLIENT_IP) String ip, @RequestBody JoinRequest body) {
        authorize(key, ip);
        deck.showJoin(body.show());
        return Map.of("ok", true);
    }

    @GetMapping("/notes")
    List<String> notes(@RequestHeader(value = "X-Speaker-Key", required = false) String key,
                       @RequestAttribute(SessionFilter.CLIENT_IP) String ip) {
        authorize(key, ip);
        return notes.all();
    }

    /** The slides themselves: no one sees them before the speaker opens them (see authorize). */
    @GetMapping("/slides")
    Map<String, String> slides(@RequestHeader(value = "X-Speaker-Key", required = false) String key,
                               @RequestAttribute(SessionFilter.CLIENT_IP) String ip) {
        authorize(key, ip);
        return Map.of("html", notes.slides(), "fr", notes.slidesFr());
    }


    /** Who applied: the file's name, size, message and when it will be deleted. The files themselves are separate. */
    @GetMapping("/applications")
    List<Applications.Entry> applications(@RequestHeader(value = "X-Speaker-Key", required = false) String key,
                                          @RequestAttribute(SessionFilter.CLIENT_IP) String ip) {
        authorize(key, ip);
        return applications.list();
    }

    /** Always a download, never shown in the page, and never run as anything. */
    @GetMapping("/applications/{id:[A-Z0-9-]+}/file")
    ResponseEntity<byte[]> applicationFile(@RequestHeader(value = "X-Speaker-Key", required = false) String key,
                                           @RequestAttribute(SessionFilter.CLIENT_IP) String ip, @PathVariable String id) {
        authorize(key, ip);
        Applications.Stored stored = applications.file(id).orElseThrow(() -> new RuleException("That application is gone."));
        return ResponseEntity.ok().header("Content-Type", "application/octet-stream")
                .header("Content-Disposition", "attachment; filename=\"" + stored.entry().id() + "-" + stored.entry().fileName() + "\"")
                .header("X-Content-Type-Options", "nosniff").body(stored.bytes());
    }

    @PostMapping("/applications/{id:[A-Z0-9-]+}/delete")
    Map<String, Boolean> deleteApplication(@RequestHeader(value = "X-Speaker-Key", required = false) String key,
                                           @RequestAttribute(SessionFilter.CLIENT_IP) String ip, @PathVariable String id) {
        authorize(key, ip);
        return Map.of("ok", applications.delete(id));
    }

    /** Places taken per workshop, whether the ops sheet is set up, and how many reservations, meeting requests and CVs have not reached it yet. */
    public record Reservations(List<live.talk.app.programme.ProgrammeService.Count> workshops, boolean sheet, int waiting, String channel) {}

    @GetMapping("/reservations")
    Reservations reservations(@RequestHeader(value = "X-Speaker-Key", required = false) String key,
                              @RequestAttribute(SessionFilter.CLIENT_IP) String ip) {
        authorize(key, ip);
        return new Reservations(programme.counts(), sheet.enabled(), programme.waiting() + outbox.waiting(), sheet.channel());
    }

    /** How many people each talk has. Only counts. */
    @GetMapping("/signups")
    List<Signups.Count> signups(@RequestHeader(value = "X-Speaker-Key", required = false) String key,
                                @RequestAttribute(SessionFilter.CLIENT_IP) String ip) {
        authorize(key, ip);
        return signups.counts();
    }

    public record DoorRequest(boolean open) {}

    @GetMapping("/door")
    DoorService.Door door(@RequestHeader(value = "X-Speaker-Key", required = false) String key,
                          @RequestAttribute(SessionFilter.CLIENT_IP) String ip) {
        authorize(key, ip);
        return doors.door();
    }

    @PostMapping("/door")
    DoorService.Door door(@RequestHeader(value = "X-Speaker-Key", required = false) String key,
                          @RequestAttribute(SessionFilter.CLIENT_IP) String ip, @RequestBody DoorRequest body) {
        authorize(key, ip);
        requireLock();
        doors.setOpen(body.open());
        return doors.door();
    }

    @PostMapping("/door/code")
    DoorService.Door newCode(@RequestHeader(value = "X-Speaker-Key", required = false) String key,
                             @RequestAttribute(SessionFilter.CLIENT_IP) String ip) {
        authorize(key, ip);
        requireLock();
        doors.newCode();
        return doors.door();
    }

    private void requireLock() {
        if (!doors.locked()) throw new RuleException("The event lock is off on this server.");
    }

    public record AskRequest(long questionId) {}

    public record ShowRequest(String draftId) {}

    /** The speaker's private view: the draft and the exact surface the big screen would get. */
    public record DraftView(AskTheDeck.Draft draft, JsonNode preview, boolean onScreen) {}

    @GetMapping("/slide")
    DraftView slide(@RequestHeader(value = "X-Speaker-Key", required = false) String key,
                    @RequestAttribute(SessionFilter.CLIENT_IP) String ip) {
        authorize(key, ip);
        return view();
    }

    @PostMapping("/slide")
    DraftView draft(@RequestHeader(value = "X-Speaker-Key", required = false) String key,
                    @RequestAttribute(SessionFilter.CLIENT_IP) String ip, @RequestBody AskRequest body) {
        authorize(key, ip);
        asks.start(body.questionId());
        return view();
    }

    @PostMapping("/slide/show")
    DraftView show(@RequestHeader(value = "X-Speaker-Key", required = false) String key,
                   @RequestAttribute(SessionFilter.CLIENT_IP) String ip, @RequestBody ShowRequest body) {
        authorize(key, ip);
        // nothing reaches the big screen unless it passes the catalog check
        AskTheDeck.Draft draft = asks.draft();
        if (draft != null && draft.status().equals("ready")
                && !schema.problemsToStage(cards.askedSlide(draft).create()).isEmpty())
            throw new RuleException("That draft failed the catalog check, so it cannot be shown.");
        asks.show(body.draftId());
        return view();
    }

    @PostMapping("/slide/hide")
    DraftView hide(@RequestHeader(value = "X-Speaker-Key", required = false) String key,
                   @RequestAttribute(SessionFilter.CLIENT_IP) String ip) {
        authorize(key, ip);
        asks.hide();
        return view();
    }

    @PostMapping("/slide/discard")
    DraftView discard(@RequestHeader(value = "X-Speaker-Key", required = false) String key,
                      @RequestAttribute(SessionFilter.CLIENT_IP) String ip) {
        authorize(key, ip);
        asks.discard();
        return view();
    }

    private DraftView view() {
        AskTheDeck.Draft draft = asks.draft();
        boolean ready = draft != null && draft.status().equals("ready");
        AskTheDeck.Draft shown = asks.shown();
        return new DraftView(draft, ready ? cards.askedSlide(draft).create() : null,
                shown != null && draft != null && shown.id().equals(draft.id()));
    }

    /**
     * Starts the whole talk over: the slides go back to the cover and forget what the room has seen, every vote,
     * answer, question, demo payment, demo store order and the night's usage is deleted, and nothing stays on the big screen. Applications and
     * sign-ups are real people's, so they stay.
     */
    @PostMapping("/reset-all")
    public Map<String, Boolean> resetAll(@RequestHeader(value = "X-Speaker-Key", required = false) String key,
                                  @RequestAttribute(SessionFilter.CLIENT_IP) String ip) {
        authorize(key, ip);
        polls.resetAll();
        lion.clear();
        center.clear();
        fleet.clear();
        opinions.setOpen(false);
        opinions.clear();
        opinionDesk.reset();
        usageDesk.reset(true);
        questions.clearAll();
        asks.discard();
        invoices.clearPayments();
        shop.clearAll();
        deck.move(0, 0, "slide", "reset");
        return Map.of("ok", true);
    }

    @PostMapping("/reset")
    Map<String, Boolean> reset(@RequestHeader(value = "X-Speaker-Key", required = false) String key,
                               @RequestAttribute(SessionFilter.CLIENT_IP) String ip, @RequestBody ResetRequest body) {
        authorize(key, ip);
        polls.reset(body.pollId());
        return Map.of("ok", true);
    }
}
