package com.aurora.observation.record;

import com.aurora.observation.dto.ObservationFactsResponse;
import com.aurora.observation.monitoring.ObservationHistoryController;
import com.aurora.observation.monitoring.ObservationHistoryService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.CannotCreateTransactionException;

import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@Timeout(20)
class PageRecordWriterTest {
    private static final Instant START = Instant.parse("2026-12-27T00:00:00Z");
    private final RunRecordStore records = mock(RunRecordStore.class);
    private final ObservationHistoryService history = mock(ObservationHistoryService.class);
    private final PageRecordWriter writer = new PageRecordWriter(records, history);
    private final CountDownLatch database = new CountDownLatch(1);
    private final ObservationFactsResponse facts = new ObservationFactsResponse(START, null, null, null, null, null, null);

    @AfterEach
    void stop() throws InterruptedException {
        database.countDown();
        writer.close();
    }

    @Test
    void answersBeforeASlowDatabaseHasSaved() throws Exception {
        when(records.newRunId()).thenReturn("run-1");
        slowDatabase();

        assertEquals("run-1", writer.save(42, START, facts));
        verifyNoInteractions(history);

        database.countDown();
        writer.close();
        verify(records).recordPage("run-1", 42, START, facts);
        verify(history).capture(facts);
    }

    @Test
    void shutdownKeepsQueuedRecords() throws Exception {
        when(records.newRunId()).thenReturn("run-1", "run-2", "run-3");
        for (int i = 0; i < 3; i++) writer.save(42, START, facts);

        writer.close();

        for (String id : new String[]{"run-1", "run-2", "run-3"}) verify(records).recordPage(id, 42, START, facts);
        assertNull(writer.save(42, START, facts));
    }

    @Test
    void anOutageStopsHandingOutIdsUntilASaveWorksAgain() {
        when(records.newRunId()).thenReturn("lost", "also-lost", "saved", "next");
        var down = new RunRecordUnavailableException(new CannotCreateTransactionException("down"));
        doThrow(down).doThrow(down).doNothing().when(records).recordPage(anyString(), anyLong(), any(), any());

        assertEquals("lost", writer.save(42, START, facts));
        writer.awaitSaved(42);
        assertNull(writer.save(42, START, facts));
        writer.awaitSaved(42);
        verifyNoInteractions(history);
        assertNull(writer.save(42, START, facts));
        writer.awaitSaved(42);
        assertEquals("next", writer.save(42, START, facts));
    }

    @Test
    void aRejectedRecordStillAllowsTheHistorySnapshot() {
        when(records.newRunId()).thenReturn("run-1");
        doThrow(new RunRecordUnavailableException(new DataIntegrityViolationException("rejected")))
                .when(records).recordPage(anyString(), anyLong(), any(), any());

        writer.save(42, START, facts);
        writer.awaitSaved(42);

        verify(history).capture(facts);
    }

    @Test
    void aFullQueueServesTheFactsWithoutARunId() {
        when(records.newRunId()).thenReturn("run");
        slowDatabase();
        // One lookup is being written and 50 are waiting.
        for (int i = 0; i < 51; i++) assertEquals("run", writer.save(i, START, facts));

        assertNull(writer.save(99, START, facts));
        writer.awaitSaved(99); // must return: nothing is pending for this place
    }

    @Test
    void historyWaitsForTheVisitThatIsStillSaving() throws Exception {
        when(records.newRunId()).thenReturn("run-1");
        slowDatabase();
        var controller = new ObservationHistoryController(history, writer);
        writer.save(42, START, facts);

        var request = CompletableFuture.supplyAsync(() -> controller.history(42));
        controller.history(7); // another place does not wait
        verify(history, never()).history(42);
        database.countDown();
        request.get(5, TimeUnit.SECONDS);

        var order = inOrder(history);
        order.verify(history).capture(facts);
        order.verify(history).history(42);
    }

    @Test
    void disabledRecordsAreNotQueued() {
        assertNull(writer.save(42, START, facts));
        verify(records, never()).recordPage(any(), anyLong(), any(), any());
    }

    @Test
    void aFailedLookupIsRecordedAsFailed() throws Exception {
        when(records.begin("PAGE_FACTS", 42L)).thenReturn("run-1");
        writer.saveFailure(42);
        writer.close();
        verify(records).finish("run-1", "FAILED");
    }

    private void slowDatabase() {
        doAnswer(call -> database.await(10, TimeUnit.SECONDS)).when(records).recordPage(anyString(), anyLong(), any(), any());
    }
}
