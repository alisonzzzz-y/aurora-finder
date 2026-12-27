package com.aurora.observation.controller;

import com.aurora.observation.dto.ObservationFactsResponse;
import com.aurora.observation.record.PageRecordWriter;
import com.aurora.observation.service.*;
import org.junit.jupiter.api.Test;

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
    private final PageRecordWriter pageRecords = mock(PageRecordWriter.class);
    private final ObservationController controller = new ObservationController(mock(LocationService.class),
            mock(OutlookService.class), mock(AuroraMapService.class), mock(KpIndexService.class),
            mock(WeatherService.class), facts, mock(GeomagneticStormForecastService.class),
            mock(GeomagneticWarningsService.class), pageRecords);
    private final ObservationFactsResponse result = new ObservationFactsResponse(Instant.parse("2026-10-31T00:00:00Z"),
            null, null, null, null, null, null);

    @Test
    void returnsTheRunIdOfTheQueuedRecord() {
        when(facts.forLocation(42)).thenReturn(result);
        when(pageRecords.save(eq(42L), any(), eq(result))).thenReturn("run-1");

        assertEquals("run-1", controller.facts(42).runId());
    }

    @Test
    void factsAreServedWithoutARunIdWhenNothingIsRecorded() {
        when(facts.forLocation(42)).thenReturn(result);

        var response = controller.facts(42);

        assertEquals(result.generatedAtUtc(), response.generatedAtUtc());
        assertNull(response.runId());
    }

    @Test
    void aFailedLookupIsRecordedAndKeepsItsOriginalError() {
        var original = new IllegalStateException("source failed");
        when(facts.forLocation(42)).thenThrow(original);

        assertSame(original, assertThrows(IllegalStateException.class, () -> controller.facts(42)));
        verify(pageRecords).saveFailure(42);
        verify(pageRecords, never()).save(anyLong(), any(), any());
    }
}
