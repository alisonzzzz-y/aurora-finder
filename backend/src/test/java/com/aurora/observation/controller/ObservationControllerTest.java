package com.aurora.observation.controller;

import com.aurora.observation.dto.ObservationFactsResponse;
import com.aurora.observation.monitoring.ObservationHistoryService;
import com.aurora.observation.record.RunRecordStore;
import com.aurora.observation.record.RunRecordUnavailableException;
import com.aurora.observation.service.*;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.CannotCreateTransactionException;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class ObservationControllerTest {
    private final ObservationFactsService facts = mock(ObservationFactsService.class);
    private final RunRecordStore records = mock(RunRecordStore.class);
    private final ObservationHistoryService history = mock(ObservationHistoryService.class);
    private final ObservationController controller = new ObservationController(mock(LocationService.class),
            mock(OutlookService.class), mock(AuroraMapService.class), mock(KpIndexService.class),
            mock(WeatherService.class), facts, mock(GeomagneticStormForecastService.class),
            mock(GeomagneticWarningsService.class), records, history);
    private final ObservationFactsResponse result = new ObservationFactsResponse(Instant.parse("2026-10-31T00:00:00Z"),
            null, null, null, null, null, null);

    @Test
    void returnsTheRunIdOfASavedRecord() {
        when(facts.forLocation(42)).thenReturn(result);
        when(records.recordPage(eq(42L), any(), eq(result))).thenReturn("run-1");

        assertEquals("run-1", controller.facts(42).runId());
        verify(history).capture(result);
    }

    @Test
    void anUnreachableDatabaseIsTriedOnlyOnceAndDoesNotHideTheFacts() {
        when(facts.forLocation(42)).thenReturn(result);
        when(records.recordPage(eq(42L), any(), eq(result))).thenThrow(
                new RunRecordUnavailableException(new CannotCreateTransactionException("down")));

        var response = controller.facts(42);

        assertEquals(result.generatedAtUtc(), response.generatedAtUtc());
        assertNull(response.runId());
        verifyNoInteractions(history);
    }

    @Test
    void aRejectedRecordStillAllowsTheHistorySnapshot() {
        when(facts.forLocation(42)).thenReturn(result);
        when(records.recordPage(eq(42L), any(), eq(result))).thenThrow(
                new RunRecordUnavailableException(new DataIntegrityViolationException("rejected")));

        assertNull(controller.facts(42).runId());
        verify(history).capture(result);
    }

    @Test
    void aFailedLookupIsRecordedAndKeepsItsOriginalError() {
        var original = new IllegalStateException("source failed");
        when(facts.forLocation(42)).thenThrow(original);
        when(records.begin("PAGE_FACTS", 42L)).thenReturn("run-1");
        doThrow(new RunRecordUnavailableException(new RuntimeException("down"))).when(records).finish("run-1", "FAILED");

        assertSame(original, assertThrows(IllegalStateException.class, () -> controller.facts(42)));
        verify(records).finish("run-1", "FAILED");
        verifyNoInteractions(history);
    }
}
