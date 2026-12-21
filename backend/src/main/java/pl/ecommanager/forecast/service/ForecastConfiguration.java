package pl.ecommanager.forecast.service;

import java.time.Clock;
import java.time.ZoneId;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class ForecastConfiguration {
    /** Zegar w czasie polskim: od niego zależy, który dzień jest "wczoraj" i do którego dnia należy zamówienie. */
    @Bean
    Clock forecastClock() {
        return Clock.system(ZoneId.of("Europe/Warsaw"));
    }
}
