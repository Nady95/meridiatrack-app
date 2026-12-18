package com.example.meridiatrack.config;

import java.time.Clock;
import java.time.ZoneId;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Horloge de l'application, au fuseau {@code Europe/Paris}. Toute lecture de la date ou de
 * l'heure passe par ce bean, pour que les tests puissent fournir leur propre {@link Clock}.
 */
@Configuration
public class ClockConfig {

    /**
     * Horloge système au fuseau {@code Europe/Paris}, seul bean {@link Clock} du contexte.
     *
     * @return l'horloge à injecter dans les services
     */
    @Bean
    public Clock clock() {
        return Clock.system(ZoneId.of("Europe/Paris"));
    }
}
