package live.talk.app.services;

import java.util.List;
import live.talk.app.core.Pending;
import live.talk.app.core.RuleException;
import live.talk.app.core.Trace;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** Demo invoices of a fictional customer, Amina. Each session gets its own copy and wallet. */
@Service
public class InvoiceService {
    public static final int WALLET = 500, PAY_LIMIT = 2000;

    public record Item(String item, int amount) {}

    private record Invoice(String id, String month, boolean prepaid, List<Item> lines) {
        int total() {
            return lines.stream().mapToInt(Item::amount).sum();
        }
    }

    public record Summary(String id, String month, int total, boolean paid) {}

    public record Account(int wallet, List<Summary> invoices) {}

    public record Explanation(String id, String month, int total, boolean paid, List<Item> lines, Integer previousTotal,
                              String reason, boolean extraCharge, int wallet) {}

    private static final List<Invoice> INVOICES = List.of(
            new Invoice("2026-09", "September", true, List.of(new Item("Plan", 400))),
            new Invoice("2026-10", "October", false, List.of(new Item("Plan", 400), new Item("Data bundle 5GB (marketplace)", 80))));

    private final JdbcClient db;
    private final Trace trace;

    public InvoiceService(JdbcClient db, Trace trace) {
        this.db = db;
        this.trace = trace;
    }

    public int wallet(String sessionId) {
        return WALLET - db.sql("SELECT COALESCE(SUM(amount), 0) FROM payment WHERE session_id = ?")
                .param(sessionId).query(Integer.class).single();
    }

    private boolean paid(String sessionId, Invoice invoice) {
        return invoice.prepaid() || db.sql("SELECT COUNT(*) FROM payment WHERE session_id = ? AND invoice_id = ?")
                .params(sessionId, invoice.id()).query(Integer.class).single() > 0;
    }

    private static Invoice find(String id) {
        return INVOICES.stream().filter(i -> i.id().equals(id)).findFirst().orElse(null);
    }

    public Account list(String sessionId) {
        trace.log("InvoiceService", "list_invoices", true);
        return new Account(wallet(sessionId),
                INVOICES.stream().map(i -> new Summary(i.id(), i.month(), i.total(), paid(sessionId, i))).toList());
    }

    public Explanation explain(String sessionId, String id) {
        Invoice invoice = find(id);
        trace.log("InvoiceService", "explain_invoice", invoice != null);
        return describe(sessionId, invoice);
    }

    /** Untraced read for drawing the invoice card. */
    public Explanation view(String sessionId, String id) {
        return describe(sessionId, find(id));
    }

    private Explanation describe(String sessionId, Invoice invoice) {
        if (invoice == null) throw new RuleException("Unknown invoice. Known ids: 2026-09, 2026-10.");
        int index = INVOICES.indexOf(invoice);
        Integer previous = index > 0 ? INVOICES.get(index - 1).total() : null;
        boolean extra = invoice.lines().size() > 1;
        Item last = invoice.lines().get(invoice.lines().size() - 1);
        String reason = extra ? "One extra charge: " + last.item() + ", " + last.amount() + " MAD." : "No extra charge.";
        return new Explanation(invoice.id(), invoice.month(), invoice.total(), paid(sessionId, invoice), invoice.lines(),
                previous, reason, extra, wallet(sessionId));
    }

    public Pending.Payment propose(String sessionId, String id) {
        Invoice invoice = find(id);
        String refusal = refusal(sessionId, invoice);
        trace.log("InvoiceService", "propose_payment", refusal == null);
        if (refusal != null) throw new RuleException(refusal);
        return new Pending.Payment(invoice.id(), invoice.month() + " invoice, " + invoice.total() + " MAD, paid from the wallet");
    }

    public synchronized void commit(String sessionId, Pending.Payment payment) {
        Invoice invoice = find(payment.invoiceId());
        String refusal = refusal(sessionId, invoice);
        if (refusal == null) {
            db.sql("INSERT INTO payment (session_id, invoice_id, amount, at) VALUES (?, ?, ?, ?)")
                    .params(sessionId, invoice.id(), invoice.total(), System.currentTimeMillis()).update();
        }
        trace.log("InvoiceService", "commit_payment", refusal == null);
        if (refusal != null) throw new RuleException(refusal);
    }

    private String refusal(String sessionId, Invoice invoice) {
        if (invoice == null) return "Unknown invoice.";
        if (paid(sessionId, invoice)) return "Already paid.";
        return limitRefusal(invoice.total(), wallet(sessionId));
    }

    static String limitRefusal(int total, int wallet) {
        if (total > PAY_LIMIT) return "Above the " + PAY_LIMIT + " MAD limit.";
        if (total > wallet) return "Not enough in the wallet (" + wallet + " MAD).";
        return null;
    }

    /** Forgets every demo payment, so each wallet is full again. */
    public void clearPayments() {
        db.sql("DELETE FROM payment").update();
    }
}
