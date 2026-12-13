package live.talk.app.programme;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Sends reservations, meeting requests and CVs to the event's Google Sheet and its CV folder in Drive, always as an
 * MCP tool call. By default the tools are Acme Workspace's own ({@link WorkspaceGateway}, served at /workspace-mcp,
 * which writes through the Sheet's Apps Script). With the five GOOGLE_* settings, Google's own Workspace MCP servers
 * are used instead ({@link GoogleWorkspaceMcp}). Each one is kept here first, so a Sheet that cannot be reached loses
 * nothing: it is sent again every minute. A reference is written only once, so sending again is safe.
 */
@Component
public class SheetSync {
    private static final Logger log = LoggerFactory.getLogger(SheetSync.class);

    public enum Result { OK, RETRY, DROP }

    private final GoogleWorkspaceMcp google;
    private final AppsScript script;
    private final WorkspaceGateway workspace;
    private final ProgrammeService programme;
    private final SheetOutbox outbox;
    private final ObjectMapper json;
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();

    public SheetSync(ProgrammeService programme, SheetOutbox outbox, ObjectMapper json, GoogleWorkspaceMcp google,
                     AppsScript script, WorkspaceGateway workspace) {
        this.google = google;
        this.script = script;
        this.workspace = workspace;
        this.programme = programme;
        this.outbox = outbox;
        this.json = json;
    }

    public boolean enabled() {
        return google.enabled() || script.enabled();
    }

    /** How the Sheet is reached, for the speaker console. */
    public String channel() {
        return google.enabled() ? "Google Workspace MCP" : script.enabled() ? "Acme Workspace MCP" : "";
    }

    /** Right after a reservation or a request, without making the person wait. */
    public void soon() {
        if (enabled()) workers.execute(this::flush);
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 30_000)
    public synchronized void flush() {
        if (!enabled()) return;
        for (ProgrammeService.Row row : programme.unsynced()) {
            Result result = deliver(reservation(row));
            if (result == Result.RETRY) return; // the sheet is down: try again later, in order
            programme.markSynced(row.id());
        }
        for (SheetOutbox.Item item : outbox.waitingItems()) {
            Result result;
            try {
                result = deliver(new LinkedHashMap<>(json.readValue(item.body(), new TypeReference<LinkedHashMap<String, Object>>() {})));
            } catch (Exception e) {
                result = Result.DROP;
            }
            if (result == Result.RETRY) return;
            if (result == Result.DROP) log.warn("The event sheet refused {} for good: it was not written there", item.id());
            outbox.done(item.id());
        }
    }

    private Result deliver(Map<String, Object> body) {
        return google.enabled() ? google.deliver(body) : workspace.deliver(body);
    }

    private Map<String, Object> reservation(ProgrammeService.Row row) {
        ProgrammeService.Session session = programme.session(row.sessionId());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", row.id());
        body.put("reservedAt", Instant.ofEpochMilli(row.at()).toString());
        body.put("session", session.id());
        body.put("title", session.title());
        body.put("date", programme.date());
        body.put("start", session.start());
        body.put("room", session.room());
        body.put("name", row.name());
        body.put("email", row.email());
        body.put("company", row.company());
        body.put("source", row.source());
        return body;
    }

    @PreDestroy
    void stop() {
        workers.shutdownNow();
    }
}
