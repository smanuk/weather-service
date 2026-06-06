package cc.homehack.weather_service.reading;

import java.time.Instant;

/**
 * A single measurement reported from a named location. The {@code locationName}
 * identifies the sensor the reading came from.
 *
 * @param temperature degrees Celsius
 * @param humidity    relative humidity, percent
 */
public record Reading(
        String locationName,
        double temperature,
        double humidity,
        Instant recordedAt) {
}
