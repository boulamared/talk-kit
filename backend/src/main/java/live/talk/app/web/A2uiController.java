package live.talk.app.web;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import live.talk.app.a2ui.A2uiSchema;
import live.talk.app.a2ui.Cards;
import live.talk.app.a2ui.Surface;
import live.talk.app.agent.AgentService;
import live.talk.app.agent.SlideExplainer;
import live.talk.app.core.Pending;
import live.talk.app.core.RuleException;
import live.talk.app.services.*;
import org.springframework.web.bind.annotation.*;

/**
 * The renderer-to-agent half of A2UI: every tap in the chat arrives here as an A2UI action and is answered
 * with A2UI messages. No model is involved on this path, so the cards keep working when the model does not.
 * Writes still go through propose and confirm.
 */
@RestController
@RequestMapping("/api/a2ui")
public class A2uiController {
    /** The cards to draw, and how the companion reacts to the tap (null: it does not). */
    public record Reply(List<JsonNode> messages, String mood) {
        public Reply(List<JsonNode> messages) {
            this(messages, null);
        }

        Reply feeling(String how) {
            return mood != null || how == null ? this : new Reply(messages, how);
        }
    }

    private final A2uiSchema schema;
    private final Cards cards;
    private final PollService polls;
    private final QuestionService questions;
    private final InvoiceService invoices;
    private final PendingActions pending;
    private final PartnerDesk partner;
    private final AgentService agent;
    private final CompanyService company;
    private final WeatherService weather;
    private final TalkService talk;
    private final SlideExplainer explainer;
    private final Applications applications;
    private final Signups signups;
    private final Opinions opinions;
    private final CareersDesk careers;
    private final GameService games;
    private final live.talk.app.programme.ProgrammeService programme;
    private final live.talk.app.agent.GamePlayer player;
    private final Usage usage;
    private final Shop shop;
    private final ShopDesk shopDesk;

    public A2uiController(A2uiSchema schema, Cards cards, PollService polls, QuestionService questions,
                          InvoiceService invoices, PendingActions pending, PartnerDesk partner, AgentService agent,
                          CompanyService company, WeatherService weather, TalkService talk,
                          SlideExplainer explainer, Applications applications, Signups signups, CareersDesk careers, Opinions opinions,
                          GameService games, live.talk.app.agent.GamePlayer player,
                          live.talk.app.programme.ProgrammeService programme, Usage usage,
                          Shop shop, ShopDesk shopDesk) {
        this.shop = shop;
        this.shopDesk = shopDesk;
        this.usage = usage;
        this.programme = programme;
        this.games = games;
        this.player = player;
        this.opinions = opinions;
        this.applications = applications;
        this.signups = signups;
        this.careers = careers;
        this.talk = talk;
        this.explainer = explainer;
        this.company = company;
        this.weather = weather;
        this.schema = schema;
        this.cards = cards;
        this.polls = polls;
        this.questions = questions;
        this.invoices = invoices;
        this.pending = pending;
        this.partner = partner;
        this.agent = agent;
    }

    @PostMapping("/action")
    Reply action(@RequestAttribute(SessionFilter.SESSION) String session, @RequestBody JsonNode message) {
        return perform(session, message, true);
    }

    /** A tap in the speaker's demo on the big screen: carried out like a phone's, but it counts as nobody's usage. */
    Reply demo(String session, JsonNode message) {
        return perform(session, message, false);
    }

    private Reply perform(String session, JsonNode message, boolean counted) {
        if (!message.has("action") || !schema.problemsToAgent(message).isEmpty())
            throw new RuleException("That is not a valid A2UI action.");
        JsonNode action = message.get("action");
        JsonNode context = action.path("context");
        String surface = action.path("surfaceId").asText();
        String name = action.path("name").asText();
        if (counted) usage.tap(session, name);
        return reply(session, context, surface, name).feeling(switch (name) {
            // a hello when the phone opens, a card it must wait for a yes on, glad to show what it can do
            case "welcome" -> "hello";
            case "vote", "pay", "question", "opinion", "sign_up" -> "listening";
            case "menu", "dispute", "withdraw", "game", "ttt_new", "store" -> "happy";
            case "checkout" -> "listening";
            default -> null;
        });
    }

