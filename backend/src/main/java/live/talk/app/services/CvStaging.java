package live.talk.app.services;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.UUID;
import live.talk.app.core.RuleException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * A CV a person attached, held in memory until they confirm sending it, or for fifteen minutes. One file per
 * person. It is checked here and again by the Careers agent. The AI model never gets the file or its name: only when the
 * person asks for a review does it read the CV's words (CvCoach), never the file.
 */
@Service
public class CvStaging {
    public static final int MAX_BYTES = 5 * 1024 * 1024;
    private static final long KEEP_MILLIS = 15 * 60_000L;
    private static final int MAX_HELD = 20;

    public record Upload(String id, String name, String mime, long size, byte[] bytes, long at) {}

    private final Map<String, Upload> held = new ConcurrentHashMap<>();

    public Upload stage(String session, String originalName, byte[] bytes) {
        purge();
        String name = cleanName(originalName);
        String mime = mimeOf(name, bytes);
        if (held.size() >= MAX_HELD && !held.containsKey(session))
            throw new RuleException("Many people are sending a file right now. Try again in a minute.");
        Upload upload = new Upload(UUID.randomUUID().toString().substring(0, 12), name, mime, bytes.length, bytes,
                System.currentTimeMillis());
        held.put(session, upload);
        return upload;
    }

    public Optional<Upload> peek(String session) {
        Upload upload = held.get(session);
        return upload == null || expired(upload) ? Optional.empty() : Optional.of(upload);
    }

    public Upload get(String session, String id) {
        return peek(session).filter(u -> u.id().equals(id))
                .orElseThrow(() -> new RuleException("That file is no longer here. Attach it again."));
    }

    public void discard(String session) {
        held.remove(session);
    }

    /** The file name without folders or odd characters, which must say it is a PDF or a Word document. */
    public static String cleanName(String original) {
        String name = original == null ? "" : original.replaceAll(".*[/\\\\]", "").replaceAll("[^\\p{L}\\p{N} ._()-]", "_").strip();
        if (name.length() > 80) name = name.substring(name.length() - 80);
        String lower = name.toLowerCase(Locale.ROOT);
        if (!lower.endsWith(".pdf") && !lower.endsWith(".docx")) throw new RuleException("Send a PDF or a Word (.docx) file.");
        return name;
    }

    /** The type of the file by what is inside it, not by its name. */
    public static String mimeOf(String name, byte[] bytes) {
        if (bytes == null || bytes.length == 0) throw new RuleException("That file is empty.");
        if (bytes.length > MAX_BYTES) throw new RuleException("That file is over 5 MB.");
        boolean pdf = name.toLowerCase(Locale.ROOT).endsWith(".pdf");
        if (pdf) {
            if (bytes.length < 5 || !new String(bytes, 0, 5, StandardCharsets.ISO_8859_1).equals("%PDF-"))
                throw new RuleException("That does not look like a PDF.");
            return "application/pdf";
        }
        boolean zip = bytes.length > 4 && bytes[0] == 'P' && bytes[1] == 'K' && bytes[2] == 3 && bytes[3] == 4;
        // file names inside a zip are stored as plain text
        if (!zip || !new String(bytes, StandardCharsets.ISO_8859_1).contains("word/document.xml"))
            throw new RuleException("That does not look like a Word document.");
        return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    }

    private static boolean expired(Upload upload) {
        return System.currentTimeMillis() - upload.at() > KEEP_MILLIS;
    }

    @Scheduled(fixedDelay = 60_000)
    void purge() {
        held.values().removeIf(CvStaging::expired);
    }
}
