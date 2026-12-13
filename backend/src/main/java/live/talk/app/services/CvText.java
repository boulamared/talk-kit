package live.talk.app.services;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import live.talk.app.core.RuleException;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;

/** The words of a CV, read from a PDF or a Word file the app already checked. Nothing else of the file is kept. */
public final class CvText {
    public static final int MAX_PAGES = 6, MAX_CHARS = 14_000, MIN_CHARS = 200;
    private static final Pattern TAGS = Pattern.compile("<[^>]+>");
    private static final Pattern CONTROL = Pattern.compile("[\\p{Cc}&&[^\\n\\t]]");

    private CvText() {}

    public static String of(CvStaging.Upload upload) {
        String text = upload.mime().equals("application/pdf") ? pdf(upload.bytes()) : docx(upload.bytes());
        text = CONTROL.matcher(text).replaceAll(" ").replaceAll("[ \\t]+", " ").replaceAll("\\n\\s*\\n+", "\n\n").strip();
        if (text.length() < MIN_CHARS)
            throw new RuleException("I could not read text in this file. A scanned picture of a CV does not work: export it as a PDF from a text editor.");
        return text.length() > MAX_CHARS ? text.substring(0, MAX_CHARS) : text;
    }

    private static String pdf(byte[] bytes) {
        try (PDDocument document = Loader.loadPDF(bytes)) {
            if (document.isEncrypted()) throw new RuleException("This PDF is protected. Save an unprotected copy and attach it again.");
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setEndPage(MAX_PAGES);
            stripper.setSortByPosition(true);
            return stripper.getText(document);
        } catch (IOException | RuntimeException e) {
            if (e instanceof RuleException rule) throw rule;
            throw new RuleException("I could not read this PDF.");
        }
    }

    /** A Word file is a zip; its words are in word/document.xml, one paragraph per w:p. */
    private static String docx(byte[] bytes) {
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (!entry.getName().equals("word/document.xml")) continue;
                // 8 MB of xml at most, however much the zip claims
                byte[] xml = zip.readNBytes(8 * 1024 * 1024);
                String text = new String(xml, StandardCharsets.UTF_8).replaceAll("</w:p>|<w:br[^>]*/>|<w:tab/>", "\n");
                return unescape(TAGS.matcher(text).replaceAll(""));
            }
        } catch (IOException e) {
            // falls through
        }
        throw new RuleException("I could not read this Word file.");
    }

    private static String unescape(String text) {
        return text.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&");
    }
}
