package com.aurora.observation.service;

import com.aurora.observation.dto.*;
import com.aurora.observation.provider.OpenAiAssistantProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/** One conversation can read several places or nights; every cloud value must still belong to its own place and night. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AssistantMultiPlaceTest {
    private static final Location TROMSO = new Location(1, "Tromsø", "Troms", "Tromsø", "Norway", 69.65, 18.96, "Europe/Oslo");
    private static final Location REYKJAVIK = new Location(2, "Reykjavik", "Capital Region", "", "Iceland", 64.14, -21.9, "Atlantic/Reykjavik");
    private static final Instant NOW = Instant.parse("2026-12-27T17:00:00Z");
    private static final LocalDate TONIGHT = LocalDate.of(2026, 12, 27);

    private final ObjectMapper mapper = new ObjectMapper();
    @Mock private OpenAiAssistantProvider openAi;
    @Mock private ObservationToolsService tools;

    /** Tromsø has 79% at 23:00 tonight and 20% tomorrow; Reykjavik has 94.5% and 60%. At 02:00 they add 5 points. */
    private ObservationFactsResponse facts(Location place, double tonight, double tomorrow) {
        ZoneId zone = ZoneId.of(place.timezone());
        var nights = IntStream.range(0, 3).mapToObj(day -> {
            LocalDate date = TONIGHT.plusDays(day);
            return new NightOutlook(date, "", date.atTime(LocalTime.NOON).atZone(zone).toInstant(),
                    date.plusDays(1).atTime(LocalTime.NOON).atZone(zone).toInstant(), OutlookLevel.INSUFFICIENT_DATA,
                    OutlookReasonCode.RULES_NOT_VALIDATED, null);
        }).toList();
        var points = List.of(point(zone, 0, 23, tonight), point(zone, 1, 2, tonight + 5), point(zone, 1, 23, tomorrow), point(zone, 2, 2, tomorrow + 5));
        var forecast = new WeatherForecastResponse(NOW, NOW.plusSeconds(3600), "MET Norway", place.latitude(), place.longitude(), points);
        var clouds = new SourceFact<>(FactFetchStatus.CURRENT, FactTimeScope.THREE_LOCAL_NIGHTS, NOW, null, null, NOW,
                NOW.plusSeconds(3600), "MET Norway", "https://example.test/weather", null, forecast);
        return new ObservationFactsResponse(NOW, new OutlookResponse(place, NOW, RuleStatus.NOT_VALIDATED, nights), null, clouds,
                null, null, FactFetchStatus.CURRENT);
    }

    private WeatherCloudPoint point(ZoneId zone, int day, int hour, double cloud) {
        return new WeatherCloudPoint(TONIGHT.plusDays(day).atTime(hour, 0).atZone(zone).toInstant(), cloud);
    }

    private AssistantChatResponse chat(String question, Long locationId, String answer, JsonNode... calls) {
        when(tools.getLocalNightFacts(1)).thenReturn(facts(TROMSO, 79, 20));
        when(tools.getLocalNightFacts(2)).thenReturn(facts(REYKJAVIK, 94.5, 60));
        when(tools.searchPlaces("Tromso")).thenReturn(List.of(TROMSO));
        when(tools.searchPlaces("Reykjavik")).thenReturn(List.of(REYKJAVIK));
        when(tools.getChineseName(1)).thenReturn("特罗姆瑟");
        when(tools.getChineseName(2)).thenReturn("雷克雅未克");
        when(openAi.model()).thenReturn("gpt-6-luna");
        ArrayNode first = mapper.createArrayNode();
        for (JsonNode call : calls) first.add(call);
        when(openAi.respond(anyString(), any(ArrayNode.class), any(ArrayNode.class)))
                .thenReturn(mapper.createObjectNode().set("output", first)).thenReturn(text(answer));
        return new AssistantService(openAi, tools, mapper).chat(new AssistantChatRequest(question, "zh", locationId, List.of()));
    }

    private AssistantChatResponse switchPlace(String answer) {
        return chat("今晚换成雷克雅未克呢？", 1L, answer, facts(1), search("Reykjavik"), facts(2));
    }

    private AssistantChatResponse comparePlaces(String answer) {
        return chat("今晚特罗姆瑟和雷克雅未克哪里云少？", null, answer, search("Tromso"), facts(1), search("Reykjavik"), facts(2));
    }

    private AssistantChatResponse compareNights(String answer) {
        return chat("今晚和明晚哪天云少？", 1L, answer, facts(1), night("2026-12-27"), night("2026-12-28"));
    }

    @Test
    void switchingPlaceKeepsTheAnswerAndMovesTheConversation() {
        String answer = "雷克雅未克今晚云很多，23:00: 94.5%。";
        var response = switchPlace(answer);
        assertEquals(answer, response.answer());
        assertEquals(2L, response.selectedLocationId());
    }

    @Test
    void afterSwitchingPlaceTheSourceReadingsLeaveOutTheEarlierPlace() {
        String answer = switchPlace("雷克雅未克今晚 23:00: 79%。").answer();
        assertTrue(answer.contains("Reykjavik"), answer);
        assertFalse(answer.contains("Tromsø"), answer);
        assertTrue(answer.contains("94.5%"), answer);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "特罗姆瑟：23:00: 79%，02:00: 84%。\n雷克雅未克：23:00: 94.5%。",
            "- **Tromso** 2026-12-27：23:00: 79%\n- **Reykjavik** 2026-12-27：23:00: 94.5%，02:00: 99.5%"})
    void comparedPlacesKeepValuesThatMatchTheirOwnPlace(String answer) {
        var response = comparePlaces(answer);
        assertEquals(answer, response.answer());
        assertNull(response.selectedLocationId());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "特罗姆瑟：23:00: 94.5%。\n雷克雅未克：23:00: 79%。",
            "23:00: 79%。特罗姆瑟云更少。",
            "特罗姆瑟 23:00: 79%，而雷克雅未克是 50%。"})
    void comparedPlacesRejectSwappedUnnamedOrUncheckedValues(String answer) {
        assertTrue(comparePlaces(answer).answer().contains("直接列出天气来源"), answer);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "今晚 23:00: 79%，次日 02:00: 84%。\n明晚 23:00: 20%，明晚更好。",
            "12月27日：23:00: 79%。\n12月28日：23:00: 20%，02:00: 25%。",
            "2026-12-27：23:00: 79%，02:00: 84%\n2026-12-28：23:00: 20%，02:00: 25%"})
    void comparedNightsKeepValuesThatMatchTheirOwnNight(String answer) {
        assertEquals(answer, compareNights(answer).answer());
    }

    @Test
    void comparedNightsRejectSwappedValues() {
        assertTrue(compareNights("今晚 23:00: 20%。\n明晚 23:00: 79%。").answer().contains("直接列出天气来源"));
    }

    @Test
    void aNightHeadingAlsoCoversItsHoursAfterMidnightButAnExactTimestampDoesNot() {
        String heading = "2026-12-27 夜间：23:00: 79%，02:00: 84%。";
        assertEquals(heading, chat("今晚呢？", 1L, heading, facts(1)).answer());
        assertTrue(chat("今晚呢？", 1L, "2026-12-27 02:00: 84%。", facts(1)).answer().contains("直接列出天气来源"));
    }

    private JsonNode facts(long id) { return call("get_local_night_facts", "{\"location_id\":" + id + "}"); }
    private JsonNode search(String query) { return call("search_places", "{\"query\":\"" + query + "\"}"); }
    private JsonNode night(String date) { return call("get_night_cloud_forecast", "{\"location_id\":1,\"local_date\":\"" + date + "\"}"); }

    private JsonNode call(String name, String arguments) {
        return mapper.createObjectNode().put("type", "function_call").put("call_id", name).put("name", name).put("arguments", arguments);
    }

    private JsonNode text(String value) {
        var content = mapper.createArrayNode().add(mapper.createObjectNode().put("type", "output_text").put("text", value));
        return mapper.createObjectNode().set("output", mapper.createArrayNode()
                .add(mapper.createObjectNode().put("type", "message").set("content", content)));
    }
}
