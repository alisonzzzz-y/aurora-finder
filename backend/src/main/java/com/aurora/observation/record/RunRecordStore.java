package com.aurora.observation.record;

import com.aurora.observation.dto.ObservationFactsResponse;
import java.util.Optional;

public interface RunRecordStore {
    default boolean historyAvailable() { return false; }
    default void saveHistory(com.aurora.observation.monitoring.ObservationSnapshot snapshot) {}
    default java.util.List<com.aurora.observation.monitoring.ObservationSnapshot> history(long locationId) { return java.util.List.of(); }

    String begin(String kind, Long locationId);

    void recordFacts(String runId, ObservationFactsResponse facts);

    void recordTool(String runId, int sequence, String name, String outcome, String evidenceJson);

    void finish(String runId, String status);

    /** An ID for a record that will be saved later, or null when records are disabled. */
    default String newRunId() { return null; }

    /** Saves one finished page lookup, completely or not at all, under an ID from {@link #newRunId()}. */
    default void recordPage(String runId, long locationId, java.time.Instant startedAt, ObservationFactsResponse facts) {}

    Optional<RunRecord> find(String runId);
}
