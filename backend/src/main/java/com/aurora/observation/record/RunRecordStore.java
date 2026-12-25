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

    /** Saves one finished page lookup and returns its run ID, or null when records are disabled. */
    default String recordPage(long locationId, java.time.Instant startedAt, ObservationFactsResponse facts) {
        String runId = begin("PAGE_FACTS", locationId);
        if (runId == null) return null;
        recordFacts(runId, facts);
        finish(runId, "COMPLETED");
        return runId;
    }

    Optional<RunRecord> find(String runId);
}
