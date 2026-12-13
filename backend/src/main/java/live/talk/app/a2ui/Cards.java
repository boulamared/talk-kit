package live.talk.app.a2ui;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import live.talk.app.agent.AgentTools;
import live.talk.app.agent.AskTheDeck;
import live.talk.app.agent.OpinionDesk;
import live.talk.app.agent.ScreenDirector;
import live.talk.app.agent.SlideExplainer;
import live.talk.app.agent.UsageDesk;
import live.talk.app.core.Pending;
import live.talk.app.core.RuleException;
import live.talk.app.services.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * Every card in the phone's chat, as A2UI surfaces. Option labels, figures, invoices and partner replies
 * come from the services and sit in each surface's data model. An AI may choose a layout and write
 * comments; it never supplies those values.
 */
@Component
public class Cards {
    private final PollService polls;
    private final ResultsService results;
    private final InvoiceService invoices;
    private final ObjectMapper json;
    private final JsonNode profile;
    private final CompanyService company;
    private final SlideExplainer explainer;

    public Cards(PollService polls, ResultsService results, InvoiceService invoices, CompanyService company,
                 SlideExplainer explainer, ObjectMapper json) throws IOException {
        this.explainer = explainer;
        this.company = company;
        this.polls = polls;
        this.results = results;
        this.invoices = invoices;
        this.json = json;
        try (InputStream in = new ClassPathResource("profile.json").getInputStream()) {
            this.profile = json.readTree(in);
        }
    }

