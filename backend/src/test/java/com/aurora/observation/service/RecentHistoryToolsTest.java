package com.aurora.observation.service;
import com.aurora.observation.dto.*;
import com.aurora.observation.monitoring.*;
import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class RecentHistoryToolsTest {
    private final KpIndexService kp=mock(KpIndexService.class);
    private final ObservationHistoryService history=mock(ObservationHistoryService.class);
    private final Instant now=Instant.parse("2026-10-12T12:00:00Z");
    private ObservationToolsService tools() { return new ObservationToolsService(mock(LocationService.class),mock(ObservationFactsService.class),mock(OutlookService.class),kp,mock(GeomagneticStormForecastService.class),mock(GeomagneticWarningsService.class),history,Clock.fixed(now,ZoneOffset.UTC)); }
    private KpIndexRecord kp(String at,KpIndexType type) {return new KpIndexRecord(Instant.parse(at),7,type,null,AuroraActivityLevel.HIGH,NoaaGeomagneticStormScale.G3);}
    @Test void historySeparatesPastReadingsFromForecastsAndIncompleteIntervals() {
        when(kp.latest()).thenReturn(new KpIndexResponse(now,"NOAA",List.of(kp("2026-10-11T00:00:00Z",KpIndexType.OBSERVED),kp("2026-10-11T03:00:00Z",KpIndexType.ESTIMATED),kp("2026-10-11T06:00:00Z",KpIndexType.PREDICTED),kp("2026-10-12T12:00:00Z",KpIndexType.ESTIMATED),kp("2026-10-01T00:00:00Z",KpIndexType.OBSERVED))));
        var result=tools().getRecentGeomagneticHistory();
        assertEquals(now,result.queriedAtUtc()); assertEquals(2,result.records().size());
        assertEquals("NOAA",result.source());
    }
    @Test void highestUpcomingKpIncludesEstimatedPeriodsThatHaveNotEnded() {
        when(kp.latest()).thenReturn(new KpIndexResponse(now,"NOAA",List.of(
                period("2026-10-12T06:00:00Z",6.0,KpIndexType.ESTIMATED), period("2026-10-12T09:00:00Z",5.0,KpIndexType.OBSERVED),
                period("2026-10-12T12:00:00Z",3.0,KpIndexType.ESTIMATED), period("2026-10-12T21:00:00Z",3.67,KpIndexType.ESTIMATED),
                period("2026-10-13T00:00:00Z",1.67,KpIndexType.PREDICTED), period("2026-10-13T03:00:00Z",1.67,KpIndexType.PREDICTED))));
        var result=tools().getGlobalKpForecast();
        assertEquals(3.67,result.highestUpcoming().kp());
        assertEquals(Instant.parse("2026-10-13T00:00:00Z"),result.highestUpcoming().periodEnd());
        assertEquals(Instant.parse("2026-10-12T09:00:00Z"),result.latestCompleted().periodStart());
        assertEquals(4,result.upcoming().size());
        assertEquals(List.of(3.67,1.67),result.highestByUtcDate().stream().map(ObservationToolsService.KpPeriod::kp).toList());
        assertEquals(Instant.parse("2026-10-13T00:00:00Z"),result.highestByUtcDate().getLast().periodStart());
    }
    private KpIndexRecord period(String at,double value,KpIndexType type) {return new KpIndexRecord(Instant.parse(at),value,type,null,AuroraActivityLevel.LOW,NoaaGeomagneticStormScale.BELOW_G1);}
    private ObservationSnapshot sample(String at) {return new ObservationSnapshot(42,"Dublin","Europe/Dublin",Instant.parse(at),0,"CURRENT",now,now,10.0,true,"HIGH",now,now,"sky-conditions-v2","CURRENT",now);}
    @Test void historicalNightUsesLocalNoonBoundariesAcrossClockChange() {
        var first=sample("2026-10-24T11:00:00Z"); var last=sample("2026-10-25T11:59:00Z");
        when(history.history(42)).thenReturn(new ObservationHistoryService.History("AVAILABLE",7,List.of(sample("2026-10-24T10:59:00Z"),first,last,sample("2026-10-25T12:00:00Z"))));
        assertEquals(List.of(first,last),tools().getLocalHistory(42,LocalDate.of(2026,10,24)).snapshots());
    }
}