    private Reply reply(String session, JsonNode context, String surface, String name) {
        return switch (name) {
            case "welcome" -> create(cards.welcome(Cards.id("welcome"), agent.enabled()));
            case "about" -> create(cards.about(Cards.id("about")));
            case "menu" -> create(cards.menu(Cards.id("menu")));
            case "report" -> create(cards.report(Cards.id("report")));
            case "compare" -> create(cards.compare(Cards.id("compare")));
            case "now" -> {
                TalkService.Now now = talk.tracedNow();
                yield create(now.slide() == null ? cards.notStarted(Cards.id("slide"))
                        : cards.slide(Cards.id("slide"), now.slide(), true));
            }
            case "slide" -> {
                TalkService.Slide wanted = talk.slide(context.path("number").asInt());
                TalkService.Now now = talk.now();
                yield create(cards.slide(Cards.id("slide"), wanted,
                        now.slide() != null && now.slide().number() == wanted.number()));
            }
            case "explain" -> {
                TalkService.Slide wanted = talk.slide(context.path("number").asInt());
                yield create(cards.explanation(Cards.id("explain"), wanted, explainer.explain(wanted)));
            }
            case "catchup" -> create(cards.catchUp(Cards.id("catchup"), talk.catchUp()));
            case "weather" -> {
                String city = text(context, "city");
                yield create(city.isBlank() && company.eventCity() == null
                        ? cards.pickCity(Cards.id("city"), agent.enabled())
                        : cards.weather(Cards.id("weather"), weather.forecast(city)));
            }
            case "calendar" -> create(cards.talks(Cards.id("talks"), company.talks()));
            case "programme" -> create(cards.programme(Cards.id("programme"), programme.programme()));
            case "reserve" -> create(cards.reserveForm(Cards.id("reserve"), programme.bookable(text(context, "sessionId"))));
            case "company" -> create(cards.companyInfo(Cards.id("company"), company.about(text(context, "section"))));
            case "join" -> create(cards.join(Cards.id("join"), company.careers(text(context, "path"))));
            case "contact" -> create(cards.contact(Cards.id("contact"), company.contact(text(context, "reason"))));
            case "mcp" -> create(cards.mcp(Cards.id("mcp")));
            case "invoice" -> create(cards.invoice(Cards.id("invoice"), session, text(context, "invoiceId")));
            case "results" -> create(cards.liveResults(Cards.id("results"), null));
            case "vote" -> {
                String pollId = text(context, "pollId");
                if (!pollId.equals(polls.state().pollId())) throw new RuleException("Voting on that question has closed.");
                yield offer(session, polls.propose(context.path("option").asInt()));
            }
            case "pay" -> offer(session, invoices.propose(session, text(context, "invoiceId")));
            case "question" -> offer(session, questions.propose(session, text(context, "text")));
            case "opinion" -> offer(session, opinions.propose(session, text(context, "text")));
            case "apply" -> {
                // the phone's own form takes it from here: the details never travel as an A2UI action
                String path = text(context, "path");
                yield create(cards.cvForm(Cards.id("cvform"), applications.ready(session, path).name(), text(context, "message"), path));
            }
            case "sign_up" -> {
                String talkId = text(context, "talkId");
                // already on the list: show the calendar entry again instead of an error
                yield signups.has(talkId, session)
                        ? create(cards.signedUp(Cards.id("signup"), null, company.talk(talkId)))
                        : offer(session, signups.propose(session, talkId));
            }
            case "meeting" -> create(cards.meetingForm(Cards.id("meeting"), text(context, "topic")));
            case "withdraw" -> {
                String id = text(context, "application");
                if (!id.matches("APP-[A-Z0-9]{8}") || !surface.matches("[\\w-]{1,60}")) throw new RuleException("Unknown application.");
                yield new Reply(cards.settled(surface, careers.withdraw(session, id)).update());
            }
            case "dispute" -> {
                PartnerDesk.Exchange exchange = partner.dispute(session, text(context, "invoiceId"));
                PendingActions.Offer offer = PartnerDesk.offerOf(exchange).map(o -> pending.offer(session, o)).orElse(null);
                yield create(cards.dispute(Cards.id("dispute"), exchange, offer));
            }
            case "game" -> create(cards.ticTacToe(Cards.id("tictactoe"), games.start(session, "English")));
            case "ttt" -> {
                // the person's move is checked in code, then the AI answers on the same board
                if (!surface.matches("[\\w-]{1,60}")) throw new RuleException("Unknown card.");
                GameService.Game game = games.play(session, text(context, "gameId"), context.path("cell").asInt());
                if (game.status().equals(GameService.AI_TURN)) {
                    var move = player.choose(game);
                    game = games.answer(session, game.id(), move.cell(), move.says());
                }
                // the companion plays: pleased when it wins, cross when it loses, puzzled by a draw
                String felt = switch (game.status()) {
                    case GameService.LOST -> "happy";
                    case GameService.WON -> "angry";
                    case GameService.DRAW -> "stuck";
                    default -> null;
                };
                yield new Reply(cards.ticTacToe(surface, game).update(), felt);
            }
            case "ttt_new" -> {
                if (!surface.matches("[\\w-]{1,60}")) throw new RuleException("Unknown card.");
                GameService.Game last = games.last(session);
                yield new Reply(cards.ticTacToe(surface, games.start(session, last == null ? "English" : last.language())).update());
            }
            // the store: the cart is ours; orders are placed and tracked by the Shop agent, over A2A
            case "store" -> create(cards.store(Cards.id("store"), shop.catalogue(), shop.cart(session)));
            case "cart" -> create(cards.cart(Cards.id("cart"), shop.cart(session)));
            case "cart_add" -> {
                // the shelf stays where it is, with its counts and the cart button updated; from anywhere else the cart opens
                Shop.Cart cart = shop.add(session, text(context, "productId"), 1);
                yield surface.matches("store-[a-f0-9]{8}") ? new Reply(cards.store(surface, shop.catalogue(), cart).update())
                        : create(cards.cart(Cards.id("cart"), cart));
            }
            case "cart_set" -> {
                Shop.Cart cart = shop.set(session, text(context, "productId"), context.path("qty").asInt());
                if (!surface.matches("cart-[a-f0-9]{8}")) yield create(cards.cart(Cards.id("cart"), cart));
                yield new Reply(cards.cart(surface, cart).update());
            }
            case "checkout" -> offer(session, shop.propose(session));
            case "orders" -> create(cards.orders(Cards.id("orders"), shop.orders(session), shop.balance(session)));
            case "track" -> {
                PartnerDesk.Exchange exchange = shopDesk.track(session, text(context, "orderId"));
                Shop.Order order = shop.order(session, ShopDesk.orderId(exchange));
                // tracking again refreshes the same card
                yield surface.matches("track-[a-f0-9]{8}") ? new Reply(cards.tracking(surface, exchange, order).update())
                        : create(cards.tracking(Cards.id("track"), exchange, order));
            }
            case "confirm", "decline", "cancel" -> settle(session, surface, name, text(context, "offerId"));
            default -> throw new RuleException("This app does not know that action.");
        };
    }

