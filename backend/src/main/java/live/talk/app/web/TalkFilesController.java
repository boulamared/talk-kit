package live.talk.app.web;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import live.talk.app.core.RuleException;
import live.talk.app.services.CompanyService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** A calendar entry for one of Acme's talks, for the person's own phone. It holds nothing about them. */
@RestController
public class TalkFilesController {
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'");
    private static final ZoneId EVENT_ZONE = ZoneId.of("Africa/Casablanca");
    /** The program does not say how long a talk lasts, so a timed entry is one hour. */
    private static final int HOURS = 1;

    private final CompanyService company;

    public TalkFilesController(CompanyService company) {
        this.company = company;
    }

    @GetMapping("/api/talks/{id:[a-z0-9-]+}.ics")
    ResponseEntity<byte[]> calendar(@PathVariable String id) {
        CompanyService.Talk talk = company.talk(id);
        LocalDate day = LocalDate.parse(talk.date());
        List<String> lines = new ArrayList<>(List.of("BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//DemoConf//Companion//EN",
                "BEGIN:VEVENT", "UID:" + talk.id() + "@demo-conf", "DTSTAMP:" + STAMP.format(java.time.LocalDateTime.now(ZoneOffset.UTC))));
        LocalTime time = timeOf(talk.time());
        if (time == null) {
            lines.add("DTSTART;VALUE=DATE:" + DAY.format(day));
            lines.add("DTEND;VALUE=DATE:" + DAY.format(day.plusDays(1)));
        } else {
            LocalDateTime start = day.atTime(time);
            lines.add("DTSTART:" + STAMP.format(start.atZone(EVENT_ZONE).withZoneSameInstant(ZoneOffset.UTC)));
            lines.add("DTEND:" + STAMP.format(start.plusHours(HOURS).atZone(EVENT_ZONE).withZoneSameInstant(ZoneOffset.UTC)));
        }
        lines.add("SUMMARY:" + escape(talk.title() + " (Acme)"));
        lines.add("DESCRIPTION:" + escape(String.join(" and ", talk.speakers()) + " at " + company.talks().event()
                + (time == null ? ". The time and room are to be announced." : "")));
        if (talk.room() != null) lines.add("LOCATION:" + escape(talk.room()));
        lines.add("END:VEVENT");
        lines.add("END:VCALENDAR");
        byte[] body = (String.join("\r\n", lines) + "\r\n").getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_TYPE, "text/calendar; charset=utf-8")
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"company-talk.ics\"")
                .header("X-Content-Type-Options", "nosniff").body(body);
    }

    private static LocalTime timeOf(String text) {
        if (text == null || text.isBlank()) return null;
        try {
            return LocalTime.parse(text.strip());
        } catch (DateTimeParseException e) {
            throw new RuleException("The time of this talk is not in a form a calendar can use yet.");
        }
    }

    private static String escape(String value) {
        return value.replaceAll("[\\\\;,]", "\\\\$0").replaceAll("\\r?\\n", "\\\\n");
    }
}
