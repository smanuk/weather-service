package cc.homehack.weather_service.reading;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ReadingServiceTest {

    private MutableClock clock;
    private ReadingService service;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(Instant.parse("2026-06-07T00:00:00Z"));
        service = new ReadingService(clock);
    }

    @Test
    void recordReturnsReadingStampedWithClockInstant() {
        Reading reading = service.record(new ReadingRequest("kitchen", 21.5, 40.0));

        assertThat(reading.locationName()).isEqualTo("kitchen");
        assertThat(reading.temperature()).isEqualTo(21.5);
        assertThat(reading.humidity()).isEqualTo(40.0);
        assertThat(reading.recordedAt()).isEqualTo(Instant.parse("2026-06-07T00:00:00Z"));
    }

    @Test
    void findByLocationReturnsReadingsInInsertionOrder() {
        service.record(new ReadingRequest("kitchen", 21.0, 40.0));
        clock.advance(Duration.ofMinutes(1));
        service.record(new ReadingRequest("kitchen", 22.0, 41.0));

        List<Reading> readings = service.findByLocation("kitchen");

        assertThat(readings).hasSize(2);
        assertThat(readings).extracting(Reading::temperature).containsExactly(21.0, 22.0);
    }

    @Test
    void findByLocationReturnsEmptyListForUnknownLocation() {
        assertThat(service.findByLocation("nowhere")).isEmpty();
    }

    @Test
    void readingsAreGroupedByLocation() {
        service.record(new ReadingRequest("kitchen", 21.0, 40.0));
        service.record(new ReadingRequest("garage", 15.0, 55.0));

        assertThat(service.findByLocation("kitchen")).hasSize(1);
        assertThat(service.findByLocation("garage")).hasSize(1);
    }

    @Test
    void findAllReturnsReadingsForEveryLocation() {
        service.record(new ReadingRequest("kitchen", 21.0, 40.0));
        service.record(new ReadingRequest("garage", 15.0, 55.0));

        Map<String, List<Reading>> all = service.findAll();

        assertThat(all).containsOnlyKeys("kitchen", "garage");
        assertThat(all.get("kitchen")).hasSize(1);
        assertThat(all.get("garage")).hasSize(1);
    }

    @Test
    void retainsOnlyMostRecentReadingsPerLocation() {
        int overflow = ReadingService.MAX_READINGS_PER_LOCATION + 5;
        for (int i = 0; i < overflow; i++) {
            service.record(new ReadingRequest("kitchen", i, 40.0));
            clock.advance(Duration.ofMinutes(1));
        }

        List<Reading> readings = service.findByLocation("kitchen");

        assertThat(readings).hasSize(ReadingService.MAX_READINGS_PER_LOCATION);
        // Oldest five (temperatures 0..4) should have been evicted, keeping 5..24.
        assertThat(readings).extracting(Reading::temperature).first().isEqualTo(5.0);
        assertThat(readings).extracting(Reading::temperature).last().isEqualTo((double) (overflow - 1));
    }

    @Test
    void evictionIsScopedPerLocation() {
        for (int i = 0; i < ReadingService.MAX_READINGS_PER_LOCATION + 3; i++) {
            service.record(new ReadingRequest("kitchen", i, 40.0));
        }
        service.record(new ReadingRequest("garage", 99.0, 50.0));

        assertThat(service.findByLocation("kitchen")).hasSize(ReadingService.MAX_READINGS_PER_LOCATION);
        assertThat(service.findByLocation("garage")).hasSize(1);
    }
    
    @Test
    void concurrentWritesUnderCapAreAllRetained() throws Exception {
        int threads = 8;
        int perThread = 2; // threads * perThread == 16, below the cap

        runConcurrently(threads, threadIndex -> {
            for (int i = 0; i < perThread; i++) {
                service.record(new ReadingRequest("kitchen", threadIndex, i));
            }
        });

        assertThat(service.findByLocation("kitchen")).hasSize(threads * perThread);
    }

    @Test
    void concurrentWritesNeverExceedCap() throws Exception {
        int threads = 16;
        int perThread = 50; // far exceeds the per-location cap

        runConcurrently(threads, threadIndex -> {
            for (int i = 0; i < perThread; i++) {
                service.record(new ReadingRequest("kitchen", threadIndex, i));
            }
        });

        assertThat(service.findByLocation("kitchen"))
                .hasSize(ReadingService.MAX_READINGS_PER_LOCATION);
    }

    @Test
    void concurrentWritesToDistinctLocationsAreIsolated() throws Exception {
        int threads = 12;

        runConcurrently(threads, threadIndex ->
                service.record(new ReadingRequest("location-" + threadIndex, threadIndex, 0)));

        Map<String, List<Reading>> all = service.findAll();
        assertThat(all).hasSize(threads);
        assertThat(all.values()).allSatisfy(readings -> assertThat(readings).hasSize(1));
    }

    /**
     * Runs {@code task} on {@code threads} threads that all start together (via a barrier)
     * to maximise contention, and fails the test if any thread throws.
     */
    private static void runConcurrently(int threads, ThreadTask task) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CyclicBarrier barrier = new CyclicBarrier(threads);
        try {
            List<Future<?>> futures = new java.util.ArrayList<>();
            for (int t = 0; t < threads; t++) {
                int threadIndex = t;
                futures.add(executor.submit(() -> {
                    barrier.await();
                    task.run(threadIndex);
                    return null;
                }));
            }
            for (Future<?> future : futures) {
                future.get(10, TimeUnit.SECONDS); // propagates any exception from the worker
            }
        } finally {
            executor.shutdownNow();
        }
    }

    @FunctionalInterface
    private interface ThreadTask {
        void run(int threadIndex) throws Exception;
    }

    /** A {@link Clock} whose instant can be advanced, for deterministic timestamps in tests. */
    private static final class MutableClock extends Clock {

        private Instant instant;

        private MutableClock(Instant start) {
            this.instant = start;
        }

        void advance(Duration amount) {
            instant = instant.plus(amount);
        }

        @Override
        public Instant instant() {
            return instant;
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }
    }
}