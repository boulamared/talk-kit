package live.talk.app;

import live.talk.app.core.AppProps;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
@EnableConfigurationProperties({AppProps.class, live.talk.app.core.GuardProps.class})
public class AemApplication {
    public static void main(String[] args) {
        SpringApplication.run(AemApplication.class, args);
    }
}
