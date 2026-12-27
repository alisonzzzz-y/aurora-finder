package com.aurora.observation.service;

import com.aurora.observation.dto.GeomagneticStormForecastResponse;
import com.aurora.observation.dto.GeomagneticWarningsResponse;
import com.aurora.observation.dto.KpIndexResponse;
import com.aurora.observation.dto.Location;
import com.aurora.observation.dto.NightOutlook;
import com.aurora.observation.dto.ObservationFactsResponse;
import com.aurora.observation.dto.OutlookResponse;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/** Read-only, source-backed operations available to a future assistant adapter. */
@Service
public class ObservationToolsService {
    private final com.aurora.observation.monitoring.ObservationHistoryService history;
    private static final java.time.Duration KP_PERIOD = java.time.Duration.ofHours(3);

    private final java.time.Clock clock;
    private final LocationService locations;
    private final ObservationFactsService facts;
    private final OutlookService outlooks;
    private final KpIndexService kpIndex;
    private final GeomagneticStormForecastService stormForecast;
    private final GeomagneticWarningsService warnings;

    public ObservationToolsService(LocationService locations, ObservationFactsService facts, OutlookService outlooks,
                                   KpIndexService kpIndex, GeomagneticStormForecastService stormForecast,
                                   GeomagneticWarningsService warnings, com.aurora.observation.monitoring.ObservationHistoryService history, java.time.Clock clock) {
        this.history = history;
        this.clock = clock;
        this.locations = locations;
        this.facts = facts;
        this.outlooks = outlooks;
        this.kpIndex = kpIndex;
        this.stormForecast = stormForecast;
        this.warnings = warnings;
    }

    /** Search candidates first; downstream tools use a selected provider location ID. */
    public List<Location> searchPlaces(String query) {
        return locations.search(query);
    }

    /** The same candidates, named in the language of the answer so the user can choose between them. */
    public List<Location> searchPlaces(String query, String language) {
        return locations.search(query, language);
    }

    /** The name a Chinese answer is likely to use for a place that was looked up by ID. */
    public String getChineseName(long locationId) {
        return locations.get(locationId, "zh").name();
    }

    /** Selects one explicitly requested local date from the supported three-night window. */
    public NightOutlook getNightOutlook(long locationId, LocalDate localDate) {
        Objects.requireNonNull(localDate, "localDate");
        OutlookResponse outlook = outlooks.forLocation(locationId);
        return outlook.nights().stream()
                .filter(night -> night.localDate().equals(localDate))
                .findFirst()
                .orElseThrow(() -> new UnsupportedNightDateException(localDate,
                        outlook.nights().stream().map(NightOutlook::localDate).toList()));
    }

    /** Returns existing local facts, including their source status and time coverage. */
    public ObservationFactsResponse getLocalNightFacts(long locationId) {
        return facts.forLocation(locationId);
    }

    public record KpPeriod(java.time.Instant periodStart, java.time.Instant periodEnd, double kp,
            com.aurora.observation.dto.KpIndexType type) {}

    /** NOAA labels the rest of the current UTC day ESTIMATED, so those periods are still ahead even though they are not PREDICTED. */
    public record GlobalKpForecast(java.time.Instant queriedAtUtc, java.time.Instant retrievedAt, String source,
            String scope, KpPeriod latestCompleted, KpPeriod highestUpcoming, List<KpPeriod> highestByUtcDate,
            List<KpPeriod> upcoming) {}

    public GlobalKpForecast getGlobalKpForecast() {
        var now = clock.instant();
        KpIndexResponse data = kpIndex.latest();
        var periods = data.records().stream()
                .map(r -> new KpPeriod(r.periodStart(), r.periodStart().plus(KP_PERIOD), r.kp(), r.type()))
                .sorted(java.util.Comparator.comparing(KpPeriod::periodStart)).toList();
        var upcoming = periods.stream().filter(period -> period.periodEnd().isAfter(now)).toList();
        var completed = periods.stream().filter(period -> !period.periodEnd().isAfter(now)).toList();
        var byDate = new java.util.TreeMap<LocalDate, KpPeriod>();
        for (KpPeriod period : upcoming) {
            byDate.merge(period.periodStart().atZone(java.time.ZoneOffset.UTC).toLocalDate(), period, ObservationToolsService::higher);
        }
        return new GlobalKpForecast(now, data.retrievedAt(), data.source(),
                "Global three-hour periods that have not ended yet. ESTIMATED and PREDICTED periods here are all forecast values.",
                completed.isEmpty() ? null : completed.getLast(),
                upcoming.stream().reduce(ObservationToolsService::higher).orElse(null),
                List.copyOf(byDate.values()), upcoming);
    }

    /** The earlier period wins a tie. */
    private static KpPeriod higher(KpPeriod first, KpPeriod second) {
        return second.kp() > first.kp() ? second : first;
    }

    public record RecentGeomagneticHistory(java.time.Instant queriedAtUtc, java.time.Instant retrievedAt,
            String source, String scope, List<com.aurora.observation.dto.KpIndexRecord> records) {}

    public RecentGeomagneticHistory getRecentGeomagneticHistory() {
        var now = clock.instant();
        var data = kpIndex.latest();
        var records = data.records().stream().filter(r ->
                r.type() != com.aurora.observation.dto.KpIndexType.PREDICTED
                && !r.periodStart().isBefore(now.minus(java.time.Duration.ofDays(3)))
                && !r.periodStart().plusSeconds(10800).isAfter(now))
                .sorted(java.util.Comparator.comparing(com.aurora.observation.dto.KpIndexRecord::periodStart)).toList();
        return new RecentGeomagneticHistory(now, data.retrievedAt(), data.source(),
                "Available completed global three-hour readings from the past 72 hours. Gaps are unknown; not local sighting evidence.", records);
    }

    public record LocalHistory(String status, LocalDate requestedLocalDate, String scope,
            List<com.aurora.observation.monitoring.ObservationSnapshot> snapshots) {}

    public LocalHistory getLocalHistory(long locationId, LocalDate localDate) {
        var result = history.history(locationId);
        var selected = result.snapshots().stream().filter(snapshot -> {
            var zone = java.time.ZoneId.of(snapshot.timezone());
            var start = localDate.atTime(12, 0).atZone(zone).toInstant();
            var end = localDate.plusDays(1).atTime(12, 0).atZone(zone).toInstant();
            return !snapshot.capturedAt().isBefore(start) && snapshot.capturedAt().isBefore(end);
        }).toList();
        return new LocalHistory(result.status(), localDate,
                "Saved forecast snapshots captured between local noon and next noon, retained for seven days. Not verified sightings; empty means no stored evidence, not no aurora.", selected);
    }

    public GeomagneticStormForecastResponse getThreeDayStormForecast() {
        return stormForecast.latest();
    }

    public GeomagneticWarningsResponse getActiveGeomagneticWarnings() {
        return warnings.latest();
    }
}