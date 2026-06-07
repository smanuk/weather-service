package cc.homehack.weather_service.reading;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.CopyOnWriteArrayList;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Records readings, grouped by location name. In-memory for now; swap the
 * backing map for a repository when persistence is added.
 */
@Slf4j
@Service
public class ReadingService {

    /**
     * Maximum number of readings retained per location; oldest are evicted first.
     * At one reading every 15s this retains roughly the last 10 minutes of history.
     */
    static final int MAX_READINGS_PER_LOCATION = 40;

    private final Clock clock;
    private final ConcurrentMap<String, List<Reading>> readingsByLocation = new ConcurrentHashMap<>();

    public ReadingService(Clock clock) {
        this.clock = clock;
    }

    public Reading record(ReadingRequest request) {
        Reading reading = new Reading(
                request.locationName(),
                request.temperature(),
                request.humidity(),
                clock.instant());
        List<Reading> readings = readingsByLocation
                .computeIfAbsent(reading.locationName(), key -> new CopyOnWriteArrayList<>());
        synchronized (readings) {
            readings.add(reading);
            while (readings.size() > MAX_READINGS_PER_LOCATION) {
                readings.remove(0);
            }
        }
        log.info("Recorded reading from '{}': {}°C, {}% humidity",
                reading.locationName(), reading.temperature(), reading.humidity());
        return reading;
    }

    public List<Reading> findByLocation(String locationName) {
        List<Reading> readings = List.copyOf(readingsByLocation.getOrDefault(locationName, List.of()));
        log.debug("Found {} reading(s) for location '{}'", readings.size(), locationName);
        return readings;
    }

    public Map<String, List<Reading>> findAll() {
        log.debug("Returning readings for {} location(s)", readingsByLocation.size());
        return Map.copyOf(readingsByLocation);
    }
}
