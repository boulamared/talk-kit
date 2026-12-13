package live.talk.app.services;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import live.talk.app.core.Changes;
import live.talk.app.core.Pending;
import live.talk.app.core.RuleException;
import live.talk.app.core.Trace;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * The demo store: a few made-up products, a cart per phone, demo credits and orders that track themselves. Nothing
 * is real: no money, no stock, nothing ships. The cart is ours; the orders belong to the Shop agent, which alone
 * calls place(), the way another team's service would own them.
 */
@Service
public class Shop {
    /** Each phone starts with this many demo credits. */
    public static final int CREDITS = 100, MAX_QTY = 5;

    public record Product(String id, String name, String blurb, int price, String art) {}

    public record Line(Product product, int qty, int subtotal) {}

    public record Cart(List<Line> lines, int count, int total, int balance) {}

    public record Step(String label, long at, boolean done) {}

    public record Order(String id, List<Line> lines, int total, long at, String status, List<Step> steps) {}

    /** The art is one of the drawings the phone's catalog knows; the agent can never send a picture of its own. */
    public static final List<Product> CATALOGUE = List.of(
            new Product("lion-tee", "Mascot T-shirt", "Soft cotton, with the companion on the front.", 30, "tee"),
            new Product("standup-mug", "Stand-up mug", "Holds exactly one stand-up's worth of coffee.", 15, "mug"),
            new Product("sprint-cap", "Sprint cap", "Shade for the long sprints.", 20, "cap"),
            new Product("backlog-tote", "Backlog tote", "Carries the whole backlog, already groomed.", 18, "tote"),
            new Product("retro-notebook", "Retro notebook", "What went well, and what to change.", 12, "notebook"),
            new Product("sticker-pack", "Sticker pack", "MCP, A2A and A2UI, for your laptop.", 5, "stickers"),
            new Product("velocity-hoodie", "Velocity hoodie", "Warm, fast, and free of story points.", 45, "hoodie"),
            new Product("pairing-bottle", "Pairing bottle", "One bottle, two straws.", 14, "bottle"));

    /** How an order moves, in seconds after it was placed: quick, so the room can watch it arrive during the talk. */
    private static final Object[][] JOURNEY = {{"Order placed", 0}, {"Paid with demo credits", 0}, {"Packed", 30},
            {"Shipped", 75}, {"Out for delivery", 120}, {"Delivered", 180}};

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

    private final JdbcClient db;
    private final Trace trace;
    private final Changes changes;

    public Shop(JdbcClient db, Trace trace, Changes changes) {
        this.db = db;
        this.trace = trace;
        this.changes = changes;
    }

    public List<Product> catalogue() {
        return CATALOGUE;
    }

    public Product product(String id) {
        return CATALOGUE.stream().filter(p -> p.id().equals(id)).findFirst()
                .orElseThrow(() -> new RuleException("That product is not in the store."));
    }

    // ---- the cart: ours, on this phone only ----

    public Cart cart(String session) {
        List<Line> lines = new ArrayList<>();
        db.sql("SELECT product_id, qty FROM shop_cart WHERE session_id = ? AND qty > 0 ORDER BY rowid").param(session)
                .query((rs, i) -> new Object[] {rs.getString(1), rs.getInt(2)}).list()
                .forEach(r -> CATALOGUE.stream().filter(p -> p.id().equals(r[0])).findFirst()
                        .ifPresent(p -> lines.add(new Line(p, (int) r[1], p.price() * (int) r[1]))));
        return new Cart(lines, lines.stream().mapToInt(Line::qty).sum(), lines.stream().mapToInt(Line::subtotal).sum(), balance(session));
    }

    /** Adds (or with a negative change, removes) some of one product. */
    public Cart add(String session, String productId, int change) {
        Product p = product(productId);
        int now = db.sql("SELECT COALESCE(MAX(qty), 0) FROM shop_cart WHERE session_id = ? AND product_id = ?")
                .params(session, p.id()).query(Integer.class).single();
        return set(session, p.id(), now + change);
    }

    public Cart set(String session, String productId, int qty) {
        Product p = product(productId);
        int kept = Math.max(0, Math.min(MAX_QTY, qty));
        if (kept == 0) db.sql("DELETE FROM shop_cart WHERE session_id = ? AND product_id = ?").params(session, p.id()).update();
        else db.sql("INSERT INTO shop_cart (session_id, product_id, qty) VALUES (?, ?, ?) "
                + "ON CONFLICT (session_id, product_id) DO UPDATE SET qty = excluded.qty").params(session, p.id(), kept).update();
        trace.log("ShopService", "update_cart", true);
        return cart(session);
    }

    public int balance(String session) {
        return CREDITS - db.sql("SELECT COALESCE(SUM(total), 0) FROM shop_order WHERE session_id = ?").param(session)
                .query(Integer.class).single();
    }

