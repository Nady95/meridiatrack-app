package com.example.meridiatrack.support;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;

/**
 * Horloge de test réglable, au fuseau {@code Europe/Paris} par défaut.
 *
 * <p>Elle reste figée sur l'instant courant tant qu'on ne la déplace pas ({@link #setInstant},
 * {@link #plusDays}, {@link #advance}). Elle n'est pas thread-safe au-delà de la visibilité
 * ({@code volatile}), ce qui suffit pour des tests séquentiels.
 */
public final class MutableClock extends Clock {

    public static final ZoneId PARIS = ZoneId.of("Europe/Paris");

    private volatile Instant instant;
    private final ZoneId zone;

    public MutableClock(Instant instant) {
        this(instant, PARIS);
    }

    public MutableClock(Instant instant, ZoneId zone) {
        this.instant = instant;
        this.zone = zone;
    }

    /** Horloge réglée sur {@code date} à {@code time}, heure de Paris. */
    public static MutableClock at(LocalDate date, LocalTime time) {
        return new MutableClock(LocalDateTime.of(date, time).atZone(PARIS).toInstant());
    }

    /** Horloge réglée sur {@code date} à 10:00, heure de Paris. */
    public static MutableClock at(LocalDate date) {
        return at(date, LocalTime.of(10, 0));
    }

    public void setInstant(Instant instant) {
        this.instant = instant;
    }

    /** Avance (ou recule, si {@code days} est négatif) de {@code days} jours calendaires à Paris. */
    public void plusDays(long days) {
        this.instant = instant.atZone(zone).plusDays(days).toInstant();
    }

    public void advance(Duration duration) {
        this.instant = instant.plus(duration);
    }

    @Override
    public ZoneId getZone() {
        return zone;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return new MutableClock(instant, zone);
    }

    @Override
    public Instant instant() {
        return instant;
    }

    @Override
    public long millis() {
        return instant.toEpochMilli();
    }
}
