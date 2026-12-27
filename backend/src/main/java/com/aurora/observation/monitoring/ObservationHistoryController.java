package com.aurora.observation.monitoring;
import com.aurora.observation.record.PageRecordWriter;
import org.springframework.web.bind.annotation.*;
@RestController
@RequestMapping("/api/v1/history")
public class ObservationHistoryController {
    private final ObservationHistoryService history;
    private final PageRecordWriter pageRecords;
    public ObservationHistoryController(ObservationHistoryService history,PageRecordWriter pageRecords) {this.history=history;this.pageRecords=pageRecords;}
    // The page asks for history as soon as its facts arrive, while that visit may still be saving.
    @GetMapping("/{locationId}") public ObservationHistoryService.History history(@PathVariable long locationId) {
        pageRecords.awaitSaved(locationId);
        return history.history(locationId);
    }
}
