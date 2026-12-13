package live.talk.app.core;

/** A write that was proposed but not yet confirmed by a human. */
public sealed interface Pending {
    String type();

    record Vote(String pollId, int round, int index, String label, String question) implements Pending {
        public String type() { return "vote"; }
    }

    record Question(String text) implements Pending {
        public String type() { return "question"; }
    }

    record Payment(String invoiceId, String label) implements Pending {
        public String type() { return "pay"; }
    }

    /** The yes a partner agent is waiting for. Only a person's confirmation sends it. */
    record PartnerReply(String taskId, String contextId, String label) implements Pending {
        public String type() { return "partner"; }
    }

    /** A CV and a few words for Acme's careers. The file stays staged on this server until a person confirms. */
    record Application(String uploadId, String path, String fileName, long size, String message) implements Pending {
        public String type() { return "apply"; }
    }

    /** One short answer to the open question on the big screen. It is shown only if the speaker chooses to. */
    record Opinion(String text) implements Pending {
        public String type() { return "opinion"; }
    }

    /** Putting a person on the list of one talk. */
    record SignUp(String talkId, String title) implements Pending {
        public String type() { return "signup"; }
    }

    /** An order from the demo store, as the cart stood when it was proposed. Paid in demo credits by the Shop agent. */
    record Order(java.util.List<Item> items, int total, String summary) implements Pending {
        public record Item(String productId, int qty) {}

        public String type() { return "order"; }
    }
}