    /** The checkout: what the confirm card shows. Nothing is paid until the person says yes. */
    public Pending.Order propose(String session) {
        Cart cart = cart(session);
        boolean ok = !cart.lines().isEmpty() && cart.total() <= cart.balance();
        trace.log("ShopService", "propose_order", ok);
        if (cart.lines().isEmpty()) throw new RuleException("Your cart is empty.");
        if (cart.total() > cart.balance())
            throw new RuleException("That costs " + cart.total() + " credits and you have " + cart.balance() + ". Take something out.");
        List<Pending.Order.Item> items = cart.lines().stream().map(l -> new Pending.Order.Item(l.product().id(), l.qty())).toList();
        String summary = String.join(", ", cart.lines().stream().map(l -> l.qty() + " × " + l.product().name()).toList());
        return new Pending.Order(items, cart.total(), summary);
    }

    // ---- the orders: the Shop agent's ----

    /** Called by the Shop agent only. The prices are the catalogue's, whatever the proposal said. */
    public Order place(String session, Pending.Order proposed) {
        if (proposed.items() == null || proposed.items().isEmpty()) throw new RuleException("Your cart is empty.");
        Map<String, Integer> items = new LinkedHashMap<>();
        for (Pending.Order.Item item : proposed.items()) {
            Product p = product(item.productId());
            if (item.qty() < 1 || item.qty() > MAX_QTY) throw new RuleException("At most " + MAX_QTY + " of each product.");
            items.merge(p.id(), item.qty(), Integer::sum);
        }
        int total = items.entrySet().stream().mapToInt(e -> product(e.getKey()).price() * e.getValue()).sum();
        if (total != proposed.total()) throw new RuleException("The prices changed. Please check out again.");
        synchronized (this) {
            int balance = balance(session);
            if (total > balance) throw new RuleException("That costs " + total + " credits and you have " + balance + ".");
            String id = "ORD-" + code();
            String encoded = String.join(",", items.entrySet().stream().map(e -> e.getKey() + ":" + e.getValue()).toList());
            db.sql("INSERT INTO shop_order (id, session_id, items, total, at) VALUES (?, ?, ?, ?, ?)")
                    .params(id, session, encoded, total, System.currentTimeMillis()).update();
            // what was ordered leaves the cart; anything added since stays
            items.forEach((product, qty) -> db.sql("UPDATE shop_cart SET qty = qty - ? WHERE session_id = ? AND product_id = ?")
                    .params(qty, session, product).update());
            db.sql("DELETE FROM shop_cart WHERE session_id = ? AND qty <= 0").param(session).update();
            trace.log("ShopAgent (A2A)", "place-order", true);
            changes.bump();
            return order(session, id);
        }
    }

    public List<Order> orders(String session) {
        return db.sql("SELECT id FROM shop_order WHERE session_id = ? ORDER BY at DESC LIMIT 20").param(session)
                .query(String.class).list().stream().map(id -> order(session, id)).toList();
    }

    /** One of this phone's orders, with where it is now. An order of another phone is not found. */
    public Order order(String session, String id) {
        var rows = db.sql("SELECT items, total, at FROM shop_order WHERE id = ? AND session_id = ?").params(id, session)
                .query((rs, i) -> new Object[] {rs.getString(1), rs.getInt(2), rs.getLong(3)}).list();
        if (rows.isEmpty()) throw new RuleException("No order " + id + " on this phone.");
        Object[] row = rows.get(0);
        List<Line> lines = new ArrayList<>();
        for (String part : ((String) row[0]).split(",")) {
            String[] pq = part.split(":");
            Product p = product(pq[0]);
            int qty = Integer.parseInt(pq[1]);
            lines.add(new Line(p, qty, p.price() * qty));
        }
        long at = (long) row[2];
        long now = System.currentTimeMillis();
        List<Step> steps = new ArrayList<>();
        String status = (String) JOURNEY[0][0];
        for (Object[] step : JOURNEY) {
            long when = at + ((Integer) step[1]) * 1000L;
            boolean done = now >= when;
            if (done) status = (String) step[0];
            steps.add(new Step((String) step[0], when, done));
        }
        return new Order(id, lines, (int) row[1], at, status, steps);
    }

    /** The latest order of this phone, or null. */
    public Order latest(String session) {
        List<Order> all = orders(session);
        return all.isEmpty() ? null : all.get(0);
    }

    /** Starts the store over, for a rehearsal or a new talk. */
    public void clearAll() {
        db.sql("DELETE FROM shop_cart").update();
        db.sql("DELETE FROM shop_order").update();
        changes.bump();
    }

    private static String code() {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 6; i++) b.append(LETTERS.charAt(RANDOM.nextInt(LETTERS.length())));
        return b.toString();
    }
}