    private Reply offer(String session, Pending action) {
        return create(cards.confirm(Cards.id("confirm"), pending.offer(session, action)));
    }

    /** Answers update the card that asked, so it cannot be tapped twice. */
    private Reply settle(String session, String surface, String verb, String offerId) {
        if (!surface.matches("[\\w-]{1,60}")) throw new RuleException("Unknown card.");
        try {
            PartnerDesk.Exchange before = lastExchange(session);
            PendingActions.Outcome outcome = null;
            // done: pleased; declined or cancelled: back to rest
            String felt = verb.equals("confirm") ? "happy" : "idle";
            String done = switch (verb) {
                case "confirm" -> (outcome = pending.confirmWith(session, offerId)).message();
                case "decline" -> pending.decline(session, offerId);
                default -> {
                    pending.cancel(session, offerId);
                    yield "Cancelled. Nothing was recorded.";
                }
            };
            // another agent did the work: show its receipt in the same card
            if (outcome != null && outcome.exchange() != null) {
                if (outcome.action() instanceof Pending.Application a)
                    return new Reply(cards.applied(surface, outcome.exchange(), a).update(), felt);
                if (outcome.action() instanceof Pending.Order)
                    return new Reply(cards.ordered(surface, outcome.exchange(),
                            shop.order(session, ShopDesk.orderId(outcome.exchange())), shop.balance(session)).update(), felt);
                if (outcome.action() instanceof Pending.SignUp u)
                    return new Reply(cards.signedUp(surface, outcome.exchange(), company.talk(u.talkId())).update(), felt);
            }
            PartnerDesk.Exchange after = lastExchange(session);
            // a partner agent answered: show the rest of its task in the same card
            if (after != before && before != null && after.taskId().equals(before.taskId()))
                return new Reply(cards.answered(surface, before, after).update(), felt);
            return new Reply(cards.settled(surface, done).update(), felt);
        } catch (RuleException e) {
            return new Reply(cards.settled(surface, e.getMessage()).update(), "stuck");
        }
    }

    private PartnerDesk.Exchange lastExchange(String session) {
        try {
            return partner.last(session);
        } catch (RuleException none) {
            return null;
        }
    }

    private static Reply create(Surface surface) {
        return new Reply(new ArrayList<>(List.of(surface.create())));
    }

    private static String text(JsonNode context, String name) {
        return context.path(name).asText("");
    }
}
