package live.talk.app.programme;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The event's Sheet and CV folder written through Google's Workspace MCP tools, with a stand-in for Google. */
@SpringBootTest(properties = {"spring.datasource.url=jdbc:sqlite:target/test-workspace.db", "app.agent.enabled=false",
        "app.google.client-id=test-client", "app.google.client-secret=test-only", "app.google.refresh-token=test-only",
        "app.google.sheet-id=SHEET1", "app.google.cv-folder-id=FOLDER1"})
class GoogleWorkspaceMcpTest {
    @Autowired GoogleWorkspaceMcp workspace;
    @Autowired SheetSync sync;
    @Autowired SheetOutbox outbox;
    @Autowired ProgrammeService programme;
    @Autowired ObjectMapper json;
    @Autowired JdbcClient db;

    /** What Google would hold: the rows of each tab, the files in Drive, and the calls made. */
    final Map<String, List<List<Object>>> tabs = new LinkedHashMap<>();
    final List<Map<String, Object>> files = new ArrayList<>();
    final List<String> calls = new ArrayList<>();
    boolean appendFails;

    @BeforeEach
    void google() {
        db.sql("DELETE FROM reservation").update();
        db.sql("DELETE FROM sheet_outbox").update();
        db.sql("DELETE FROM sheet_file").update();
        workspace.useTools((server, tool, args) -> {
            calls.add(tool);
            assertThat(args.get("spreadsheetId") == null || args.get("spreadsheetId").equals("SHEET1")).isTrue();
            String tab = String.valueOf(args.get("range")).replaceAll("^'(.*)'!.*$", "$1");
            switch (tool) {
                case "get_values" -> {
                    List<List<Object>> column = new ArrayList<>();
                    for (List<Object> row : tabs.getOrDefault(tab, List.of())) column.add(List.of(row.get(1)));
                    return json.valueToTree(Map.of("values", column));
                }
                case "append_values" -> {
                    if (appendFails) throw new IllegalStateException("Sheets is down");
                    @SuppressWarnings("unchecked") var rows = (List<List<Object>>) args.get("values");
                    tabs.computeIfAbsent(tab, t -> new ArrayList<>()).addAll(rows);
                    return json.createObjectNode();
                }
                case "create_file" -> {
                    files.add(args);
                    return json.valueToTree(Map.of("id", "F" + files.size(), "viewUrl", "https://drive.google.com/file/d/F" + files.size()));
                }
                default -> throw new AssertionError("unexpected tool " + tool);
            }
        });
    }

    @Test
    void aMeetingRequestBecomesARowOfTheRendezVousTabOnce() {
        assertThat(sync.channel()).isEqualTo("Google Workspace MCP");
        String id = outbox.contact("phone-gw-1", "Amina Test", "amina@b.ma", "=HYPERLINK(\"x\")", "jobs", "Hello", true);
        sync.flush();
        assertThat(tabs.get("Rendez-vous")).singleElement().satisfies(row -> {
            assertThat(row.get(1)).isEqualTo(id);
            assertThat(row.get(2)).isEqualTo("Amina Test");
            assertThat(row.get(3)).as("never a formula").isEqualTo("'=HYPERLINK(\"x\")");
            assertThat(row.get(5)).isEqualTo("amina@b.ma");
        });
        assertThat(outbox.waiting()).isZero();
        // sent again (a retry after a lost answer): the reference is already there, so no second row
        assertThat(workspace.deliver(Map.of("type", "contact", "id", id, "name", "Amina Test"))).isEqualTo(SheetSync.Result.OK);
        assertThat(tabs.get("Rendez-vous")).hasSize(1);
    }

    @Test
    void aReservationGoesToTheInscriptionsTabWithTheWorkshopTitle() {
        programme.reserve("fashion", "Amina Test", "amina-gw@b.ma", "Acme", true, "landing");
        sync.flush();
        assertThat(tabs.get("Inscriptions")).singleElement().satisfies(row -> {
            assertThat(String.valueOf(row.get(2))).startsWith("Workshop");
            assertThat(row.get(11)).isEqualTo("Companion · page du stand");
        });
        assertThat(programme.waiting()).isZero();
    }

    @Test
    void aCvGoesToDriveOnceAndItsLinkIntoTheCvTab() {
        byte[] file = "%PDF-1.4 a test CV".getBytes(StandardCharsets.UTF_8);
        Map<String, Object> body = new LinkedHashMap<>(Map.of("type", "resume", "id", "CV-APP-TEST0001", "receivedAt", "2026-12-12T10:00:00Z",
                "name", "Amina Test", "email", "amina@b.ma", "phone", "+212 600 000000", "profile", "junior · Data",
                "linkedin", "linkedin.com/in/amina", "mimeType", "application/pdf"));
        body.put("base64", Base64.getEncoder().encodeToString(file));
        body.put("experience", "");

        // Drive takes the file, then the Sheet is down: the item waits, and the file is not uploaded twice
        appendFails = true;
        assertThat(workspace.deliver(body)).isEqualTo(SheetSync.Result.RETRY);
        appendFails = false;
        assertThat(workspace.deliver(body)).isEqualTo(SheetSync.Result.OK);
        assertThat(files).singleElement().satisfies(f -> {
            assertThat(f.get("parentId")).isEqualTo("FOLDER1");
            assertThat(f.get("contentMimeType")).isEqualTo("application/pdf");
            assertThat(f.get("disableConversionToGoogleType")).isEqualTo(true);
            assertThat(Base64.getDecoder().decode((String) f.get("base64Content"))).isEqualTo(file);
            assertThat((String) f.get("title")).contains("Amina Test", "CV-APP-TEST0001").endsWith(".pdf");
        });
        assertThat(tabs.get("CV")).singleElement().satisfies(row -> {
            assertThat(row.get(1)).isEqualTo("CV-APP-TEST0001");
            assertThat(row.get(4)).as("a phone stays text").isEqualTo("'+212 600 000000");
            assertThat(row.get(8)).isEqualTo("https://drive.google.com/file/d/F1");
        });
        assertThat(db.sql("SELECT COUNT(*) FROM sheet_file").query(Integer.class).single()).isZero();

        body.put("id", "CV-APP-TEST0002");
        body.put("mimeType", "application/x-msdownload");
        assertThat(workspace.deliver(body)).as("not a CV type").isEqualTo(SheetSync.Result.DROP);
        assertThat(files).hasSize(1);
    }

    @Test
    void nothingPersonalGoesToTheTrace() {
        outbox.contact("phone-gw-2", "Amina Secret", "secret@b.ma", "Acme", "jobs", "Private words", true);
        sync.flush();
        JsonNode events = json.valueToTree(db.sql("SELECT svc, tool FROM event").query().listOfRows());
        assertThat(events.toString()).contains("Google Sheets (MCP)", "append_values").doesNotContain("Amina Secret", "secret@b.ma");
    }
}