    public static String id(String kind) {
        return kind + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    // ---- shared cards, the same for everyone in the room ----

    public Surface vote(String surfaceId, PollService.Poll poll, ScreenDirector.Screen screen) {
        Surface s = new Surface(surfaceId);
        JsonNode design = screen != null && poll.id().equals(screen.pollId()) ? screen.ui() : null;
        s.data().put("question", poll.q()).put("kicker", poll.k());
        poll.o().forEach(option -> optionList(s.data()).add(option));
        List<String> body = new ArrayList<>(List.of(s.text("kicker", "Kicker", poll.k())));
        s.add("question", "Heading").set("text", Surface.path("/question"));
        body.add("question");
        if (design != null && design.hasNonNull("hook")) body.add(s.text("hook", "Text", design.get("hook").asText()));
        List<String> options = new ArrayList<>();
        for (int i = 0; i < poll.o().size(); i++) {
            ObjectNode option = s.add("option" + (i + 1), "VoteOption");
            option.set("label", Surface.path("/options/" + i));
            String icon = design == null ? "" : design.path("icons").path(i).asText("");
            option.put("icon", icon.isEmpty() ? String.valueOf(i + 1) : icon);
            option.set("action", Surface.event("vote", Surface.context().put("pollId", poll.id()).put("option", i + 1)));
            options.add("option" + (i + 1));
        }
        s.group("choices", "Choices", options);
        s.add("choices", "Choices").put("layout", layout(design)).set("children", array(options));
        body.add("choices");
        body.add(s.text("by", "Note", designedBy(screen, "Voting card")));
        s.group("root", "Column", body);
        return s;
    }

    public Surface result(String surfaceId, ResultsService.Results r, ScreenDirector.Screen screen) {
        Surface s = new Surface(surfaceId);
        figures(s.data(), "", r);
        JsonNode design = screen != null && r.pollId().equals(screen.pollId()) && "ready".equals(screen.status())
                ? screen.ui() : null;
        List<String> body = new ArrayList<>();
        body.add(s.text("kicker", "Kicker", r.kicker() + " · " + votes(r.total())));
        s.add("question", "Note").set("text", Surface.path("/question"));
        body.add("question");
        resultParts(s, design, body);
        body.add(s.text("by", "Note", designedBy(screen, "Result card")));
        s.group("root", "Column", body);
        return s;
    }

    /** The sorted answers to the open question, for the big screen: the figures are counted by the app. */
    public Surface stageOpinions(String surfaceId, OpinionDesk.Board board) {
        Surface s = new Surface(surfaceId, Surface.STAGE_CATALOG);
        int total = board.themes().stream().mapToInt(OpinionDesk.Theme::count).sum();
        s.data().put("total", total);
        ArrayNode lines = s.data().putArray("results");
        board.themes().forEach(t -> lines.addObject().put("option", t.label()).put("votes", t.count())
                .put("percent", total == 0 ? 0 : (int) Math.round(100.0 * t.count() / total)));
        List<String> body = new ArrayList<>();
        chart(s, "chart", "bars", 1, "");
        body.add("chart");
        for (int i = 0; i < board.quotes().size(); i++) body.add(s.text("quote" + i, "Quote", board.quotes().get(i)));
        body.add(s.text("note", "Note", board.kept() + " of " + board.of() + " answers"
                + (board.dropped() > 0 ? " (" + board.dropped() + " set aside as off topic)" : "")
                + ("ai".equals(board.source()) ? " · sorted by an AI model, counted by the app" : "")));
        s.group("root", "Column", body);
        return s;
    }

    /**
     * How the room used the companion, for the slide before the questions. Every figure is the app's count; the
     * headline and the ideas for the next version are the companion's words, or the app's without a model.
     */
    public Surface stageUsage(String surfaceId, UsageDesk.Board board) {
        Surface s = new Surface(surfaceId, Surface.STAGE_CATALOG);
        Usage.Facts f = board.facts();
        s.data().put("total", f.people());
        ArrayNode lines = s.data().putArray("results");
        f.features().stream().limit(6).forEach(l -> lines.addObject().put("option", l.label()).put("votes", l.count())
                .put("percent", f.people() == 0 ? 0 : (int) Math.round(100.0 * l.count() / f.people())));
        List<String> body = new ArrayList<>();
        body.add(s.text("headline", "Headline", board.headline()));
        List<String> figures = new ArrayList<>(List.of(f.people() + (f.people() == 1 ? " person" : " people"),
                f.messages() + (f.messages() == 1 ? " message" : " messages"), f.taps() + (f.taps() == 1 ? " tap" : " taps")));
        if (f.languages().size() > 1) figures.add(f.languages().size() + " languages");
        if (f.unanswered() > 0) figures.add(f.unanswered() + " left unanswered");
        if (f.blocked() > 0) figures.add(f.blocked() + " stopped by the guard");
        body.add(s.text("figures", "Text", String.join(" · ", figures)));
        if (!f.features().isEmpty()) {
            chart(s, "chart", "bars", 1, "");
            body.add("chart");
        }
        s.data().set("points", json.valueToTree(board.ideas().stream()
                .map(i -> Map.of("title", "Next version · " + i.title(), "text", i.text())).toList()));
        s.add("points", "Points").put("layout", "cards").set("points", Surface.path("/points"));
        body.add("points");
        body.add(s.text("by", "Note", "ai".equals(board.source())
                ? "✦ Share of people per feature counted by the app · read and concluded by the companion"
                : "✦ Share of people per feature counted by the app · standard conclusions (no AI design)"));
        s.group("root", "RecapBoard", body);
        return s;
    }

    /** The same result for the big screen, in its catalog. The slide already shows the question. */
    public Surface stageResult(String surfaceId, ResultsService.Results r, ScreenDirector.Screen screen) {
        Surface s = new Surface(surfaceId, Surface.STAGE_CATALOG);
        figures(s.data(), "", r);
        JsonNode design = screen != null && r.pollId().equals(screen.pollId()) && "ready".equals(screen.status())
                ? screen.ui() : null;
        List<String> body = new ArrayList<>();
        resultParts(s, design, body);
        s.text("count", "Note", votes(r.total()));
        body.add("count");
        body.add(s.text("by", "Note", designedBy(screen, "Result screen")));
        s.group("root", "Column", body);
        return s;
    }

    private void resultParts(Surface s, JsonNode design, List<String> body) {
        if (design == null) {
            chart(s, "chart", "bars", 0, "");
            body.add("chart");
        } else {
            int i = 0;
            for (JsonNode part : design.path("components")) {
                String id = "part" + i++;
                switch (part.path("type").asText()) {
                    case "Headline" -> s.text(id, "Headline", part.path("text").asText());
                    case "Insight" -> s.text(id, "Text", part.path("text").asText());
                    case "Provocation" -> s.text(id, "Provocation", part.path("text").asText());
                    case "Chart" -> chart(s, id, part.path("style").asText("bars"), part.path("highlight").asInt(0), "");
                    case "Spotlight" -> {
                        int n = part.path("option").asInt() - 1;
                        ObjectNode spot = s.add(id, "Spotlight").put("text", part.path("text").asText());
                        spot.set("label", Surface.path("/results/" + n + "/option"));
                        spot.set("percent", Surface.path("/results/" + n + "/percent"));
                    }
                    case "Versus" -> {
                        int a = part.path("first").asInt() - 1, b = part.path("second").asInt() - 1;
                        ObjectNode versus = s.add(id, "Versus").put("text", part.path("text").asText());
                        versus.set("firstLabel", Surface.path("/results/" + a + "/option"));
                        versus.set("firstPercent", Surface.path("/results/" + a + "/percent"));
                        versus.set("secondLabel", Surface.path("/results/" + b + "/option"));
                        versus.set("secondPercent", Surface.path("/results/" + b + "/percent"));
                    }
                    default -> {
                        continue;
                    }
                }
                body.add(id);
            }
        }
    }

    /** The count on the big screen while a vote is open. Only the data changes as votes arrive. */
    public Surface stageTally(String surfaceId, ResultsService.Results r, ScreenDirector.Screen voteScreen) {
        Surface s = new Surface(surfaceId, Surface.STAGE_CATALOG);
        figures(s.data(), "", r);
        chart(s, "chart", "bars", 0, "");
        s.add("count", "LiveCount").set("total", Surface.path("/total"));
        s.text("by", "Note", designedBy(voteScreen, "Phone voting screen"));
        s.group("root", "TallyBoard", "chart", "count", "by");
        return s;
    }

    public Surface recap(String surfaceId, ScreenDirector.Recap recap) {
        return recapInto(new Surface(surfaceId), recap, false);
    }

    /** The same recap for the recap slide. The slide already has its own title. */
    public Surface stageRecap(String surfaceId, ScreenDirector.Recap recap) {
        return recapInto(new Surface(surfaceId, Surface.STAGE_CATALOG), recap, true);
    }

    private Surface recapInto(Surface s, ScreenDirector.Recap recap, boolean stage) {
        ScreenDirector.Screen screen = recap.screen();
        JsonNode design = screen != null && "ready".equals(screen.status()) ? screen.ui() : null;
        List<String> body = new ArrayList<>();
        if (!stage) body.add(s.text("kicker", "Kicker", "What you told us"));
        if (design != null && design.hasNonNull("headline"))
            body.add(s.text("headline", "Headline", design.get("headline").asText()));
        if (recap.votes().isEmpty()) body.add(s.text("empty", "Note", "No votes yet."));
        ArrayNode lines = s.data().putArray("lines");
        for (int i = 0; i < recap.votes().size(); i++) {
            ResultsService.Results r = recap.votes().get(i);
            int top = r.results().stream().mapToInt(ResultsService.Line::votes).max().orElse(0);
            var leaders = r.results().stream().filter(l -> l.votes() == top).toList();
            lines.addObject()
                    .put("leader", (leaders.size() > 1 ? "Tie: " : "")
                            + String.join(" / ", leaders.stream().map(ResultsService.Line::option).toList()))
                    .put("share", leaders.get(0).percent() + "%" + (leaders.size() > 1 ? " each" : ""))
                    .put("percent", leaders.get(0).percent());
            ObjectNode line = s.add("line" + i, "RecapLine").put("kicker", r.kicker() + " · " + votes(r.total()));
            line.set("leader", Surface.path("/lines/" + i + "/leader"));
            line.set("share", Surface.path("/lines/" + i + "/share"));
            line.set("percent", Surface.path("/lines/" + i + "/percent"));
            int number = i + 1;
            if (design != null) for (JsonNode comment : design.path("lines"))
                if (comment.path("vote").asInt() == number) line.put("comment", comment.path("text").asText());
            body.add("line" + i);
        }
        if (design != null && design.hasNonNull("closing"))
            body.add(s.text("closing", "Provocation", design.get("closing").asText()));
        body.add(s.text("by", "Note", designedBy(screen, "Recap")));
        s.group("root", stage ? "RecapBoard" : "Column", body);
        return s;
    }

    // ---- a slide drafted for a question from the room ----

    /** Used both for the speaker's private preview and for the big screen: what was previewed is what shows. */
    public Surface askedSlide(AskTheDeck.Draft draft) {
        Surface s = new Surface("asked_" + draft.id(), Surface.STAGE_CATALOG);
        s.data().put("question", draft.question());
        List<String> body = new ArrayList<>(List.of(s.text("kicker", "Kicker", "A question from the room")));
        s.add("quote", "Quote").set("text", Surface.path("/question"));
        body.add("quote");
        body.add(s.text("headline", "Headline", draft.headline()));
        if (!draft.covered())
            body.add(s.text("why", "Text", "The prepared material has no answer to this one, so nothing was made up."));
        if (!draft.lines().isEmpty()) {
            s.data().set("points", json.valueToTree(draft.lines()));
            s.add("points", "Points").put("layout", draft.layout()).set("points", Surface.path("/points"));
            body.add("points");
        }
        if (draft.vote() != null) {
            figures(s.data(), "", draft.vote());
            s.data().put("question", draft.question()).put("voted", draft.vote().question());
            s.add("voted", "Note").set("text", Surface.path("/voted"));
            chart(s, "chart", "bars", 0, "");
            body.add("voted");
            body.add("chart");
        }
        if (draft.closing() != null && !draft.closing().isBlank())
            body.add(s.text("closing", "Provocation", draft.closing()));
        body.add(s.text("by", "Note", draft.covered()
                ? "✦ Drafted by AI from the talk’s prepared lines, shown word for word · shown by the speaker"
                : "✦ The AI found no prepared answer · shown by the speaker"));
        s.group("root", "Column", body);
        return s;
    }

    // ---- personal cards ----

    public Surface welcome(String surfaceId, boolean agent) {
        Surface s = new Surface(surfaceId);
        s.text("title", "Heading", "Hi, I’m the front agent");
        s.text("text", "Text", "Everything happens in this chat. When a vote opens on the big screen, it appears here."
                + (agent ? " Ask me about the talk, Acme, the weather or the demo invoices, in English, French or Arabic."
                : " Chat is off right now: use the buttons below, or type a question for the speakers."));
        s.text("rule", "Note", "I can only propose a vote, a question or a demo payment. Nothing happens until you say yes.");
        // catching up sits in the bar above and the full list in "What can you do?": the greeting leads to the day itself
        s.button("programme", "See the programme", true, "programme", Surface.context());
        s.group("buttons", "Row", "programme");
        s.group("body", "Column", "title", "text", "rule", "buttons");
        s.group("root", "Card", "body");
        return s;
    }

    public Surface confirm(String surfaceId, PendingActions.Offer offer) {
        Surface s = new Surface(surfaceId);
        decision(s, offer, "root", "Card");
        return s;
    }

    /** The yes or no a person has to give, as a card inside any surface. */
    private void decision(Surface s, PendingActions.Offer offer, String componentId, String frame) {
        Pending action = offer.action();
        String kicker;
        String text;
        boolean partner = false;
        List<String> extra = new ArrayList<>();
        switch (action) {
            case Pending.Vote v -> { kicker = "Your vote"; text = "“" + v.label() + "”"; }
            case Pending.Question q -> {
                kicker = "Your question for the speakers · they may show it, and ask an AI to draft a slide from it";
                text = "“" + q.text() + "”";
            }
            case Pending.Opinion o -> {
                kicker = "Your answer to the open question · the speaker reads it first";
                text = "“" + o.text() + "”";
                extra.add(s.text("d_opinion", "Note", "It is sent without your name. An AI model may sort the answers; the speaker decides what is shown."));
            }
            case Pending.Payment p -> { kicker = "Demo payment"; text = p.label(); }
            case Pending.PartnerReply r -> {
                kicker = "Another agent is waiting for your answer";
                text = r.label();
                partner = true;
            }
            case Pending.Application a -> {
                kicker = "Send your CV to Acme’s Careers agent";
                text = "“" + a.message() + "”";
                extra.add(facts(s, "d_facts", new String[][] {{"File", a.fileName() + " · " + size(a.size())},
                        {"Kept for", Applications.KEEP_DAYS + " days, then deleted"}, {"Who can open it", "The speaker only"},
                        {"Sent to Acme", "Not by this app"}}));
                extra.add(s.text("d_privacy", "Note", "Your file and message stay on this talk’s server. You can delete them yourself "
                        + "afterwards. The AI model never sees your file."));
            }
            case Pending.SignUp u -> {
                kicker = "Add me to this talk";
                text = u.title();
                extra.add(s.text("d_calendar", "Note", "You get a calendar entry for your phone. No name or email is asked."));
            }
            case Pending.Order o -> {
                kicker = "Pay with demo credits · " + o.total() + " credits";
                text = o.summary();
                extra.add(s.text("d_order", "Note", "Acme’s Shop agent takes the order over A2A. Demo only: no money, nothing ships."));
            }
        }
        s.data().put("pending", text);
        s.text("d_kicker", "Kicker", kicker);
        s.add("d_text", "Text").set("text", Surface.path("/pending"));
        s.button("d_yes", partner ? "Accept" : "Confirm", true, "confirm", Surface.context().put("offerId", offer.id()));
        s.button("d_no", partner ? "Decline" : "Cancel", false, partner ? "decline" : "cancel",
                Surface.context().put("offerId", offer.id()));
        s.group("d_buttons", "Row", "d_yes", "d_no");
        s.text("d_note", "Note", "Nothing changes until you answer. This expires after two minutes.");
        List<String> parts = new ArrayList<>(List.of("d_kicker", "d_text"));
        parts.addAll(extra);
        parts.addAll(List.of("d_buttons", "d_note"));
        s.group("d_body", "Column", parts);
        s.group(componentId, frame, "d_body");
    }

    /** Labelled values, in one plain list. */
    private String facts(Surface s, String id, String[][] pairs) {
        ArrayNode list = s.data().putArray(id);
        for (String[] pair : pairs) list.addObject().put("label", pair[0]).put("value", pair[1]);
        s.add(id, "Facts").set("facts", Surface.path("/" + id));
        return id;
    }

    private static String size(long bytes) {
        return bytes >= 1024 * 1024 ? String.format(java.util.Locale.ROOT, "%.1f MB", bytes / 1048576.0)
                : Math.max(1, Math.round(bytes / 1024.0)) + " KB";
    }

    /** A CV is attached and the agent did not propose sending it, so the person can ask for it themselves. */
    public Surface cvReady(String surfaceId, String message) {
        Surface s = new Surface(surfaceId);
        s.text("title", "Heading", "Your CV is attached");
        s.text("text", "Text", "Nothing has been sent yet. I will ask a few details, show you everything, and send it when you say yes.");
        s.button("go", "Apply to Acme", true, "apply", Surface.context().put("message", message));
        s.group("body", "Column", "title", "text", "go");
        s.group("root", "Card", "body");
        return s;
    }

    /** What the Careers agent answered: the receipt, and the way to take the application back. */
    public Surface applied(String surfaceId, PartnerDesk.Exchange exchange, Pending.Application application) {
        Surface s = new Surface(surfaceId);
        List<String> body = new ArrayList<>();
        Object id = exchange.receipt() == null ? null : exchange.receipt().get("application");
        body.add(s.text("title", "Heading", "Application received"));
        body.add(s.text("sub", "Note", "Acme’s Careers agent has your CV and your message."));
        body.add(facts(s, "receipt", new String[][] {{"File", application.fileName()},
                {"Reference", id == null ? "-" : String.valueOf(id)}, {"Kept for", Applications.KEEP_DAYS + " days, then deleted"},
                {"Who can open it", "The speaker only"}, {"Sent to Acme", "Not by this app"}}));
        if (id != null)
            body.add(s.button("withdraw", "Delete my application", false, "withdraw",
                    Surface.context().put("application", String.valueOf(id))));
        body.add(s.text("later", "Note", "To delete it later you need this same phone, within a day. After that it is deleted on its own."));
        agentCard(s, exchange, body);
        s.data().set("states", states(exchange.states()));
        s.add("states", "TaskStates").set("states", Surface.path("/states"));
        body.add("states");
        body.add(wire(s, exchange.wire(), "wire"));
        s.group("root", "Column", body);
        return s;
    }

    /** The talk with its calendar entry, once the Events agent has put the person on its list. */
    public Surface signedUp(String surfaceId, PartnerDesk.Exchange exchange, CompanyService.Talk talk) {
        Surface s = new Surface(surfaceId);
        List<String> body = new ArrayList<>();
        body.add(talkSlot(s, "talk", talk, true));
        if (exchange != null) {
            body.add(s.text("how", "Note", "Our agent asked Acme’s Events agent over A2A. It keeps only a count: no name, no email."));
            agentCard(s, exchange, body);
            s.data().set("states", states(exchange.states()));
            s.add("states", "TaskStates").set("states", Surface.path("/states"));
            body.add("states");
            body.add(wire(s, exchange.wire(), "wire"));
        }
        s.group("root", "Column", body);
        return s;
    }

    // ---- the demo store: drawn by the app, orders taken by the Shop agent over A2A ----

    private static String credits(int n) {
        return n + (n == 1 ? " credit" : " credits");
    }

    /** The shelf: every product with its picture and an add button, and the way to the cart. */
    public Surface store(String surfaceId, List<Shop.Product> products, Shop.Cart cart) {
        Surface s = new Surface(surfaceId);
        List<String> body = new ArrayList<>();
        body.add(s.text("kicker", "Kicker", "Demo store · " + credits(cart.balance()) + " to spend"));
        body.add(s.text("title", "Heading", "The talk’s store"));
        body.add(s.text("demo", "Note", "Demo only: you pay with demo credits, no money changes hands and nothing ships."));
        List<String> shelf = new ArrayList<>();
        for (Shop.Product p : products) {
            int inCart = cart.lines().stream().filter(l -> l.product().id().equals(p.id())).mapToInt(Shop.Line::qty).sum();
            String id = "p_" + p.id().replace('-', '_');
            ObjectNode product = s.add(id, "Product").put("productId", p.id()).put("name", p.name()).put("blurb", p.blurb())
                    .put("price", p.price()).put("art", p.art()).put("inCart", inCart);
            product.set("action", Surface.event("cart_add", Surface.context().put("productId", p.id())));
            shelf.add(id);
        }
        body.add(s.group("shelf", "Shelf", shelf));
        body.add(s.group("go", "Row", s.button("cart", cart.count() == 0 ? "View cart" : "View cart (" + cart.count() + ")", true,
                "cart", Surface.context()), s.button("orders", "My orders", false, "orders", Surface.context())));
        s.group("root", "Column", body);
        return s;
    }

    /** The cart, with a line per product to change, the total, and the checkout. */
    public Surface cart(String surfaceId, Shop.Cart cart) {
        Surface s = new Surface(surfaceId);
        List<String> body = new ArrayList<>();
        body.add(s.text("title", "Heading", "Your cart"));
        if (cart.lines().isEmpty()) {
            body.add(s.text("empty", "Text", "Your cart is empty."));
            body.add(s.button("shop", "Open the store", true, "store", Surface.context()));
        } else {
            int i = 0;
            for (Shop.Line l : cart.lines()) {
                String id = "line" + i++;
                ObjectNode line = s.add(id, "CartLine").put("name", l.product().name()).put("art", l.product().art())
                        .put("qty", l.qty()).put("subtotal", l.subtotal());
                line.set("less", Surface.event("cart_set", Surface.context().put("productId", l.product().id()).put("qty", l.qty() - 1)));
                if (l.qty() < Shop.MAX_QTY)
                    line.set("more", Surface.event("cart_set", Surface.context().put("productId", l.product().id()).put("qty", l.qty() + 1)));
                body.add(id);
            }
            body.add(facts(s, "sum", new String[][] {{"Total", credits(cart.total())}, {"Your credits", credits(cart.balance())},
                    {"Left after", cart.total() <= cart.balance() ? credits(cart.balance() - cart.total()) : "Not enough credits"}}));
            List<String> buttons = new ArrayList<>();
            if (cart.total() <= cart.balance()) buttons.add(s.button("checkout", "Check out", true, "checkout", Surface.context()));
            buttons.add(s.button("shop", "Keep shopping", false, "store", Surface.context()));
            body.add(s.group("buttons", "Row", buttons));
        }
        s.group("body", "Column", body);
        s.group("root", "Card", "body");
        return s;
    }

    private String track(Surface s, Shop.Order order) {
        ArrayNode steps = s.data().putArray("steps");
        java.time.format.DateTimeFormatter clock = java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss")
                .withZone(java.time.ZoneId.of("Africa/Casablanca"));
        order.steps().forEach(step -> steps.addObject().put("label", step.label()).put("done", step.done())
                .put("time", step.done() ? clock.format(java.time.Instant.ofEpochMilli(step.at())) : ""));
        s.add("track", "OrderTrack").set("steps", Surface.path("/steps"));
        return "track";
    }

    /** What the Shop agent answered once the person paid: the order, where it is, and the A2A exchange. */
    public Surface ordered(String surfaceId, PartnerDesk.Exchange exchange, Shop.Order order, int balance) {
        Surface s = new Surface(surfaceId);
        List<String> body = new ArrayList<>();
        body.add(s.text("title", "Heading", "Order " + order.id() + " placed"));
        body.add(s.text("how", "Note", "Our agent asked Acme’s Shop agent over A2A. It checked the prices, charged your demo credits and tracks the order."));
        body.add(facts(s, "receipt", new String[][] {{"Order", order.id()}, {"Paid", credits(order.total())},
                {"Credits left", credits(balance)}, {"Status", order.status()}}));
        body.add(track(s, order));
        body.add(s.group("buttons", "Row", s.button("refresh", "Track it", true, "track", Surface.context().put("orderId", order.id())),
                s.button("shop", "Back to the store", false, "store", Surface.context())));
        agentCard(s, exchange, body);
        s.data().set("states", states(exchange.states()));
        s.add("states", "TaskStates").set("states", Surface.path("/states"));
        body.add("states");
        body.add(wire(s, exchange.wire(), "wire"));
        s.group("root", "Column", body);
        return s;
    }

    /** Where an order is now, as the Shop agent says. Tracking again updates this same card. */
    public Surface tracking(String surfaceId, PartnerDesk.Exchange exchange, Shop.Order order) {
        Surface s = new Surface(surfaceId);
        List<String> body = new ArrayList<>();
        body.add(s.text("kicker", "Kicker", "Tracked by Acme’s Shop agent over A2A"));
        body.add(s.text("title", "Heading", "Order " + order.id() + ": " + order.status()));
        body.add(s.text("items", "Note", String.join(", ", order.lines().stream().map(l -> l.qty() + " × " + l.product().name()).toList())
                + " · " + credits(order.total())));
        body.add(track(s, order));
        body.add(s.group("buttons", "Row", s.button("refresh", "Refresh", true, "track", Surface.context().put("orderId", order.id())),
                s.button("orders", "My orders", false, "orders", Surface.context())));
        body.add(wire(s, exchange.wire(), "wire"));
        s.group("body", "Column", body);
        s.group("root", "Card", "body");
        return s;
    }

    /** This phone's orders, newest first. */
    public Surface orders(String surfaceId, List<Shop.Order> orders, int balance) {
        Surface s = new Surface(surfaceId);
        List<String> body = new ArrayList<>();
        body.add(s.text("title", "Heading", "My orders"));
        body.add(s.text("left", "Note", credits(balance) + " left to spend."));
        if (orders.isEmpty()) body.add(s.text("none", "Text", "No orders yet."));
        List<String> options = new ArrayList<>();
        for (int i = 0; i < orders.size(); i++) {
            Shop.Order o = orders.get(i);
            String id = "o" + i;
            ObjectNode option = s.add(id, "VoteOption").put("label", o.id() + " · " + o.status()).put("icon", "box")
                    .put("hint", String.join(", ", o.lines().stream().map(l -> l.qty() + " × " + l.product().name()).toList())
                            + " · " + credits(o.total()));
            option.set("action", Surface.event("track", Surface.context().put("orderId", o.id())));
            options.add(id);
        }
        if (!options.isEmpty()) {
            s.add("list", "Choices").put("layout", "list").set("children", array(options));
            body.add("list");
        }
        body.add(s.button("shop", "Open the store", orders.isEmpty(), "store", Surface.context()));
        s.group("body", "Column", body);
        s.group("root", "Card", "body");
        return s;
    }

    private String talkSlot(Surface s, String id, CompanyService.Talk talk, boolean going) {
        ObjectNode slot = s.add(id, "TalkSlot").put("title", talk.title()).put("speakers", String.join(" · ", talk.speakers()))
                .put("date", talk.date()).put("talkId", talk.id()).put("going", going);
        if (talk.time() != null) slot.put("time", talk.time());
        if (talk.room() != null) slot.put("room", talk.room());
        if (going) slot.put("calendarUrl", "/api/talks/" + talk.id() + ".ics");
        else slot.set("action", Surface.event("sign_up", Surface.context().put("talkId", talk.id())));
        return id;
    }

    /** What a confirm card turns into once it has been answered. */
    public Surface settled(String surfaceId, String message) {
        Surface s = new Surface(surfaceId);
        s.text("text", "Text", message);
        s.group("root", "Card", "text");
        return s;
    }

    public Surface invoice(String surfaceId, String sessionId, String invoiceId) {
        Surface s = new Surface(surfaceId);
        s.group("root", "Column", invoiceInto(s, sessionId, invoiceId, ""));
        return s;
    }

    private List<String> invoiceInto(Surface s, String sessionId, String invoiceId, String prefix) {
        InvoiceService.Explanation invoice = invoices.view(sessionId, invoiceId);
        s.data().set(prefix + "invoice", json.valueToTree(invoice));
        s.add(prefix + "invoice", "Invoice").set("invoice", Surface.path("/" + prefix + "invoice"));
        List<String> ids = new ArrayList<>(List.of(prefix + "invoice"));
        if (!invoice.paid())
            ids.add(s.button(prefix + "pay", "Pay " + invoice.total() + " MAD from the demo wallet", true, "pay",
                    Surface.context().put("invoiceId", invoiceId)));
        return ids;
    }

    public Surface liveResults(String surfaceId, String pollId) {
        Surface s = new Surface(surfaceId);
        try {
            s.group("root", "Column", resultsInto(s, pollId, ""));
        } catch (RuleException e) {
            // before the first vote there is nothing to show yet: say so in a card, not as an error
            Surface waiting = new Surface(surfaceId);
            waiting.text("title", "Heading", "Live results");
            waiting.text("text", "Text", "No vote has opened yet. The results appear here live as soon as the room starts voting.");
            waiting.group("root", "Card", waiting.group("body", "Column", "title", "text"));
            return waiting;
        }
        return s;
    }

    private List<String> resultsInto(Surface s, String pollId, String prefix) {
        ResultsService.Results r = results.results(pollId);
        PollService.State now = polls.state();
        if (r.pollId().equals(now.pollId()) && !now.opened())
            throw new RuleException("Results appear once this vote has been opened.");
        figures(s.data(), prefix, r);
        s.text(prefix + "kicker", "Kicker", "Results · " + votes(r.total()));
        s.add(prefix + "question", "Note").set("text", Surface.path("/" + prefix + "question"));
        chart(s, prefix + "chart", "bars", 0, prefix);
        return new ArrayList<>(List.of(prefix + "kicker", prefix + "question", prefix + "chart"));
    }

    public Surface about(String surfaceId) {
        Surface s = new Surface(surfaceId);
        JsonNode talk = profile.path("talk");
        List<String> body = new ArrayList<>();
        body.add(s.text("title", "Heading", talk.path("title").asText()));
        body.add(s.text("tagline", "Text", talk.path("tagline").asText()));
        if (talk.hasNonNull("date")) body.add(s.text("date", "Note", talk.get("date").asText()));
        s.add("agenda", "Bullets").set("items", talk.path("agenda").deepCopy());
        body.add("agenda");
        body.add(s.text("speakers", "Kicker", "Speakers"));
        int i = 0;
        for (JsonNode person : profile.path("speakers")) {
            String id = "person" + i++;
            ObjectNode card = s.add(id, "Person").put("name", person.path("name").asText()).put("role", person.path("role").asText());
            if (person.hasNonNull("bio")) card.put("bio", person.get("bio").asText());
            if (person.hasNonNull("photo")) card.put("photo", person.get("photo").asText());
            body.add(id);
            links(s, person.path("links"), id, body);
        }
        body.add(s.text("company", "Kicker", "Acme"));
        JsonNode company = profile.path("company");
        body.add(s.text("company_text", "Text", company.hasNonNull("text") ? company.get("text").asText()
                : "About Acme: coming soon."));
        links(s, company.path("links"), "company", body);
        s.group("about", "Column", body);
        s.group("root", "Card", "about");
        return s;
    }

    private static void links(Surface s, JsonNode links, String prefix, List<String> body) {
        int i = 0;
        for (JsonNode link : links) {
            if (!link.path("url").asText().startsWith("https://")) continue;
            String id = prefix + "_link" + i++;
            s.add(id, "Link").put("label", link.path("label").asText()).put("url", link.path("url").asText());
            body.add(id);
        }
    }

    public Surface mcp(String surfaceId) {
        Surface s = new Surface(surfaceId);
        s.add("root", "McpExplorer");
        return s;
    }

    /** Our front agent's exchange with the partner agent, paused for the person's decision. */
    public Surface dispute(String surfaceId, PartnerDesk.Exchange first, PendingActions.Offer offer) {
        Surface s = new Surface(surfaceId);
        List<String> body = new ArrayList<>();
        body.add(s.text("kicker", "Kicker", "A2A · agent to agent"));
        body.add(s.text("intro", "Note", "Our agent hands the 80 MAD data bundle dispute to a partner’s agent. The partner is a "
                + "scripted demo program, not an AI model; Amina is made up and nothing real changes."));
        agentCard(s, first, body);
        s.data().set("states", states(first.states()));
        s.add("states", "TaskStates").set("states", Surface.path("/states"));
        body.add("states");
        if (offer != null) {
            decision(s, offer, "decision", "Decision");
            body.add("decision");
        }
        body.add(wire(s, first.wire(), "wire"));
        s.group("root", "Column", body);
        return s;
    }

    /** The same surface after the person answered: both legs of the one task, and what came back. */
    public Surface answered(String surfaceId, PartnerDesk.Exchange first, PartnerDesk.Exchange second) {
        Surface s = new Surface(surfaceId);
        List<String> body = new ArrayList<>();
        body.add(s.text("kicker", "Kicker", "A2A · agent to agent"));
        agentCard(s, first, body);
        List<PartnerDesk.State> all = new ArrayList<>(first.states());
        all.addAll(second.states());
        s.data().set("states", states(all));
        s.add("states", "TaskStates").set("states", Surface.path("/states"));
        body.add("states");
        if (second.receipt() != null) {
            ArrayNode entries = s.data().putArray("receipt");
            second.receipt().forEach((key, value) -> entries.addObject().put("key", String.valueOf(key)).put("value", plain(value)));
            s.add("receipt", "Receipt").set("entries", Surface.path("/receipt"));
            body.add("receipt");
        }
        body.add(s.text("opaque", "Note", "Our side never saw the partner’s tools or data: only these states, messages and this result."));
        List<PartnerDesk.Wire> messages = new ArrayList<>(first.wire());
        messages.addAll(second.wire());
        body.add(wire(s, messages, "wire"));
        s.group("root", "Column", body);
        return s;
    }

    private void agentCard(Surface s, PartnerDesk.Exchange exchange, List<String> body) {
        // the card exactly as it came over the wire: the answer to the first request
        JsonNode card = exchange.wire().stream().filter(w -> w.dir().equals("received")).findFirst()
                .map(w -> parse(w.body())).orElse(null);
        if (card == null || !card.hasNonNull("name")) return;
        ArrayNode skills = s.data().putArray("skills");
        card.path("skills").forEach(skill -> skills.add(skill.path("id").asText() + " · " + skill.path("name").asText()));
        ObjectNode view = s.add("agent", "AgentCard").put("name", card.path("name").asText())
                .put("description", card.path("description").asText());
        view.set("skills", Surface.path("/skills"));
        body.add("agent");
    }

    private ArrayNode states(List<PartnerDesk.State> states) {
        return json.valueToTree(states);
    }

    private String wire(Surface s, List<PartnerDesk.Wire> messages, String id) {
        s.data().set(id, json.valueToTree(messages));
        s.add(id, "Wire").put("title", "See the A2A messages").set("messages", Surface.path("/" + id));
        return id;
    }

    private JsonNode parse(String raw) {
        try {
            return json.readTree(raw);
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    public Surface trace(String surfaceId, List<AgentTools.Step> steps) {
        Surface s = new Surface(surfaceId);
        s.data().set("steps", json.valueToTree(steps));
        s.add("root", "Trace").set("steps", Surface.path("/steps"));
        return s;
    }

    /**
     * Turns a screen the model wrote (already checked by UiValidator) into the surface the phone gets.
     * Layout, text and buttons are the model's. For data components it only names what to show, and the
     * figures are filled in here from the services.
     */
    public Surface agentScreen(String surfaceId, String sessionId, JsonNode screen) {
        return agentScreen(surfaceId, sessionId, screen, Map.of());
    }

    /**
     * The screen the model designed. Its data components are drawn here from what the tools fetched this turn, so
     * the figures on them are the services', never the model's.
     */
    public Surface agentScreen(String surfaceId, String sessionId, JsonNode screen, Map<String, Object> fetched) {
        Surface s = new Surface(surfaceId);
        java.util.Set<String> drawn = new java.util.HashSet<>();
        Map<String, String> names = new LinkedHashMap<>();
        for (JsonNode c : screen.path("components")) {
            String own = c.path("id").asText();
            names.put(own, own.equals("root") ? "root" : "m" + names.size());
        }
        for (JsonNode c : screen.path("components")) {
            String id = names.get(c.path("id").asText());
            String type = c.path("component").asText();
            switch (type) {
                case "VoteChoices" -> s.group(id, "Column", voteInto(s, c.path("pollId").asText(null), id + "_"));
                case "ResultsChart" -> {
                    try {
                        s.group(id, "Column", resultsInto(s, c.path("pollId").asText(null), id + "_"));
                    } catch (RuleException e) {
                        s.text(id, "Note", "No vote results to show right now.");
                    }
                }
                case "InvoiceView" -> {
                    try {
                        s.group(id, "Column", invoiceInto(s, sessionId, c.path("invoiceId").asText(), id + "_"));
                    } catch (RuleException e) {
                        s.text(id, "Note", e.getMessage());
                    }
                }
                case "WeatherCard", "TalksCard", "CompanyCard", "CareersCard", "ContactCard", "SpeakersCard", "MenuCard",
                     "SlideCard", "CatchUpCard", "ProgrammeCard" -> {
                    String kind = AgentTools.DATA_CARDS.entrySet().stream().filter(e -> e.getValue().equals(type))
                            .map(Map.Entry::getKey).findFirst().orElseThrow();
                    if (fetched.containsKey(kind)) {
                        s.group(id, "Column", embed(s, companion(new AgentTools.Widget(kind, fetched.get(kind))), id + "_"));
                        drawn.add(kind);
                    }
                    else s.text(id, "Note", "That information was not fetched.");
                }
                default -> {
                    ObjectNode copy = s.add(id, type);
                    for (Map.Entry<String, JsonNode> property : c.properties()) {
                        switch (property.getKey()) {
                            case "id", "component" -> {}
                            case "children" -> {
                                ArrayNode children = copy.putArray("children");
                                property.getValue().forEach(child -> children.add(names.getOrDefault(child.asText(), "missing")));
                            }
                            default -> copy.set(property.getKey(), property.getValue().deepCopy());
                        }
                    }
                }
            }
        }
        if (!names.containsKey("root")) s.group("root", "Column", "m0");
        // the data the tools fetched is always on the screen, even when the model left its card out
        List<String> missing = new ArrayList<>();
        for (Map.Entry<String, Object> data : fetched.entrySet())
            if (AgentTools.DATA_CARDS.containsKey(data.getKey()) && !drawn.contains(data.getKey()))
                missing.add(embed(s, companion(new AgentTools.Widget(data.getKey(), data.getValue())), "d" + missing.size() + "_"));
        if (!missing.isEmpty()) {
            ObjectNode root = s.components().get("root");
            if (root != null && root.path("children").isArray()) missing.forEach(((ArrayNode) root.get("children"))::add);
            else {
                // a root without children (a lone Heading, say) moves into a new column with the data
                if (root != null) s.add("r0", root.path("component").asText()).setAll(root.deepCopy().put("id", "r0"));
                missing.add(0, root != null ? "r0" : "m0");
                s.group("root", "Column", missing);
            }
        }
        return s;
    }

    /**
     * Copies a whole card into a surface under a prefix: its components, the ids they point to, and its data with
     * the paths that read it. Returns the copied root.
     */
    private String embed(Surface into, Surface card, String prefix) {
        for (ObjectNode component : card.components().values()) {
            ObjectNode copy = component.deepCopy();
            copy.put("id", prefix + component.path("id").asText());
            rename(copy, prefix);
            into.add(copy.path("id").asText(), copy.path("component").asText()).setAll(copy);
        }
        into.data().set(prefix, card.data().deepCopy());
        return prefix + "root";
    }

    private static void rename(JsonNode node, String prefix) {
        if (node instanceof ObjectNode object) {
            if (object.has("@path") && object.size() == 1) {
                object.put("@path", "/" + prefix + object.path("@path").asText());
                return;
            }
            for (String key : List.of("children", "actions"))
                if (object.path(key).isArray()) {
                    ArrayNode renamed = JsonNodeFactory.instance.arrayNode();
                    object.path(key).forEach(child -> { if (child.isTextual()) renamed.add(prefix + child.asText()); else renamed.add(child); });
                    object.set(key, renamed);
                }
            if (object.path("child").isTextual()) object.put("child", prefix + object.path("child").asText());
            object.properties().forEach(e -> { if (!e.getKey().equals("children") && !e.getKey().equals("actions")) rename(e.getValue(), prefix); });
        } else if (node instanceof ArrayNode array) {
            array.forEach(item -> rename(item, prefix));
        }
    }

    private List<String> voteInto(Surface s, String wanted, String prefix) {
        PollService.State state = polls.state();
        String pollId = wanted == null || wanted.isBlank() ? state.pollId() : wanted;
        PollService.Poll poll = pollId == null ? null : polls.find(pollId).orElse(null);
        if (poll == null || !poll.id().equals(state.pollId()) || !state.open())
            return new ArrayList<>(List.of(s.text(prefix + "closed", "Note", "No vote is open for that question right now.")));
        List<String> options = new ArrayList<>();
        for (int i = 0; i < poll.o().size(); i++) {
            String id = prefix + "option" + (i + 1);
            ObjectNode option = s.add(id, "VoteOption").put("label", poll.o().get(i)).put("icon", String.valueOf(i + 1));
            option.set("action", Surface.event("vote", Surface.context().put("pollId", poll.id()).put("option", i + 1)));
            options.add(id);
        }
        s.add(prefix + "choices", "Choices").put("layout", "cards").set("children", array(options));
        return new ArrayList<>(List.of(prefix + "choices"));
    }

    // ---- companion cards: what the services returned, drawn here ----

    private static final List<String> CITIES = List.of("Casablanca", "Rabat", "Marrakech", "Tangier");

    /** The card the agent asked for, from the data its tool call fetched. */
    public Surface companion(AgentTools.Widget widget) {
        String id = id(widget.kind());
        return switch (widget.kind()) {
            case "weather" -> weather(id, (WeatherService.Forecast) widget.data());
            case "talks" -> talks(id, (CompanyService.Calendar) widget.data());
            case "company" -> companyInfo(id, (CompanyService.Section) widget.data());
            case "join" -> join(id, (CompanyService.Careers) widget.data());
            case "contact" -> contact(id, (CompanyService.Contact) widget.data());
            case "speakers" -> about(id);
            case "report" -> report(id);
            case "menu" -> menu(id);
            case "slide" -> {
                TalkService.Now now = (TalkService.Now) widget.data();
                yield now.slide() == null ? notStarted(id) : slide(id, now.slide(), true);
            }
            case "catchup" -> catchUp(id, (TalkService.CatchUp) widget.data());
            case "humour" -> humour(id, (live.talk.app.services.HumourService.Line) widget.data());
            case "trace" -> {
                @SuppressWarnings("unchecked") List<AgentTools.Step> steps = (List<AgentTools.Step>) widget.data();
                Surface s = new Surface(id);
                s.data().set("steps", json.valueToTree(steps));
                s.text("title", "Heading", "How I answered your last message");
                s.add("steps", "Trace").set("steps", Surface.path("/steps"));
                s.group("root", "Column", "title", "steps");
                yield s;
            }
            case "programme" -> programme(id, (live.talk.app.programme.ProgrammeService.Programme) widget.data());
            case "reserve" -> reserveForm(id, (live.talk.app.programme.ProgrammeService.Slot) widget.data());
            case "meeting" -> meetingForm(id, (String) widget.data());
            case "cvform" -> {
                var data = (Map<?, ?>) widget.data();
                yield cvForm(id, String.valueOf(data.get("fileName")), (String) data.get("message"), (String) data.get("path"));
            }
            case "tictactoe" -> ticTacToe(id, (live.talk.app.services.GameService.Game) widget.data());
            case "store" -> store(id, Shop.CATALOGUE, (Shop.Cart) widget.data());
            case "cart" -> cart(id, (Shop.Cart) widget.data());
            case "tracking" -> {
                AgentTools.Tracked t = (AgentTools.Tracked) widget.data();
                yield tracking(id, t.exchange(), t.order());
            }
            default -> throw new RuleException("Unknown card.");
        };
    }

    /**
     * The tic-tac-toe board. Free cells are tappable only on the person's turn; each tap names the game and the
     * cell, and the server decides whether the move stands. The AI's line is its own, and the result is the code's.
     */
    public Surface ticTacToe(String surfaceId, live.talk.app.services.GameService.Game game) {
        Surface s = new Surface(surfaceId);
        List<String> body = new ArrayList<>();
        body.add(s.text("title", "Heading", "Tic-tac-toe: you (X) vs the AI (O)"));
        if (game.says() != null) body.add(s.text("says", "Provocation", game.says()));
        boolean yours = game.status().equals(live.talk.app.services.GameService.YOUR_TURN);
        List<String> cells = new ArrayList<>();
        for (int i = 0; i < 9; i++) {
            String mark = game.cells().get(i);
            String id = "cell" + (i + 1);
            ObjectNode cell = s.add(id, "Cell").put("mark", mark)
                    .put("label", "Cell " + (i + 1) + (mark.isEmpty() ? ", free" : ", " + mark));
            if (game.line().contains(i + 1)) cell.put("win", true);
            if (yours && mark.isEmpty())
                cell.set("action", Surface.event("ttt", Surface.context().put("gameId", game.id()).put("cell", i + 1)));
            cells.add(id);
        }
        body.add(s.group("board", "Board", cells));
        body.add(s.text("status", "Note", switch (game.status()) {
            case live.talk.app.services.GameService.YOUR_TURN -> game.free().size() == 9 ? "You start: tap a square." : "Your turn.";
            case live.talk.app.services.GameService.WON -> "You win! The rules are checked in code, so it counts.";
            case live.talk.app.services.GameService.LOST -> "The AI wins this one.";
            case live.talk.app.services.GameService.DRAW -> "A draw.";
            default -> "The AI is thinking…";
        }));
        if (game.over()) {
            s.add("again", "Button").put("label", "Play again").put("primary", true)
                    .set("action", Surface.event("ttt_new", Surface.context()));
            body.add("again");
        }
        s.group("body", "Column", body);
        s.group("root", "Card", "body");
        return s;
    }

    public Surface weather(String surfaceId, WeatherService.Forecast f) {
        Surface s = new Surface(surfaceId);
        ObjectNode now = s.data().putObject("now");
        now.put("temperature", f.temperature()).put("sky", f.sky()).put("icon", f.icon()).put("wind", f.wind());
        s.data().set("days", json.valueToTree(f.days()));
        ObjectNode card = s.add("weather", "Weather")
                .put("city", f.country().isEmpty() ? f.city() : f.city() + ", " + f.country()).put("tip", f.tip());
        card.set("now", Surface.path("/now"));
        card.set("days", Surface.path("/days"));
        if (f.eventDay() != null) {
            s.data().set("eventDay", json.valueToTree(f.eventDay()));
            card.set("eventDay", Surface.path("/eventDay"));
        }
        s.add("source", "Link").put("label", "Weather data by Open-Meteo.com (CC BY 4.0)").put("url", "https://open-meteo.com/");
        s.group("root", "Column", "weather", "source");
        return s;
    }

    /** No event city is set and none was named. */
    public Surface pickCity(String surfaceId, boolean agent) {
        Surface s = new Surface(surfaceId);
        s.text("title", "Heading", "Weather where?");
        List<String> buttons = new ArrayList<>();
        for (int i = 0; i < CITIES.size(); i++)
            buttons.add(s.button("city" + i, CITIES.get(i), false, "weather", Surface.context().put("city", CITIES.get(i))));
        s.group("cities", "Row", buttons);
        List<String> body = new ArrayList<>(List.of("title", "cities"));
        if (agent) body.add(s.text("more", "Note", "Or ask me about any other city."));
        s.group("body", "Column", body);
        s.group("root", "Card", "body");
        return s;
    }

    /** Acme's day at the event: every session in time order, the bookable ones with their places and a reserve button. */
    public Surface programme(String surfaceId, live.talk.app.programme.ProgrammeService.Programme programme) {
        Surface s = new Surface(surfaceId);
        List<String> body = new ArrayList<>();
        body.add(s.text("kicker", "Kicker", "Acme at " + programme.event() + " · " + dayOf(programme.date())));
        body.add(s.text("title", "Heading", "Our programme"));
        body.add(s.text("place", "Note", programme.place()));
        int i = 0;
        for (var slot : programme.sessions()) {
            var session = slot.session();
            String id = "item" + i++;
            List<String> detail = new ArrayList<>(List.of(session.room()));
            if (session.with() != null) detail.add("avec " + session.with());
            if (session.detail() != null) detail.add(session.detail());
            ObjectNode item = s.add(id, "ProgrammeItem")
                    .put("time", session.end() == null ? session.start() : session.start() + "–" + session.end())
                    .put("title", session.title()).put("detail", String.join(" · ", detail))
                    .put("tag", session.bookable() ? (session.kind().equals("workshop") ? "Workshop" : "Espace Acme") + (slot.seatsLeft() == 0 ? " · full" : " · reserve")
                            : session.kind().equals("talk") ? "Talk · free access" : "Espace Acme · free access");
            if (session.bookable()) {
                item.put("seatsLeft", slot.seatsLeft());
                if (slot.seatsLeft() > 0) item.set("action", Surface.event("reserve", Surface.context().put("sessionId", session.id())));
            }
            body.add(id);
        }
        s.group("root", "Column", body);
        return s;
    }

    /** The reservation form. What the person types goes from the phone to the programme service, not to the agent. */
    public Surface reserveForm(String surfaceId, live.talk.app.programme.ProgrammeService.Slot slot) {
        Surface s = new Surface(surfaceId);
        var session = slot.session();
        s.add("form", "ReserveForm").put("sessionId", session.id()).put("title", session.title())
                .put("when", (session.end() == null ? session.start() : session.start() + "–" + session.end()))
                .put("room", session.room()).put("seatsLeft", slot.seatsLeft());
        s.group("root", "Column", "form");
        return s;
    }

    /** The start of a meeting request: the phone then asks for the details itself, and they never reach the agent. */
    public Surface meetingForm(String surfaceId, String topic) {
        Surface s = new Surface(surfaceId);
        s.add("form", "MeetingForm").put("topic", live.talk.app.programme.SheetOutbox.TOPICS.containsKey(topic) ? topic : "other");
        s.group("root", "Column", "form");
        return s;
    }

    /**
     * The start of an application to Acme: the phone asks for how to reach the person (and their few words, if not
     * given yet), shows it all and sends it on their yes.
     */
    public Surface cvForm(String surfaceId, String fileName, String message, String path) {
        Surface s = new Surface(surfaceId);
        var form = s.add("form", "CvForm").put("fileName", fileName);
        if (message != null && !message.isBlank()) form.put("message", message.strip().substring(0, Math.min(message.strip().length(), Applications.MAX_MESSAGE)));
        if (path != null && !path.isBlank()) form.put("path", path);
        s.group("root", "Column", "form");
        return s;
    }

    private static String dayOf(String isoDate) {
        return java.time.LocalDate.parse(isoDate).format(java.time.format.DateTimeFormatter.ofPattern("d MMMM", java.util.Locale.ENGLISH));
    }

    /** A developer joke or excuse, from HumourService's checked list, with a button for another one. */
    public Surface humour(String surfaceId, live.talk.app.services.HumourService.Line line) {
        Surface s = new Surface(surfaceId);
        boolean french = line.language().equals("French");
        String kicker = line.kind().equals("excuse") ? (french ? "Excuse de développeur" : "Developer excuse")
                : (french ? "Blague de développeur" : "Developer joke");
        String again = line.kind().equals("excuse") ? (french ? "Une autre excuse" : "Another excuse")
                : (french ? "Une autre blague" : "Another joke");
        List<String> body = new ArrayList<>();
        body.add(s.text("kicker", "Kicker", kicker));
        body.add(s.text("line", "Provocation", line.text()));
        body.add(s.button("again", again, false, "ask", Surface.context().put("text", again)));
        s.group("root", "Column", body);
        return s;
    }

    public Surface talks(String surfaceId, CompanyService.Calendar calendar) {
        Surface s = new Surface(surfaceId);
        long days = calendar.daysAway();
        List<String> body = new ArrayList<>();
        body.add(s.text("kicker", "Kicker", "Acme at " + calendar.event()));
        body.add(s.text("countdown", "Heading", days > 1 ? "In " + days + " days" : days == 1 ? "Tomorrow"
                : days == 0 ? "It’s today" : "This event has passed"));
        int i = 0;
        for (CompanyService.Talk talk : calendar.talks()) body.add(talkSlot(s, "talk" + i++, talk, false));
        body.add(s.button("sky", "Weather that day", false, "weather", Surface.context()));
        s.group("root", "Column", body);
        return s;
    }

    public Surface companyInfo(String surfaceId, CompanyService.Section section) {
        Surface s = new Surface(surfaceId);
        List<String> body = new ArrayList<>();
        body.add(s.text("title", "Heading", section.title()));
        body.add(s.text("sub", "Note", "From company.com, checked " + section.checked()));
        if (!section.figures().isEmpty()) {
            s.data().set("stats", json.valueToTree(section.figures()));
            s.add("stats", "StatStrip").set("stats", Surface.path("/stats"));
            body.add("stats");
        }
        if (!section.shares().isEmpty()) {
            s.data().set("shares", json.valueToTree(section.shares()));
            ObjectNode bars = s.add("shares", "ShareBars").put("title", section.points().isEmpty() ? "" : section.points().get(0));
            bars.set("shares", Surface.path("/shares"));
            body.add("shares");
        } else {
            ArrayNode items = s.add("points", "Bullets").putArray("items");
            section.points().forEach(items::add);
            body.add("points");
        }
        s.add("source", "Link").put("label", "Read it on company.com").put("url", section.url());
        body.add("source");
        List<String> more = new ArrayList<>();
        for (String other : company.sections())
            if (!other.equals(section.id()) && more.size() < 3)
                more.add(s.button("more_" + more.size(), company.about(other).title(), false, "company",
                        Surface.context().put("section", other)));
        more.add(s.button("jobs", "Join Acme", true, "join", Surface.context()));
        s.group("more", "Row", more);
        s.group("body", "Column", body);
        s.group("card", "Card", "body");
        s.group("root", "Column", "card", "more");
        return s;
    }

    public Surface join(String surfaceId, CompanyService.Careers careers) {
        Surface s = new Surface(surfaceId);
        List<String> body = new ArrayList<>();
        body.add(s.text("title", "Heading", careers.focus() == null ? "Where are you in your career?" : "Your path"));
        List<String> options = new ArrayList<>();
        for (CompanyService.CareerPath path : careers.paths()) {
            if (path.id().equals(careers.focus())) {
                body.add(s.text("match", "Text", path.text()));
                continue;
            }
            String id = "path_" + path.id();
            ObjectNode option = s.add(id, "VoteOption").put("label", path.label());
            option.set("action", Surface.event("join", Surface.context().put("path", path.id())));
            options.add(id);
        }
        s.add("paths", "Choices").put("layout", "cards").set("children", array(options));
        body.add("paths");
        body.add(s.text("applyTitle", "Note", "Ready to apply? Attach your CV (PDF or Word) with the paperclip next to the message box, "
                + "then answer a few questions. You check everything before it is sent."));
        body.add(s.button("attach", "Attach my CV", true, "attach", Surface.context().put("path", careers.focus() == null ? "" : careers.focus())));
        s.add("careers", "Link").put("label", "Open the careers page (in French)").put("url", careers.url());
        body.add("careers");
        body.add(s.text("private", "Note", "Your application goes to Acme’s recruiting team, under Moroccan law 09-08."));
        s.group("root", "Column", body);
        return s;
    }

    public Surface contact(String surfaceId, CompanyService.Contact contact) {
        Surface s = new Surface(surfaceId);
        List<String> body = new ArrayList<>();
        body.add(s.text("kicker", "Kicker", "Contact"));
        boolean speakers = "speakers".equals(contact.reason());
        body.add(s.text("title", "Heading", speakers ? "Reach the speakers" : "Reach Acme"));
        String ask = "To ask the speakers, turn on “Ask the speakers” below, then type your question and send it.";
        if (speakers) body.add(s.text("ask", "Text", ask));
        int i = 0;
        for (CompanyService.Channel channel : contact.channels()) {
            if (!channel.url().startsWith("https://")) continue;
            String id = "channel" + i++;
            s.add(id, "Link").put("label", channel.label()).put("url", channel.url());
            body.add(id);
        }
        if (!speakers) body.add(s.text("ask", "Note", ask));
        if (!speakers) body.add(s.button("meet", "Ask for a meeting with the team", true, "meeting",
                Surface.context().put("topic", "jobs".equals(contact.reason()) ? "jobs" : "business")));
        body.add(s.text("scope", "Note", "These are Acme’s public pages. A meeting request goes to the Acme team only after you check it and say yes."));
        s.group("body", "Column", body);
        s.group("root", "Card", "body");
        return s;
    }

    /** The take-home report: a file the app serves itself. */
    public static final String REPORT = "/rapport-demo-conf.pdf";

    public Surface report(String surfaceId) {
        Surface s = new Surface(surfaceId);
        s.text("title", "Heading", "The talk, to take with you");
        s.text("text", "Text", "A short report in French: the main idea, how the app is built, a checklist for your own agent, and what to try on Monday.");
        s.add("file", "Link").put("label", "Download the report (PDF)").put("url", REPORT);
        s.group("body", "Column", "title", "text", "file");
        s.group("root", "Card", "body");
        return s;
    }

    /** Scrum and Kanban side by side: the same for everyone, so it needs no model. */
    public Surface compare(String surfaceId) {
        Surface s = new Surface(surfaceId);
        s.text("title", "Heading", "Scrum and Kanban, side by side");
        s.text("scrum", "Kicker", "Scrum");
        ArrayNode scrum = s.add("scrum_points", "Bullets").putArray("items");
        scrum.add("Work in Sprints of one month or less");
        scrum.add("Three roles: Product Owner, Scrum Master, Developers");
        scrum.add("The team commits to one goal for each Sprint");
        scrum.add("Fits a team building a product step by step");
        s.text("kanban", "Kicker", "Kanban");
        ArrayNode kanban = s.add("kanban_points", "Bullets").putArray("items");
        kanban.add("Work flows continuously, with no required Sprints");
        kanban.add("No new roles to start");
        kanban.add("A limit on the work in progress at each step");
        kanban.add("Fits a team whose requests arrive at any time");
        s.text("takeaway", "Provocation", "Many teams mix the two. Start from the problem, not the label.");
        s.group("body", "Column", "title", "scrum", "scrum_points", "kanban", "kanban_points", "takeaway");
        s.group("root", "Card", "body");
        return s;
    }

    public Surface menu(String surfaceId) {
        Surface s = new Surface(surfaceId);
        s.text("title", "Heading", "What I can do for you");
        s.text("intro", "Note", "Tap one, or just ask me in your own words: English, French or Arabic.");
        // {group, label, action, icon (a name the phone draws as an icon), hint}
        String[][][] groups = {
            {{"Right now"},
                {"Where are we?", "now", "pin", "The slide on the big screen"},
                {"Catch me up", "catchup", "history", "What you missed, in a few lines"},
                {"Live results", "results", "chart", "How the room voted"},
                {"Take-home report", "report", "download", "The talk as a PDF, in French"},
                {"Tic-tac-toe", "game", "game", "A quick game against the agent"},
                {"Demo store", "store", "bag", "Shop with demo credits, track your order"}},
            {{"The event"},
                {"Programme", "programme", "calendar", "Talks and workshops, reserve a seat"},
                {"Speakers", "about", "mic", "Who is on stage today"},
                {"Weather", "weather", "sun", "This week and on talk day"}},
            {{"Acme"},
                {"About Acme", "company", "building", "Who we are in Casablanca, and what we do"},
                {"Join Acme", "join", "work", "Open roles, send your CV"},
                {"Contact", "contact", "mail", "Talk to the Acme team"}},
            {{"Learn"},
                {"Is my team the right size?", "team", "chart", "A slider, checked against the Scrum Guide"},
                {"Compare two ideas", "compare", "chat", "Scrum and Kanban, side by side"}},
            {{"Market"},
                {"Add tools for this visit", "market", "plug", "Currency, units, timer, dice… gone when you leave"}}};
        List<String> root = new ArrayList<>(List.of("title", "intro"));
        for (int g = 0; g < groups.length; g++) {
            String kicker = "group" + g;
            s.text(kicker, "Kicker", groups[g][0][0]);
            List<String> options = new ArrayList<>();
            for (int i = 1; i < groups[g].length; i++) {
                String[] entry = groups[g][i];
                String id = "do_" + entry[1];
                ObjectNode option = s.add(id, "VoteOption").put("label", entry[0]).put("icon", entry[2]).put("hint", entry[3]);
                // an entry with a fifth cell is a preset question the person's agent answers
                option.set("action", entry.length > 4 ? Surface.event("ask", Surface.context().put("text", entry[4]))
                        : Surface.event(entry[1], Surface.context()));
                options.add(id);
            }
            s.add("choices" + g, "Choices").put("layout", "list").set("children", array(options));
            root.add(kicker);
            root.add("choices" + g);
        }
        s.group("root", "Column", root.toArray(String[]::new));
        return s;
    }

    // ---- the talk itself: only what the big screen has shown ----

    public Surface notStarted(String surfaceId) {
        Surface s = new Surface(surfaceId);
        s.text("title", "Heading", "The talk has not started yet");
        s.text("text", "Text", "Stay here: the bar at the top follows the big screen once it begins.");
        s.group("body", "Column", "title", "text");
        s.group("root", "Card", "body");
        return s;
    }

    /**
     * The live bar at the top of the phone. It keeps one surface id, so the phone updates it in place and it
     * stays open or closed as the person left it. It is built from what the room has seen, like every talk card.
     */
    public Surface nowBar(TalkService.Now now) {
        Surface s = new Surface("now_live");
        TalkService.Slide slide = now.slide();
        List<String> body = new ArrayList<>();
        List<String> actions = new ArrayList<>();
        if (slide == null) {
            s.data().put("title", "The talk has not started yet. This bar follows it live.");
        } else {
            s.data().put("title", slide.title());
            if (!slide.chapter().isEmpty() && !slide.chapter().equals(slide.title()))
                body.add(s.text("chapter", "Kicker", slide.chapter()));
            if (!slide.points().isEmpty()) {
                s.data().set("points", json.valueToTree(slide.points()));
                ArrayNode items = s.add("points", "Bullets").putArray("items");
                for (int i = 0; i < Math.min(8, slide.points().size()); i++) items.add(Surface.path("/points/" + i));
                body.add("points");
            }
            TalkService.VoteInfo vote = slide.vote();
            if (vote != null && vote.state().equals("open"))
                body.add(s.button("vote_now", "Voting is open · Vote", true, "tovote", Surface.context()));
            if (vote != null && vote.state().equals("coming"))
                body.add(s.text("vote_note", "Note", "The question appears when voting opens."));
            if (vote != null && vote.state().equals("closed") && vote.results() != null)
                body.add(bars(s, "figures", vote));
            if (slide.takeaway() != null) body.add(s.text("takeaway", "Provocation", slide.takeaway()));
            body.add(s.button("ask", "Ask the speakers about it", false, "compose",
                    Surface.context().put("text", "About “" + slide.title() + "”: ")));
            actions.add(s.button("more", "More on this slide", false, "slide",
                    Surface.context().put("number", slide.number())));
            actions.add(s.button("catch", "⏪ Catch me up", false, "catchup", Surface.context()));
        }
        ObjectNode panel = s.add("root", "NowPanel").put("number", slide == null ? 0 : slide.number())
                .put("total", slide == null ? 0 : slide.total());
        panel.set("title", Surface.path("/title"));
        panel.set("children", array(body));
        panel.set("actions", array(actions));
        return s;
    }

    public Surface slide(String surfaceId, TalkService.Slide slide, boolean current) {
        Surface s = new Surface(surfaceId);
        List<String> body = new ArrayList<>();
        body.add(s.text("kicker", "Kicker", (current ? "On screen now · " : "") + "slide " + slide.number() + " of " + slide.total()
                + (slide.chapter().isEmpty() || slide.chapter().equals(slide.title()) ? "" : " · " + slide.chapter())));
        s.data().put("title", slide.title());
        s.add("title", "Heading").set("text", Surface.path("/title"));
        body.add("title");
        if (!slide.points().isEmpty()) {
            s.data().set("points", json.valueToTree(slide.points()));
            ArrayNode items = s.add("points", "Bullets").putArray("items");
            // a catalog list holds eight lines
            for (int i = 0; i < Math.min(8, slide.points().size()); i++) items.add(Surface.path("/points/" + i));
            body.add("points");
        }
        if (slide.takeaway() != null) body.add(s.text("takeaway", "Provocation", slide.takeaway()));
        TalkService.VoteInfo vote = slide.vote();
        if (vote != null) {
            String state = switch (vote.state()) {
                case "open" -> "Voting is open: your voting card is in this chat.";
                case "coming" -> "The question appears when the speaker opens the vote.";
                default -> vote.results() == null ? "This vote closed with no votes." : "Voting has closed. " + counted(vote.total()) + ".";
            };
            body.add(s.text("vote", "Text", state));
            if (vote.results() != null) body.add(bars(s, "figures", vote));
        } else if (slide.points().isEmpty()) {
            body.add(s.text("empty", "Note", "Nothing more has been revealed on this slide yet."));
        }
        int n = 0;
        for (var topic : slide.notes()) {
            String heading = s.text("note_title" + n, "Kicker", "Go deeper · " + topic.title());
            ArrayNode lines = s.add("note" + n, "Bullets").putArray("items");
            topic.points().forEach(lines::add);
            body.add(heading);
            body.add("note" + n++);
        }
        if (vote == null && !slide.complete())
            body.add(s.text("more", "Note", "More appears as the speaker reveals it. The bar at the top is live."));
        List<String> buttons = new ArrayList<>();
        if (explainer.available() && SlideExplainer.explainable(slide))
            buttons.add(s.button("explain", "✨ Explain it simply", true, "explain", Surface.context().put("number", slide.number())));
        buttons.add(s.button("catch", "Catch me up", false, "catchup", Surface.context()));
        buttons.add(s.button("ask", "Ask the speakers about it", false, "compose",
                Surface.context().put("text", "About “" + slide.title() + "”: ")));
        s.group("body", "Column", body);
        s.group("card", "Card", "body");
        s.group("actions", "Row", buttons);
        s.group("root", "Column", "card", "actions");
        return s;
    }

    public Surface explanation(String surfaceId, TalkService.Slide slide, SlideExplainer.Explanation text) {
        Surface s = new Surface(surfaceId);
        s.text("kicker", "Kicker", "In plain words · slide " + slide.number());
        s.text("title", "Heading", slide.title());
        s.text("plain", "Text", text.plain());
        s.text("why_label", "Kicker", "Why it matters");
        s.text("why", "Text", text.why());
        s.text("by", "Note", "✦ Written by AI from this slide’s words, once for the whole room. It can be wrong: the speakers have the last word.");
        s.group("body", "Column", "kicker", "title", "plain", "why_label", "why", "by");
        s.group("root", "Card", "body");
        return s;
    }

    public Surface catchUp(String surfaceId, TalkService.CatchUp recap) {
        if (TalkService.WAITING.equals(recap.status())) return notStarted(surfaceId);
        Surface s = new Surface(surfaceId);
        List<String> body = new ArrayList<>();
        body.add(s.text("kicker", "Kicker", "Catch me up · slide " + recap.current() + " of " + recap.total()));
        body.add(s.text("title", "Heading", recap.covered().isEmpty() && recap.votes().isEmpty()
                ? "You haven’t missed anything yet" : "The talk so far"));
        int i = 0;
        for (TalkService.Item item : recap.covered()) {
            String id = "step" + i++;
            ObjectNode entry = s.add(id, "TimelineItem").put("number", String.valueOf(item.number()))
                    .put("title", item.title()).put("highlight", item.highlight()).put("current", item.current());
            if (item.takeaway() != null) entry.put("takeaway", item.takeaway());
            entry.set("action", Surface.event("slide", Surface.context().put("number", item.number())));
            body.add(id);
        }
        if (!recap.covered().isEmpty()) body.add(s.text("hint", "Note", "Tap any step to open that slide."));
        if (!recap.votes().isEmpty()) body.add(s.text("voted", "Kicker", "What the room voted"));
        int v = 0;
        for (TalkService.VoteInfo vote : recap.votes()) {
            String id = "voted" + v++;
            s.text(id + "_q", "Text", vote.question());
            body.add(id + "_q");
            body.add(bars(s, id, vote));
        }
        body.add(s.button("live", "📍 Where are we now?", true, "now", Surface.context()));
        s.group("root", "Column", body);
        return s;
    }

    /** A closed vote's figures, from the voting service. */
    private String bars(Surface s, String id, TalkService.VoteInfo vote) {
        ArrayNode lines = s.data().putArray(id);
        vote.results().forEach(l -> lines.addObject().put("option", l.option())
                .put("votes", Math.round(l.percent() * vote.total() / 100f)).put("percent", l.percent()));
        s.data().put(id + "_total", vote.total());
        ObjectNode chart = s.add(id, "ResultChart").put("chart", "bars").put("highlight", 0);
        chart.set("results", Surface.path("/" + id));
        chart.set("total", Surface.path("/" + id + "_total"));
        return id;
    }

    private static String counted(int n) {
        return n + (n == 1 ? " vote" : " votes");
    }

    // ---- helpers ----

    /** A2A carries numbers as doubles; 80.0 reads as 80. */
    private static String plain(Object value) {
        return value instanceof Double d && d == Math.rint(d) ? String.valueOf(d.longValue()) : String.valueOf(value);
    }

    private static void figures(ObjectNode data, String prefix, ResultsService.Results r) {
        data.put(prefix + "question", r.question()).put(prefix + "total", r.total());
        ArrayNode lines = data.putArray(prefix + "results");
        r.results().forEach(l -> lines.addObject().put("option", l.option()).put("votes", l.votes()).put("percent", l.percent()));
    }

    private static void chart(Surface s, String id, String style, int highlight, String prefix) {
        ObjectNode chart = s.add(id, "ResultChart").put("chart", style).put("highlight", highlight);
        chart.set("results", Surface.path("/" + prefix + "results"));
        chart.set("total", Surface.path("/" + prefix + "total"));
    }

    private static ArrayNode optionList(ObjectNode data) {
        return data.has("options") ? (ArrayNode) data.get("options") : data.putArray("options");
    }

    private ArrayNode array(List<String> values) {
        ArrayNode list = json.createArrayNode();
        values.forEach(list::add);
        return list;
    }

    private static String layout(JsonNode design) {
        String layout = design == null ? "" : design.path("layout").asText();
        return layout.equals("grid") || layout.equals("spectrum") ? layout : "cards";
    }

    private static String votes(int n) {
        return n + (n == 1 ? " vote" : " votes");
    }

    private static String designedBy(ScreenDirector.Screen screen, String what) {
        // the companion signs what it made: the screens draw it beside this note, thinking, then pleased
        if (screen != null && "generating".equals(screen.status())) return "✦ The companion is designing this card…";
        if (screen != null && "ai".equals(screen.source()))
            return "✦ " + what + " designed by the companion in " + String.format(java.util.Locale.ROOT, "%.1f", screen.millis() / 1000.0)
                    + " s · options and numbers from the voting service";
        return "✦ Standard " + what.toLowerCase(java.util.Locale.ROOT) + " (no AI design)";
    }
}
