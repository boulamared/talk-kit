package live.talk.app.services;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import live.talk.app.core.RuleException;
import live.talk.app.core.Trace;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Live weather from Open-Meteo. Only a city name leaves the server, and only to two fixed addresses.
 * Answers are cached and calls are capped, so a room full of phones (or an MCP client in a loop) cannot
 * use this server to hammer the provider.
 */
@Service
public class WeatherService {
    public record Day(String date, int min, int max, int rainChance, String sky, String icon) {}

    public record Forecast(String city, String country, int temperature, String sky, String icon, int wind,
                           List<Day> days, Day eventDay, String tip) {}

    /** Fetches one address and returns the body. */
    interface Fetcher {
        String get(URI address) throws IOException, InterruptedException;
    }

    static final int MAX_CALLS_PER_HOUR = 300;
    private static final int MAX_CACHED = 200, DAYS_SHOWN = 4;
    private static final long CACHE_MILLIS = Duration.ofMinutes(15).toMillis();
    private static final Pattern CITY = Pattern.compile("[\\p{L}\\p{M}][\\p{L}\\p{M} .'’-]{1,39}");
    private static final String UNAVAILABLE = "The weather is not available right now. Try again in a few minutes.";

    private record Cached(long at, Forecast forecast) {}

    private final ObjectMapper json;
    private final Trace trace;
    private final CompanyService company;
    private final Fetcher fetcher;
    private final Clock clock;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();
    private long capHour;
    private int callsThisHour;

    @Autowired
    public WeatherService(ObjectMapper json, Trace trace, CompanyService company) {
        this(json, trace, company, http(), Clock.systemUTC());
    }

    WeatherService(ObjectMapper json, Trace trace, CompanyService company, Fetcher fetcher, Clock clock) {
        this.json = json;
        this.trace = trace;
        this.company = company;
        this.fetcher = fetcher;
        this.clock = clock;
    }

    /** city may be null: the event's city is used when one is set. */
    public Forecast forecast(String city) {
        boolean ok = false;
        try {
            String name = city == null || city.isBlank() ? company.eventCity() : city.strip();
            if (name == null) throw new RuleException("Which city? Ask for the weather with a city name.");
            if (!CITY.matcher(name).matches()) throw new RuleException("That does not look like a city name.");
            String key = name.toLowerCase(Locale.ROOT);
            Cached known = cache.get(key);
            if (known != null && clock.millis() - known.at() < CACHE_MILLIS) {
                ok = true;
                return known.forecast();
            }
            Forecast fresh = load(name);
            if (cache.size() >= MAX_CACHED) cache.clear();
            cache.put(key, new Cached(clock.millis(), fresh));
            ok = true;
            return fresh;
        } finally {
            trace.log("WeatherService", "forecast", ok);
        }
    }

    private Forecast load(String name) {
        JsonNode place = get("https://geocoding-api.open-meteo.com/v1/search?count=1&language=en&format=json&name="
                + URLEncoder.encode(name, StandardCharsets.UTF_8)).path("results").path(0);
        if (!place.has("latitude")) throw new RuleException("I could not find a city with that name.");
        JsonNode body = get(String.format(Locale.ROOT, "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f"
                        + "&current=temperature_2m,weather_code,wind_speed_10m"
                        + "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max"
                        + "&timezone=auto&forecast_days=16",
                place.path("latitude").asDouble(), place.path("longitude").asDouble()));
        JsonNode current = body.path("current");
        JsonNode daily = body.path("daily");
        if (!current.hasNonNull("temperature_2m") || daily.path("time").isEmpty()) throw new RuleException(UNAVAILABLE);
        List<Day> days = new ArrayList<>();
        Day eventDay = null;
        for (int i = 0; i < daily.path("time").size(); i++) {
            // the far end of a forecast can be empty: such a day is left out rather than shown as zero
            if (!daily.path("temperature_2m_max").path(i).isNumber() || !daily.path("temperature_2m_min").path(i).isNumber())
                continue;
            int code = daily.path("weather_code").path(i).asInt();
            Day day = new Day(daily.path("time").path(i).asText(),
                    (int) Math.round(daily.path("temperature_2m_min").path(i).asDouble()),
                    (int) Math.round(daily.path("temperature_2m_max").path(i).asDouble()),
                    daily.path("precipitation_probability_max").path(i).asInt(), sky(code), icon(code));
            if (days.size() < DAYS_SHOWN) days.add(day);
            if (day.date().equals(company.eventDate())) eventDay = day;
        }
        if (days.isEmpty()) throw new RuleException(UNAVAILABLE);
        int code = current.path("weather_code").asInt();
        return new Forecast(place.path("name").asText(), place.path("country").asText(""),
                (int) Math.round(current.path("temperature_2m").asDouble()), sky(code), icon(code),
                (int) Math.round(current.path("wind_speed_10m").asDouble()), days, eventDay,
                tip(eventDay != null ? eventDay : days.get(0), eventDay != null));
    }

    private JsonNode get(String address) {
        if (!underHourlyCap()) throw new RuleException(UNAVAILABLE);
        try {
            return json.readTree(fetcher.get(URI.create(address)));
        } catch (IOException e) {
            throw new RuleException(UNAVAILABLE);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuleException(UNAVAILABLE);
        }
    }

    private synchronized boolean underHourlyCap() {
        long hour = clock.millis() / 3_600_000;
        if (hour != capHour) {
            capHour = hour;
            callsThisHour = 0;
        }
        return ++callsThisHour <= MAX_CALLS_PER_HOUR;
    }

    /** Advice is worked out here from the figures, never written by a model. */
    static String tip(Day day, boolean talkDay) {
        String when = talkDay ? "For the talk day: " : "Today: ";
        if (day.rainChance() >= 50) return when + "take an umbrella.";
        if (day.max() >= 28) return when + "dress light and drink water.";
        if (day.min() < 12) return when + "bring a layer for the cooler hours.";
        return when + "mild weather, a light layer will do.";
    }

    /** WMO weather codes, grouped. */
    static String sky(int code) {
        if (code == 0) return "Clear";
        if (code <= 2) return "Partly cloudy";
        if (code == 3) return "Cloudy";
        if (code <= 48) return "Fog";
        if (code <= 57) return "Drizzle";
        if (code <= 67) return "Rain";
        if (code <= 77) return "Snow";
        if (code <= 82) return "Showers";
        if (code <= 86) return "Snow showers";
        return "Thunderstorm";
    }

    static String icon(int code) {
        return switch (sky(code)) {
            case "Clear" -> "☀️";
            case "Partly cloudy" -> "⛅";
            case "Cloudy" -> "☁️";
            case "Fog" -> "🌫️";
            case "Drizzle", "Showers" -> "🌦️";
            case "Rain" -> "🌧️";
            case "Snow", "Snow showers" -> "🌨️";
            default -> "⛈️";
        };
    }

    private static Fetcher http() {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();
        return address -> {
            HttpResponse<String> response = client.send(
                    HttpRequest.newBuilder(address).timeout(Duration.ofSeconds(6)).build(),
                    HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) throw new IOException("status " + response.statusCode());
            return response.body();
        };
    }
}
