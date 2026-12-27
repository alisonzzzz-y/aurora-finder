package com.aurora.observation.record;

import com.aurora.observation.dto.ObservationFactsResponse;
import com.aurora.observation.monitoring.ObservationHistoryService;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Saves page lookups after the visitor has their answer. The database is in another data centre, and waiting for it
 * took most of the response time. Page records are an audit trail, so a lost one never changes what the page shows.
 */
@Component
public class PageRecordWriter {
    private static final Logger log = LoggerFactory.getLogger(PageRecordWriter.class);
    private static final int QUEUE_CAPACITY = 50;
    private static final int HISTORY_WAIT_SECONDS = 3;

    private final RunRecordStore records;
    private final ObservationHistoryService history;
    // One writer leaves the other pooled connections free for the assistant. The bound protects memory in an outage.
    private final ThreadPoolExecutor writer = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(QUEUE_CAPACITY), task -> new Thread(task, "page-records"));
    /** The newest unsaved lookup for each place. */
    private final Map<Long, CountDownLatch> pending = new ConcurrentHashMap<>();
    private volatile boolean lastSaveFailed;

    public PageRecordWriter(RunRecordStore records, ObservationHistoryService history) {
        this.records = records;
        this.history = history;
    }

    /**
     * Queues one finished lookup and returns the ID it will be saved under. Returns null when records are disabled,
     * the queue is full, or the previous save failed, so an outage does not keep handing out IDs without a record.
     */
    public String save(long locationId, Instant startedAt, ObservationFactsResponse facts) {
        String runId = records.newRunId();
        if (runId == null) return null;
        boolean likelyToSave = !lastSaveFailed;
        CountDownLatch saved = new CountDownLatch(1);
        pending.put(locationId, saved);
        boolean queued = enqueue(() -> {
            try {
                write(runId, locationId, startedAt, facts);
            } finally {
                release(locationId, saved);
            }
        });
        if (!queued) release(locationId, saved);
        return queued && likelyToSave ? runId : null;
    }

    /** Waits briefly for a place's queued lookup, so its history includes the visit that was just answered. */
    public void awaitSaved(long locationId) {
        CountDownLatch saved = pending.get(locationId);
        if (saved == null) return;
        try {
            saved.await(HISTORY_WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void release(long locationId, CountDownLatch saved) {
        pending.remove(locationId, saved);
        saved.countDown();
    }

    /** Queues a lookup whose data source failed. */
    public void saveFailure(long locationId) {
        enqueue(() -> {
            String runId = records.begin("PAGE_FACTS", locationId);
            if (runId != null) records.finish(runId, "FAILED");
        });
    }

    private void write(String runId, long locationId, Instant startedAt, ObservationFactsResponse facts) {
        try {
            records.recordPage(runId, locationId, startedAt, facts);
            lastSaveFailed = false;
        } catch (RuntimeException failure) {
            lastSaveFailed = true;
            log.error("Page run record {} was not saved.", runId, failure);
            if (failure instanceof RunRecordUnavailableException unavailable && unavailable.connectionFailed()) return;
        }
        history.capture(facts);
    }

    private boolean enqueue(Runnable task) {
        try {
            writer.execute(() -> {
                try {
                    task.run();
                } catch (RuntimeException failure) {
                    log.error("A page lookup could not be recorded.", failure);
                }
            });
            return true;
        } catch (RejectedExecutionException full) {
            log.warn("A page lookup was not recorded because too many are waiting or the server is stopping.");
            return false;
        }
    }

    /** Runs before the database pool closes, so a normal restart or deployment keeps the records already queued. */
    @PreDestroy
    void close() throws InterruptedException {
        writer.shutdown();
        if (!writer.awaitTermination(10, TimeUnit.SECONDS)) {
            log.warn("{} page lookups were not recorded before shutdown.", writer.shutdownNow().size());
        }
    }
}
