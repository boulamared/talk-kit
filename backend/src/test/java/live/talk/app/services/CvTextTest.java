package live.talk.app.services;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import live.talk.app.core.RuleException;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;

class CvTextTest {
    private static final String WORDS = "Sam Martin, senior developer. Ten years building payment systems for banks, "
            + "leading a team of six engineers and cutting the monthly release time from two weeks to two days. Earlier, three years at a fintech start-up "
            + "building the mobile API. Java, Kotlin, SQL, Docker, Kubernetes.";

    private static CvStaging.Upload upload(String mime, byte[] bytes) {
        return new CvStaging.Upload("u", "cv", mime, bytes.length, bytes, 0);
    }

    private static byte[] pdf(String text) throws Exception {
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            document.addPage(page);
            try (PDPageContentStream content = new PDPageContentStream(document, page)) {
                content.beginText();
                content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 10);
                content.newLineAtOffset(40, 700);
                for (String line : text.split("(?<=\\G.{80})")) {
                    content.showText(line);
                    content.newLineAtOffset(0, -14);
                }
                content.endText();
            }
            document.save(out);
            return out.toByteArray();
        }
    }

    private static byte[] docx(String... paragraphs) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("word/document.xml"));
            StringBuilder xml = new StringBuilder("<w:document><w:body>");
            for (String p : paragraphs) xml.append("<w:p><w:r><w:t>").append(p.replace("&", "&amp;")).append("</w:t></w:r></w:p>");
            zip.write(xml.append("</w:body></w:document>").toString().getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return out.toByteArray();
    }

    @Test
    void itReadsTheWordsOfAPdf() throws Exception {
        String text = CvText.of(upload("application/pdf", pdf(WORDS)));
        assertThat(text).contains("senior developer").contains("Kotlin");
    }

    @Test
    void itReadsTheWordsOfAWordFile() throws Exception {
        String text = CvText.of(upload("application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                docx("Sam Martin & Co", WORDS)));
        assertThat(text).contains("Sam Martin & Co").contains("payment systems").contains("\n");
    }

    @Test
    void aFileWithNoReadableWordsIsRefusedWithAReason() throws Exception {
        assertThatThrownBy(() -> CvText.of(upload("application/pdf", pdf("Hi"))))
                .isInstanceOf(RuleException.class).hasMessageContaining("could not read text");
    }

    @Test
    void aLongCvIsCut() throws Exception {
        String text = CvText.of(upload("application/vnd.openxmlformats-officedocument.wordprocessingml.document", docx(WORDS.repeat(400))));
        assertThat(text).hasSize(CvText.MAX_CHARS);
    }
}
