package live.talk.app.services;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import live.talk.app.core.RuleException;
import live.talk.app.core.Trace;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

class WeatherServiceTest {
    private static final String PLACE = """
            {"results":[{"name":"Casablanca","country":"Morocco","latitude":33.58831,"longitude":-7.61138}]}""";
    private static final String SKY = """
            {"current":{"temperature_2m":17.5,"weather_code":0,"wind_speed_10m":7.7},
             "daily":{"time":["2026-12-10","2026-12-11","2026-12-12","2026-12-13","2026-12-14","2026-12-15"],
              "weather_code":[0,1,61,0,0,null],"temperature_2m_max":[19.4,18,17.2,17,17,null],
              "temperature_2m_min":[11,10,8.4,8,8,null],"precipitation_probability_max":[0,10,70,0,0,null]}}""";

    private final ObjectMapper json = new ObjectMapper();
    private final Trace trace = Mockito.mock(Trace.class);
    private final List<URI> asked = new ArrayList<>();
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-30T12:00:00Z"), ZoneOffset.UTC);

    private WeatherService service(String place) throws IOException {
        return new WeatherService(json, trace, new CompanyService(json, trace, clock), address -> {
            asked.add(address);
            return address.getHost().startsWith("geocoding") ? place : SKY;
        }, clock);
    }

    @Test
    void theForecastCarriesTheTalkDayAndATipWorkedOutFromTheFigures() throws IOException {
        WeatherService weather = service(PLACE);
        var forecast = weather.forecast("Casablanca");
        assertThat(forecast.temperature()).isEqualTo(18);
        assertThat(forecast.days()).hasSize(4);
        assertThat(forecast.eventDay().sky()).isEqualTo("Rain");
        assertThat(forecast.tip()).isEqualTo("For the talk day: take an umbrella.");
        // a second phone asking is answered from the cache
        weather.forecast("casablanca");
        assertThat(asked).hasSize(2).allMatch(a -> a.getScheme().equals("https") && a.getHost().endsWith("open-meteo.com"));
    }

    @Test
    void onlyThingsThatLookLikeACityAreSentOut() throws IOException {
        WeatherService weather = service(PLACE);
        for (String bad : new String[] {"a", "x&latitude=1", "http://evil.example", "me@mail.com", "Rue 12", "x".repeat(41)})
            assertThatThrownBy(() -> weather.forecast(bad)).as(bad).isInstanceOf(RuleException.class);
        assertThat(asked).isEmpty();
        // no city named: the event's own is used
        weather.forecast(null);
        assertThat(asked.get(0).getQuery()).endsWith("name=Casablanca");
    }

    @Test
    void failuresAndFloodsAreContained() throws IOException {
        assertThatThrownBy(() -> service("{}").forecast("Nowhere")).hasMessageContaining("could not find");
        assertThatThrownBy(() -> service("not json").forecast("Rabat")).isInstanceOf(RuleException.class);
        asked.clear();
        WeatherService weather = service("{}");
        for (int i = 0; i < WeatherService.MAX_CALLS_PER_HOUR + 50; i++) {
            String city = "City " + (char) ('a' + i / 26) + (char) ('a' + i % 26);
            assertThatThrownBy(() -> weather.forecast(city)).isInstanceOf(RuleException.class);
        }
        assertThat(asked).hasSize(WeatherService.MAX_CALLS_PER_HOUR);
    }

    @Test
    void theCountdownComesFromTheClock() throws IOException {
        assertThat(new CompanyService(json, trace, clock).talks().daysAway()).isEqualTo(12);
    }
}
