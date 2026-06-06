package cc.homehack.weather_service.reading;

/**
 * Payload submitted for a new reading.
 */
public record ReadingRequest(String locationName, double temperature, double humidity) {
}
