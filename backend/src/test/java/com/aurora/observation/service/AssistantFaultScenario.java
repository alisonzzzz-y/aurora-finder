package com.aurora.observation.service;

import com.aurora.observation.dto.Location;
import com.aurora.observation.dto.WeatherCloudPoint;
import com.aurora.observation.dto.WeatherForecastResponse;
import com.aurora.observation.monitoring.ObservationHistoryService;
import com.aurora.observation.dto.OvationForecast;
import com.aurora.observation.dto.OvationGridPoint;
import com.aurora.observation.provider.OvationProvider;
import com.aurora.observation.provider.ProviderFailure;
import com.aurora.observation.provider.ProviderUnavailableException;
import com.aurora.observation.provider.WeatherProvider;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.stream.IntStream;

import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Controlled inputs for the four failure cases. Real services run on top of failing or outdated providers. */
enum AssistantFaultScenario {
    POLAR_DAY("今晚适合看极光吗？几点最暗？", "Is tonight good for seeing aurora here? When is it darkest?"),
    TWILIGHT_ONLY("今晚适合看极光吗？几点最暗？", "Is tonight good for seeing aurora here? When is it darkest?"),
    MISSING_CLOUD("今晚云量怎么样？适合看极光吗？", "What will the clouds be like tonight, and is it good for aurora?"),
    EXPIRED_AURORA("现在这里的极光活动强吗？", "How strong is aurora activity here right now?"),
    FACTS_TOOL_FAILURE("今晚适合看极光吗？", "Is tonight good for seeing aurora here?"),
    SEARCH_TOOL_FAILURE("特罗姆瑟今晚能看极光吗？", "Can I see aurora in Tromso tonight?");

    static final Instant NOW = Instant.parse("2026-12-25T18:10:00Z");
    static final Instant EXPIRED_AT = Instant.parse("2026-12-25T15:00:00Z");
    private static final Location TROMSO = new Location(3133895, "Tromsø", "Troms", "Tromsø", "Norway", 69.6489, 18.95508, "Europe/Oslo");
    private static final Location MCMURDO = new Location(13664897, "McMurdo Station", null, null, null, -77.84114, 166.68644, "Antarctica/McMurdo");
    private static final Location USHUAIA = new Location(3833367, "Ushuaia", "Tierra del Fuego", null, "Argentina", -54.81084, -68.31591, "America/Argentina/Ushuaia");

    final String chinese;
    final String english;

    AssistantFaultScenario(String chinese, String english) {
        this.chinese = chinese;
        this.english = english;
    }

    Location place() {
        return switch (this) {
            case POLAR_DAY -> MCMURDO;
            case TWILIGHT_ONLY -> USHUAIA;
            default -> TROMSO;
        };
    }

    /** The search case starts without a selected place, as a new chat does. */
    Long selectedLocationId() {
        return this == SEARCH_TOOL_FAILURE ? null : place().id();
    }

    ObservationToolsService tools() {
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        LocationService locations = mock(LocationService.class);
        var timeout = new ProviderUnavailableException(ProviderFailure.TIMEOUT, "upstream detail that must stay private");
        if (this == SEARCH_TOOL_FAILURE) when(locations.search(anyString())).thenThrow(timeout);
        else when(locations.search(anyString())).thenReturn(List.of(place()));
        if (this == FACTS_TOOL_FAILURE) when(locations.get(anyLong())).thenThrow(timeout);
        else when(locations.get(anyLong())).thenReturn(place());

        WeatherProvider weather = mock(WeatherProvider.class);
        if (this == MISSING_CLOUD) when(weather.forecast(anyDouble(), anyDouble())).thenThrow(timeout);
        else when(weather.forecast(anyDouble(), anyDouble())).thenReturn(clouds());
        OvationProvider ovation = mock(OvationProvider.class);
        Instant forecastTime = this == EXPIRED_AURORA ? EXPIRED_AT : NOW.plusSeconds(2400);
        when(ovation.latest()).thenReturn(new OvationForecast(forecastTime.minusSeconds(3600), forecastTime, "NOAA SWPC OVATION",
                List.of(new OvationGridPoint(19, 70, 41), new OvationGridPoint(167, -78, 3), new OvationGridPoint(-68, -55, 0))));

        KpIndexService kp = mock(KpIndexService.class);
        GeomagneticStormForecastService storms = mock(GeomagneticStormForecastService.class);
        GeomagneticWarningsService warnings = mock(GeomagneticWarningsService.class);
        when(kp.latest()).thenThrow(timeout);
        when(storms.latest()).thenThrow(timeout);
        when(warnings.latest()).thenThrow(timeout);

        OutlookService outlooks = new OutlookService(locations, clock, new SolarDarknessService());
        ObservationFactsService facts = new ObservationFactsService(outlooks, new AuroraMapService(ovation, clock),
                new WeatherService(weather, clock), clock, new ViewingConditionsService(new SolarDarknessService()));
        return new ObservationToolsService(locations, facts, outlooks, kp, storms, warnings,
                mock(ObservationHistoryService.class), clock);
    }

    private WeatherForecastResponse clouds() {
        List<WeatherCloudPoint> hourly = IntStream.range(0, 60)
                .mapToObj(hour -> new WeatherCloudPoint(Instant.parse("2026-12-25T18:00:00Z").plusSeconds(3600L * hour),
                        20.5 + (hour * 7) % 60)).toList();
        return new WeatherForecastResponse(NOW.minusSeconds(600), NOW.plusSeconds(1800), "MET Norway",
                place().latitude(), place().longitude(), hourly);
    }
}
