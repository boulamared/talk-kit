package live.talk.app.services;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

/** The slides and their speaker notes. They stay on the server: only the speaker key gets them. */
@Service
public class SpeakerNotes {
    private record File(String source, List<String> notes, String slides, String slidesFr) {}

    private final File file;

    public SpeakerNotes(ObjectMapper json) throws IOException {
        try (InputStream in = new ClassPathResource("notes.json").getInputStream()) {
            file = json.readerFor(File.class)
                    .without(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .readValue(in);
        }
    }

    public List<String> all() {
        return file.notes();
    }

    /** The slides' HTML without the notes. Like the notes, it is only handed to the speaker key. */
    public String slides() {
        return file.slides();
    }

    /** The same slides in French, for the big screen. */
    public String slidesFr() {
        return file.slidesFr();
    }

    /** The hash of the slides.html these notes were taken from. */
    public String sourceHash() {
        return file.source();
    }
}
