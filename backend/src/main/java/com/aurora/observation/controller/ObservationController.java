package com.aurora.observation.controller;

import com.aurora.observation.dto.Location;
import com.aurora.observation.dto.OutlookResponse;
import com.aurora.observation.dto.AuroraMapResponse;
import com.aurora.observation.service.LocationService;
import com.aurora.observation.service.OutlookService;
import com.aurora.observation.service.AuroraMapService;
import com.aurora.observation.service.KpIndexService;
import com.aurora.observation.dto.KpIndexResponse;
import com.aurora.observation.dto.LocalAuroraActivityResponse;
import com.aurora.observation.dto.WeatherForecastResponse;
import com.aurora.observation.dto.ObservationFactsResponse;
import com.aurora.observation.dto.GeomagneticStormForecastResponse;
import com.aurora.observation.dto.GeomagneticWarningsResponse;
import com.aurora.observation.service.ObservationFactsService;
import com.aurora.observation.service.GeomagneticStormForecastService;
import com.aurora.observation.service.GeomagneticWarningsService;
import com.aurora.observation.service.WeatherService;
import com.aurora.observation.record.PageRecordWriter;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;

@RestController
@RequestMapping("/api/v1")
public class ObservationController {
    private final LocationService locations;
    private final OutlookService outlook;
    private final AuroraMapService auroraMap;
    private final KpIndexService kpIndex;
    private final WeatherService weather;
    private final ObservationFactsService facts;
    private final GeomagneticStormForecastService geomagneticStormForecast;
    private final GeomagneticWarningsService geomagneticWarnings;
    private final PageRecordWriter pageRecords;

    public ObservationController(LocationService locations, OutlookService outlook, AuroraMapService auroraMap,
                                 KpIndexService kpIndex, WeatherService weather, ObservationFactsService facts,
                                 GeomagneticStormForecastService geomagneticStormForecast,
                                 GeomagneticWarningsService geomagneticWarnings, PageRecordWriter pageRecords) {
        this.locations = locations;
        this.outlook = outlook;
        this.auroraMap = auroraMap;
        this.kpIndex = kpIndex;
        this.weather = weather;
        this.facts = facts;
        this.geomagneticStormForecast = geomagneticStormForecast;
        this.geomagneticWarnings = geomagneticWarnings;
        this.pageRecords = pageRecords;
    }

    @GetMapping("/locations")
    public List<Location> search(@RequestParam String q, @RequestParam(required = false) String language) {
        return locations.search(q, language);
    }

    @GetMapping("/locations/{locationId}")
    public Location location(@PathVariable long locationId, @RequestParam(defaultValue = "en") String language) {
        return locations.get(locationId, language);
    }

    @GetMapping("/outlooks/{locationId}")
    public OutlookResponse outlook(@PathVariable long locationId) {
        return outlook.forLocation(locationId);
    }

    @GetMapping("/facts/{locationId}")
    public ObservationFactsResponse facts(@PathVariable long locationId) {
        Instant startedAt = Instant.now();
        ObservationFactsResponse result;
        try {
            result = facts.forLocation(locationId);
        } catch (RuntimeException failure) {
            pageRecords.saveFailure(locationId);
            throw failure;
        }
        // Run records are an audit trail. Saving them must neither delay nor hide the place's source facts.
        String runId = pageRecords.save(locationId, startedAt, result);
        return new ObservationFactsResponse(result.generatedAtUtc(), result.outlook(), result.auroraActivity(),
                result.cloudForecast(), result.solarDarkness(), result.coverage(), result.sourceStatus(), runId, result.viewingConditions());
    }

    @GetMapping("/aurora-map")
    public AuroraMapResponse auroraMap() {
        return auroraMap.latest();
    }

    @GetMapping("/aurora-activity")
    public LocalAuroraActivityResponse auroraActivity(@RequestParam double latitude, @RequestParam double longitude) {
        return auroraMap.forCoordinates(latitude, longitude);
    }

    @GetMapping("/kp-index")
    public KpIndexResponse kpIndex() {
        return kpIndex.latest();
    }

    @GetMapping("/geomagnetic-storm-forecast")
    public GeomagneticStormForecastResponse geomagneticStormForecast() {
        return geomagneticStormForecast.latest();
    }

    @GetMapping("/geomagnetic-warnings")
    public GeomagneticWarningsResponse geomagneticWarnings() {
        return geomagneticWarnings.latest();
    }

    @GetMapping("/weather-forecast")
    public WeatherForecastResponse weatherForecast(@RequestParam double latitude, @RequestParam double longitude,
                                                   @RequestParam String timezone) {
        return weather.forecast(latitude, longitude, timezone);
    }
}
