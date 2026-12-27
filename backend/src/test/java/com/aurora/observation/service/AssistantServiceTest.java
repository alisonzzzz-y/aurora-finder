package com.aurora.observation.service;

import com.aurora.observation.dto.AssistantChatRequest;
import com.aurora.observation.dto.AssistantMessage;
import com.aurora.observation.dto.AssistantChatResponse;
import com.aurora.observation.dto.FactFetchStatus;
import com.aurora.observation.dto.FactTimeScope;
import com.aurora.observation.dto.ForecastCoverage;
import com.aurora.observation.dto.LocalAuroraActivityResponse;
import com.aurora.observation.dto.Location;
import com.aurora.observation.dto.NightOutlook;
import com.aurora.observation.dto.ObservationFactsResponse;
import com.aurora.observation.dto.OutlookLevel;
import com.aurora.observation.dto.OutlookReasonCode;
import com.aurora.observation.dto.OutlookResponse;
import com.aurora.observation.dto.RuleStatus;
import com.aurora.observation.dto.SourceFact;
import com.aurora.observation.dto.WeatherForecastResponse;
import com.aurora.observation.dto.WeatherCloudPoint;
import com.aurora.observation.provider.OpenAiAssistantProvider;
import com.aurora.observation.provider.ProviderFailure;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;
import java.time.LocalDate;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AssistantServiceTest {
    @Test
    void retriesTruncatedOutputOnceInsteadOfReturningHalfASentence() {
        var openAi = mock(OpenAiAssistantProvider.class);
        var mapper = new ObjectMapper();
        var partial = responseWithText(mapper, "The result was");
        partial.put("status", "incomplete");
        partial.putObject("incomplete_details").put("reason", "max_output_tokens");
        when(openAi.respond(anyString(), any(ArrayNode.class), any(ArrayNode.class)))
                .thenReturn(partial).thenReturn(responseWithText(mapper, "Global activity was strong. Local sightings are unverified."));
        var result = new AssistantService(openAi, mock(ObservationToolsService.class), mapper)
                .chat(new AssistantChatRequest("What happened?", "en", null, List.of()));
        assertEquals("Global activity was strong. Local sightings are unverified.", result.answer());
        verify(openAi, times(2)).respond(anyString(), any(ArrayNode.class), any(ArrayNode.class));
    }

    @Test
    void historicalLocalToolDoesNotRequireCurrentNightFacts() {
        var openAi = mock(OpenAiAssistantProvider.class);
        var tools = mock(ObservationToolsService.class);
        var mapper = new ObjectMapper();
        when(openAi.respond(anyString(), any(ArrayNode.class), any(ArrayNode.class)))
                .thenReturn(responseWithFunctionCall(mapper, "get_recent_geomagnetic_history", "{}"))
                .thenReturn(responseWithFunctionCall(mapper, "get_local_history", "{\"location_id\":42,\"local_date\":\"2026-10-09\"}"))
                .thenReturn(responseWithText(mapper, "Past global activity is available, but local sightings are unverified."));
        new AssistantService(openAi, tools, mapper).chat(new AssistantChatRequest("What happened two nights ago?", "en", 42L, List.of()));
        verify(tools).getRecentGeomagneticHistory();
        verify(tools).getLocalHistory(42, LocalDate.of(2026,10,9));
        verify(tools, never()).getLocalNightFacts(42);
    }

    @Test
    void oversizedNumericCandidateReplyAsksAgainInsteadOfThrowing() {
        OpenAiAssistantProvider openAi = mock(OpenAiAssistantProvider.class);
        ObservationToolsService tools = mock(ObservationToolsService.class);
        Location ireland = new Location(1, "Dublin", "Leinster", "Dublin City", "Ireland", 53, -6, "Europe/Dublin");
        Location usa = new Location(2, "Dublin", "Ohio", "Franklin", "United States", 40, -83, "America/New_York");
        AssistantService service = new AssistantService(openAi, tools, new ObjectMapper());
        AssistantChatResponse response = service.chat(new AssistantChatRequest("9".repeat(1000), "en", null,
                List.of(new AssistantMessage("assistant", "Choose a place", List.of(ireland, usa)))));
        assertEquals(2, response.locationCandidates().size());
        verify(openAi, never()).respond(anyString(), any(), any());
    }

    @Test
    void replacesHourlyCloudValuesThatDoNotMatchTheSelectedLocationSource() {
        AssistantChatResponse response = chatWithCloudSource(
                "At 20:00 cloud cover is 72%, and at 21:00 it is 18.7%.");

        assertTrue(response.answer().contains("To keep the numbers exact"));
        assertTrue(response.answer().contains("straight from the weather source"));
    }

    @Test
    void keepsHourlyCloudValuesThatMatchTheSelectedLocationSource() {
        AssistantChatResponse response = chatWithCloudSource(
                "At 20:00 cloud cover is 78.9%, and at 21:00 it is 18.7%.");

        assertEquals("At 20:00 cloud cover is 78.9%, and at 21:00 it is 18.7%.", response.answer());
    }

    @Test
    void rejectsHourlyCloudValuesWhenTheSourceHasNoCloudPoints() {
        AssistantChatResponse response = chatWithCloudSource(
                "At 20:00 cloud cover is 72%.", true);

        assertTrue(response.answer().contains("There is no cloud data for this period right now"));
    }

    @Test
    void rejectedSummaryStillShowsExactSourceSamplesWithLocalDates() {
        String answer = chatWithCloudSource("At 20:00 cloud cover is 72%.").answer();
        assertTrue(answer.contains("2026-09-28 20:00 +01:00: 78.9%"));
        assertTrue(answer.contains("2026-09-28 21:00 +01:00: 18.7%"));
        assertTrue(answer.contains("Source: MET Norway"));
        assertTrue(answer.contains("https://example.test/weather"));
        assertFalse(chatWithCloudSource("At 20:00 cloud cover is 72%.", true).answer().contains("cloud cover, local time"));
    }

    @Test
    void validatesChineseHourAndFullWidthPercentReadings() {
        assertTrue(chatWithCloudSource("云量20时约72％，21点约18.7%。").answer().contains("straight from the weather source"));
        String supported = "云量20时78.9％，21点18.7%。";
        assertEquals(supported, chatWithCloudSource(supported).answer());
    }

    @Test
    void ignoresUtcOffsetsWhenCheckingHourlyCloudValues() {
        String answer = "Dublin (UTC+01:00), 2026-09-28: 20:00: 78.9%, 21:00: 18.7%.";
        assertEquals(answer, chatWithCloudSource(answer).answer());
        String isoStyle = "20:00+01:00: 78.9%; GMT+1 21:00 18.7%.";
        assertEquals(isoStyle, chatWithCloudSource(isoStyle).answer());
    }

    @Test
    void checksTimeRangesAgainstTheirLowAndHighSamples() {
        String english = "From 20:00 to 21:00, cloud cover ranges between 18.7% and 78.9%.";
        assertEquals(english, chatWithCloudSource(english).answer());
        String chinese = "20时至21时云量约19%到79%。";
        assertEquals(chinese, chatWithCloudSource(chinese).answer());
        assertTrue(chatWithCloudSource("From 20:00 to 21:00, cloud cover stays between 40% and 60%.")
                .answer().contains("straight from the weather source"));
    }

    @Test
    void aRangeWhoseEndNamesItsOwnDateIsStillOneRange() {
        for (String answer : List.of("9月28日20:00至9月28日21:30，云量为18.7%–78.9%。",
                "2026-09-28 20:00 – 2026-09-28 21:30: cloud cover 18.7%–78.9%.",
                "From 20:00 to Sep 28, 21:30 cloud cover ranges 18.7%–78.9%.")) {
            assertEquals(answer, chatWithCloudSource(answer).answer());
        }
        assertTrue(chatWithCloudSource("9月28日20:00至9月28日21:30，云量为40%–60%。").answer().contains("straight from the weather source"));
    }

    @Test
    void doesNotAttributeALaterHoursValueToAnEarlierHour() {
        assertTrue(chatWithCloudSource("Clouds thin after 20:00; at 21:00 they are 78.9%.")
                .answer().contains("straight from the weather source"));
    }

    @Test
    void fallbackReadingsComeFromTheDarkPartOfTheRequestedNight() {
        OpenAiAssistantProvider openAi = mock(OpenAiAssistantProvider.class);
        ObservationToolsService tools = mock(ObservationToolsService.class);
        ObjectMapper mapper = new ObjectMapper();
        Location dublin = new Location(42, "Dublin", "Leinster", "Dublin City", "Ireland", 53.33306, -6.24889, "Europe/Dublin");
        Instant now = Instant.parse("2026-10-31T11:00:00Z");
        NightOutlook night = new NightOutlook(LocalDate.of(2026, 10, 31), "+00:00", Instant.parse("2026-10-31T12:00:00Z"),
                Instant.parse("2026-11-01T12:00:00Z"), OutlookLevel.INSUFFICIENT_DATA, OutlookReasonCode.RULES_NOT_VALIDATED, null);
        var points = List.of(new WeatherCloudPoint(Instant.parse("2026-10-31T13:00:00Z"), 10.0),
                new WeatherCloudPoint(Instant.parse("2026-10-31T16:00:00Z"), 20.0),
                new WeatherCloudPoint(Instant.parse("2026-10-31T20:00:00Z"), 30.0),
                new WeatherCloudPoint(Instant.parse("2026-10-31T23:00:00Z"), 40.0),
                new WeatherCloudPoint(Instant.parse("2026-11-01T03:00:00Z"), 50.0),
                new WeatherCloudPoint(Instant.parse("2026-11-01T10:00:00Z"), 60.0));
        var forecast = new WeatherForecastResponse(now, now.plusSeconds(86400), "MET Norway", 53.33, -6.25, points);
        var cloudFact = new SourceFact<>(FactFetchStatus.CURRENT, FactTimeScope.THREE_LOCAL_NIGHTS, now, null, null,
                now, now.plusSeconds(172800), "MET Norway", "https://example.test/weather", null, forecast);
        var nautical = new com.aurora.observation.dto.SolarDarkness.ThresholdWindow(
                com.aurora.observation.dto.SolarDarkness.Threshold.NAUTICAL_TWILIGHT, -12, com.aurora.observation.dto.SolarDarkness.Status.INTERVALS_FOUND,
                List.of(new com.aurora.observation.dto.SolarDarkness.TimeInterval(Instant.parse("2026-10-31T18:00:00Z"), Instant.parse("2026-11-01T06:00:00Z"))));
        var darkness = new SourceFact<>(FactFetchStatus.CURRENT, FactTimeScope.THREE_LOCAL_NIGHTS, now, null, null, null, null,
                "SPA", "https://example.test/spa", null,
                List.of(new com.aurora.observation.dto.SolarNightFact(night.localDate(), new com.aurora.observation.dto.SolarDarkness(List.of(nautical)))));
        var facts = new ObservationFactsResponse(now, new OutlookResponse(dublin, now, RuleStatus.NOT_VALIDATED, List.of(night)),
                null, cloudFact, darkness, null, FactFetchStatus.CURRENT);
        when(tools.getLocalNightFacts(42)).thenReturn(facts);
        when(openAi.model()).thenReturn("gpt-6-luna");
        when(openAi.respond(anyString(), any(ArrayNode.class), any(ArrayNode.class)))
                .thenReturn(responseWithFunctionCall(mapper, "get_local_night_facts", "{\"location_id\":42}"))
                .thenReturn(responseWithText(mapper, "At 20:00 cloud cover is 99%."));

        String answer = new AssistantService(openAi, tools, mapper)
                .chat(new AssistantChatRequest("Clouds tonight?", "en", 42L, List.of())).answer();

        assertTrue(answer.contains("Night-time cloud cover, local time"));
        assertTrue(answer.contains("2026-10-31 20:00 Z: 30%"));
        assertTrue(answer.contains("2026-10-31 23:00 Z: 40%"));
        assertTrue(answer.contains("2026-11-01 03:00 Z: 50%"));
        assertFalse(answer.contains("13:00"));
        assertFalse(answer.contains("10:00 Z"));
    }

    private AssistantChatResponse chatWithCloudSource(String answer) {
        return chatWithCloudSource(answer, false);
    }

    @Test
    void matchesCloudReadingsInQuarterHourTimezonesWithoutRoundingTheHour() {
        String answer = "At 00:45 cloud cover is 78.9%, and at 01:45 it is 18.7%.";
        assertEquals(answer, chatWithCloudSource(answer, false, "Asia/Kathmandu").answer());
        assertTrue(chatWithCloudSource("At 00:00 cloud cover is 78.9%.", false, "Asia/Kathmandu")
                .answer().contains("straight from the weather source"));
    }

    private AssistantChatResponse chatWithCloudSource(String answer, boolean emptyCloudForecast) {
        return chatWithCloudSource(answer, emptyCloudForecast, "Europe/Dublin");
    }

    private AssistantChatResponse chatWithCloudSource(String answer, boolean emptyCloudForecast, String timezone) {
        OpenAiAssistantProvider openAi = mock(OpenAiAssistantProvider.class);
        ObservationToolsService tools = mock(ObservationToolsService.class);
        ObjectMapper mapper = new ObjectMapper();
        Location dublin = new Location(42, "Dublin", "Leinster", "Dublin City", "Ireland",
                53.33306, -6.24889, timezone);
        Instant retrievedAt = Instant.parse("2026-09-28T00:00:00Z");
        NightOutlook night = new NightOutlook(LocalDate.of(2026, 9, 28), "+01:00",
                retrievedAt, retrievedAt.plusSeconds(86400), OutlookLevel.INSUFFICIENT_DATA,
                OutlookReasonCode.RULES_NOT_VALIDATED, null);
        OutlookResponse outlook = new OutlookResponse(dublin, retrievedAt, RuleStatus.NOT_VALIDATED, List.of(night));
        WeatherForecastResponse forecast = new WeatherForecastResponse(retrievedAt, retrievedAt.plusSeconds(86400),
                "MET Norway", dublin.latitude(), dublin.longitude(), emptyCloudForecast ? List.of() : List.of(
                        new WeatherCloudPoint(Instant.parse("2026-09-28T19:00:00Z"), 78.9),
                        new WeatherCloudPoint(Instant.parse("2026-09-28T20:00:00Z"), 18.7)));
        SourceFact<WeatherForecastResponse> cloudFact = new SourceFact<>(FactFetchStatus.CURRENT,
                FactTimeScope.THREE_LOCAL_NIGHTS, retrievedAt, retrievedAt, retrievedAt,
                retrievedAt, retrievedAt.plusSeconds(86400), "MET Norway", "https://example.test/weather",
                null, forecast);
        ObservationFactsResponse facts = new ObservationFactsResponse(retrievedAt, outlook, null,
                cloudFact, null, null, FactFetchStatus.CURRENT);
        when(openAi.respond(anyString(), any(ArrayNode.class), any(ArrayNode.class)))
                .thenReturn(responseWithFunctionCall(mapper, "get_local_night_facts", "{\"location_id\":42}"))
                .thenReturn(responseWithText(mapper, answer));
        when(openAi.model()).thenReturn("gpt-6-luna");
        when(tools.getLocalNightFacts(42)).thenReturn(facts);

        return new AssistantService(openAi, tools, mapper).chat(
                new AssistantChatRequest("What is the cloud cover tonight?", "en", 42L, List.of()));
    }

    @Test
    void tellsAssistantNotToInventLocalAuroraRecurrenceIntervals() {
        OpenAiAssistantProvider openAi = mock(OpenAiAssistantProvider.class);
        ObjectMapper mapper = new ObjectMapper();
        when(openAi.respond(anyString(), any(ArrayNode.class), any(ArrayNode.class)))
                .thenReturn(responseWithText(mapper,
                        "There is no validated local dataset from which to give a reliable interval."));
        when(openAi.model()).thenReturn("gpt-6-luna");
        org.mockito.ArgumentCaptor<String> instructions = org.mockito.ArgumentCaptor.forClass(String.class);

        AssistantChatResponse result = new AssistantService(openAi, mock(ObservationToolsService.class), mapper)
                .chat(new AssistantChatRequest(
                        "How often can people see aurora around Dublin or Cork?", "en", null, List.of()));

        assertTrue(result.answer().contains("no validated local dataset"));
        verify(openAi).respond(instructions.capture(), any(ArrayNode.class), any(ArrayNode.class));
        assertTrue(instructions.getValue().contains("cannot give a reliable interval"));
        assertTrue(instructions.getValue().contains("Never estimate that"));
        assertTrue(instructions.getValue().contains("frequency from latitude, Kp"));
        assertTrue(instructions.getValue().contains("use only the exact"));
        assertTrue(instructions.getValue().contains("Never guess a date or use the server's date"));
        assertTrue(instructions.getValue().contains("UTC offset"));
        assertTrue(instructions.getValue().contains("Mention unavailable or"));
        assertTrue(instructions.getValue().contains("conflicting percentages to"));
    }

    @Test
    void resolvesExactFullLocationLabelFromAmbiguousResults() {
        OpenAiAssistantProvider openAi = mock(OpenAiAssistantProvider.class);
        ObservationToolsService tools = mock(ObservationToolsService.class);
        ObjectMapper mapper = new ObjectMapper();
        AssistantService service = new AssistantService(openAi, tools, mapper);
        List<Location> candidates = List.of(
                new Location(2964574, "Dublin", "Leinster", "Dublin City", "Ireland", 53.33306, -6.24889, "Europe/Dublin"),
                new Location(1, "Dublin", "Georgia", "Laurens", "United States", 32.5, -82.9, "America/New_York"),
                new Location(2, "Dublin", "California", "Alameda", "United States", 37.7, -121.9, "America/Los_Angeles"),
                new Location(3, "Dublin", "Ohio", "Franklin", "United States", 40.1, -83.1, "America/New_York"),
                new Location(4, "Dublin", "Texas", "Erath", "United States", 32.1, -98.3, "America/Chicago"),
                new Location(5, "Dublin", "Virginia", "Pulaski", "United States", 37.1, -80.7, "America/New_York"),
                new Location(6, "Dublin", "Pennsylvania", "Bucks", "United States", 40.3, -75.1, "America/New_York"),
                new Location(7, "Dublin", "New Hampshire", "Cheshire County", "United States", 42.9, -72.1, "America/New_York"),
                new Location(8, "Resaca", "Georgia", "Gordon", "United States", 34.5, -84.9, "America/New_York"),
                new Location(9, "Dublin", "Indiana", "Wayne", "United States", 39.8, -84.9, "America/Indiana/Indianapolis"));
        ObjectNode factsResponse = mapper.createObjectNode();
        ArrayNode factsOutput = mapper.createArrayNode();
        factsOutput.add(functionCall(mapper, "get_local_night_facts", "{\"location_id\":2964574}"));
        factsResponse.set("output", factsOutput);
        ObjectNode answerResponse = mapper.createObjectNode();
        ArrayNode answerOutput = mapper.createArrayNode();
        ObjectNode answer = mapper.createObjectNode();
        answer.put("type", "message");
        ArrayNode content = mapper.createArrayNode();
        ObjectNode text = mapper.createObjectNode();
        text.put("type", "output_text");
        text.put("text", "Cloud data for Dublin, Ireland.");
        content.add(text);
        answer.set("content", content);
        answerOutput.add(answer);
        answerResponse.set("output", answerOutput);
        when(openAi.respond(anyString(), any(ArrayNode.class), any(ArrayNode.class)))
                .thenReturn(factsResponse, answerResponse);
        when(openAi.model()).thenReturn("gpt-6-luna");

        AssistantChatResponse response = service.chat(new AssistantChatRequest(
                "Dublin, Leinster, Dublin City, Ireland", "en", null,
                List.of(new com.aurora.observation.dto.AssistantMessage("assistant", "Which Dublin?", candidates))));

        assertEquals("Cloud data for Dublin, Ireland.", response.answer());
        assertTrue(response.locationCandidates().isEmpty());
        verify(tools).getLocalNightFacts(2964574);
    }

    @Test
    void resolvesChineseCountryAndPlaceReplyFromPreviousCandidateList() {
        OpenAiAssistantProvider openAi = mock(OpenAiAssistantProvider.class);
        ObservationToolsService tools = mock(ObservationToolsService.class);
        ObjectMapper mapper = new ObjectMapper();
        AssistantService service = new AssistantService(openAi, tools, mapper);
        Location ireland = new Location(2964574, "Dublin", "Leinster", "County Dublin", "Ireland",
                53.33306, -6.24889, "Europe/Dublin");
        Location georgia = new Location(4192510, "Dublin", "Georgia", "Laurens County", "United States",
                32.54044, -82.90375, "America/New_York");

        ObjectNode factsResponse = mapper.createObjectNode();
        ArrayNode factsOutput = mapper.createArrayNode();
        factsOutput.add(functionCall(mapper, "get_local_night_facts", "{\"location_id\":2964574}"));
        factsResponse.set("output", factsOutput);
        ObjectNode answerResponse = mapper.createObjectNode();
        ArrayNode answerOutput = mapper.createArrayNode();
        ObjectNode answer = mapper.createObjectNode();
        answer.put("type", "message");
        ArrayNode content = mapper.createArrayNode();
        ObjectNode text = mapper.createObjectNode();
        text.put("type", "output_text");
        text.put("text", "Here is the cloud forecast for Dublin, Ireland.");
        content.add(text);
        answer.set("content", content);
        answerOutput.add(answer);
        answerResponse.set("output", answerOutput);
        when(openAi.respond(anyString(), any(ArrayNode.class), any(ArrayNode.class)))
                .thenReturn(factsResponse, answerResponse);
        when(openAi.model()).thenReturn("gpt-6-luna");
        when(tools.getLocalNightFacts(2964574)).thenReturn(null);

        AssistantChatResponse response = service.chat(new AssistantChatRequest("爱尔兰都柏林市", "zh", null, List.of(
                new com.aurora.observation.dto.AssistantMessage("user", "都柏林目前有哪些云量数据？"),
                new com.aurora.observation.dto.AssistantMessage("assistant", "Which Dublin?", List.of(ireland, georgia)))));

        assertEquals("Here is the cloud forecast for Dublin, Ireland.", response.answer());
        assertTrue(response.locationCandidates().isEmpty());
        verify(tools).getLocalNightFacts(2964574);
        verify(tools, never()).getLocalNightFacts(4192510);
        verify(openAi, times(2)).respond(anyString(), any(ArrayNode.class), any(ArrayNode.class));
    }

    @Test
    void resolvesDublinCityFromSeveralIrishSubareaCandidatesInOneReply() {
        OpenAiAssistantProvider openAi = mock(OpenAiAssistantProvider.class);
        ObservationToolsService tools = mock(ObservationToolsService.class);
        ObjectMapper mapper = new ObjectMapper();
        when(openAi.respond(anyString(), any(ArrayNode.class), any(ArrayNode.class)))
                .thenReturn(responseWithFunctionCall(mapper, "get_local_night_facts",
                        "{\"location_id\":2964574}"))
                .thenReturn(responseWithText(mapper, "Here are the cloud facts for Dublin City."));
        when(openAi.model()).thenReturn("gpt-6-luna");
        when(tools.getLocalNightFacts(2964574)).thenReturn(null);

        List<Location> candidates = List.of(
                new Location(2964574, "Dublin", "Leinster", "Dublin City", "Ireland",
                        53.33306, -6.24889, "Europe/Dublin"),
                new Location(7001, "Dublin South", "Leinster", "South Dublin", "Ireland",
                        53.29, -6.36, "Europe/Dublin"),
                new Location(7002, "Dublin Airport", "Leinster", "Fingal", "Ireland",
                        53.42, -6.27, "Europe/Dublin"),
                new Location(7003, "Dublin Pike", "Munster", "County Cork", "Ireland",
                        51.93, -8.53, "Europe/Dublin"));

        AssistantChatResponse response = new AssistantService(openAi, tools, mapper).chat(
                new AssistantChatRequest("都柏林市", "zh", null, List.of(
                        new com.aurora.observation.dto.AssistantMessage("user",
                                "都柏林目前有哪些云量数据？"),
                        new com.aurora.observation.dto.AssistantMessage("assistant",
                                "请选择都柏林的具体地点。", candidates))));

        assertEquals("Here are the cloud facts for Dublin City.", response.answer());
        assertTrue(response.locationCandidates().isEmpty());
        verify(tools).getLocalNightFacts(2964574);
        verify(tools, never()).getLocalNightFacts(7001);
        verify(tools, never()).getLocalNightFacts(7002);
        verify(tools, never()).getLocalNightFacts(7003);
        verify(openAi, times(2)).respond(anyString(), any(ArrayNode.class), any(ArrayNode.class));
    }

    @Test
    void unresolvedFreeTextReplyReachesModelAndKeepsEarlierChoicesOffered() {
        OpenAiAssistantProvider openAi = mock(OpenAiAssistantProvider.class);
        ObjectMapper mapper = new ObjectMapper();
        org.mockito.ArgumentCaptor<ArrayNode> inputs = org.mockito.ArgumentCaptor.forClass(ArrayNode.class);
        when(openAi.model()).thenReturn("gpt-6-luna");
        when(openAi.respond(anyString(), any(ArrayNode.class), any(ArrayNode.class)))
                .thenReturn(responseWithText(mapper, "Which Dublin should I use?"));
        AssistantService service = new AssistantService(openAi, mock(ObservationToolsService.class), mapper);
        List<Location> candidates = List.of(
                new Location(2964574, "Dublin", "Leinster", "County Dublin", "Ireland", 53.33306, -6.24889, "Europe/Dublin"),
                new Location(4192510, "Dublin", "Georgia", "Laurens County", "United States", 32.54044, -82.90375, "America/New_York"));

        AssistantChatResponse response = service.chat(new AssistantChatRequest("确认", "zh", null,
                List.of(new com.aurora.observation.dto.AssistantMessage("assistant", "Which Dublin?", candidates))));

        assertEquals("Which Dublin should I use?", response.answer());
        assertEquals(2, response.locationCandidates().size());
        verify(openAi).respond(anyString(), inputs.capture(), any(ArrayNode.class));
        assertTrue(inputs.getValue().toString().contains("Earlier place choices are still unselected"));
    }

    @Test
    void newPlaceQuestionLeavesEarlierCandidatePrompt() {
        OpenAiAssistantProvider openAi = mock(OpenAiAssistantProvider.class);
        ObservationToolsService tools = mock(ObservationToolsService.class);
        ObjectMapper mapper = new ObjectMapper();
        Location tromso = new Location(3133880, "Tromsø", "Troms", "Tromsø", "Norway", 69.6496, 18.957, "Europe/Oslo");
        when(openAi.model()).thenReturn("gpt-6-luna");
        when(tools.searchPlaces("Tromsø")).thenReturn(List.of(tromso));
        when(openAi.respond(anyString(), any(ArrayNode.class), any(ArrayNode.class)))
                .thenReturn(responseWithFunctionCall(mapper, "search_places", "{\"query\":\"Tromsø\"}"))
                .thenReturn(responseWithText(mapper, "Tromsø is selected."));
        List<Location> candidates = List.of(
                new Location(2964574, "Dublin", "Leinster", "County Dublin", "Ireland", 53.33306, -6.24889, "Europe/Dublin"),
                new Location(4192510, "Dublin", "Georgia", "Laurens County", "United States", 32.54044, -82.90375, "America/New_York"));

        AssistantChatResponse response = new AssistantService(openAi, tools, mapper).chat(new AssistantChatRequest(
                "Never mind, what about Tromsø?", "en", null,
                List.of(new AssistantMessage("assistant", "Which Dublin?", candidates))));

        assertEquals("Tromsø is selected.", response.answer());
        assertTrue(response.locationCandidates().isEmpty());
        assertEquals(3133880L, response.selectedLocationId());
    }

    private static final Location REYKJAVIK = new Location(3413829, "Reykjavik", "Capital Region", "Reykjavíkurborg", "Iceland", 64.14, -21.9, "Atlantic/Reykjavik");
    private static final Location REYKJAVIK_AIRPORT = new Location(6295712, "Reykjavik Airport", "Capital Region", "Reykjavíkurborg", "Iceland", 64.13, -21.94, "Atlantic/Reykjavik");

    @Test
    void aCityIsNotAmbiguousBecauseItsAirportAlsoMatches() {
        var both = List.of(REYKJAVIK, REYKJAVIK_AIRPORT);
        for (String query : List.of("Reykjavik", "reykjavík", "Reykjavik, Iceland")) {
            assertEquals(REYKJAVIK, LocationService.onlyExactMatch(query, both).orElseThrow(), query);
        }
        assertTrue(LocationService.onlyExactMatch("Reykjavik weather", both).isEmpty());
        Location ireland = new Location(1, "Dublin", "Leinster", "Dublin City", "Ireland", 53, -6, "Europe/Dublin");
        Location usa = new Location(2, "Dublin", "Ohio", "Franklin", "United States", 40, -83, "America/New_York");
        assertTrue(LocationService.onlyExactMatch("Dublin", List.of(ireland, usa)).isEmpty());
        assertEquals(ireland, LocationService.onlyExactMatch("Dublin Ireland", List.of(ireland, usa)).orElseThrow());

        var openAi = mock(OpenAiAssistantProvider.class);
        var tools = mock(ObservationToolsService.class);
        var mapper = new ObjectMapper();
        when(tools.searchPlaces("Reykjavik")).thenReturn(both);
        when(openAi.respond(anyString(), any(ArrayNode.class), any(ArrayNode.class)))
                .thenReturn(responseWithFunctionCall(mapper, "search_places", "{\"query\":\"Reykjavik\"}"))
                .thenReturn(responseWithFunctionCall(mapper, "get_local_night_facts", "{\"location_id\":3413829}"))
                .thenReturn(responseWithText(mapper, "Clouds vary tonight."));
        var response = new AssistantService(openAi, tools, mapper)
                .chat(new AssistantChatRequest("雷克雅未克今晚呢？", "zh", null, List.of()));
        assertTrue(response.locationCandidates().isEmpty());
        verify(tools).getLocalNightFacts(3413829);
    }

    @Test
    void aChinesePageOffersChineseChoicesAndAcceptsAChineseReply() {
        Location illinois = new Location(4250542, "Springfield", "Illinois", "Sangamon", "United States", 39.8, -89.6, "America/Chicago");
        Location ohio = new Location(4525353, "Springfield", "Ohio", "Clark", "United States", 39.9, -83.8, "America/New_York");
        Location illinoisZh = new Location(4250542, "斯普林菲尔德", "伊利诺伊州", "桑加蒙縣", "美国", 39.8, -89.6, "America/Chicago");
        Location ohioZh = new Location(4525353, "斯普林菲尔德", "俄亥俄州", "克拉克縣", "美国", 39.9, -83.8, "America/New_York");
        var openAi = mock(OpenAiAssistantProvider.class);
        var tools = mock(ObservationToolsService.class);
        var mapper = new ObjectMapper();
        when(tools.searchPlaces("Springfield")).thenReturn(List.of(illinois, ohio));
        when(tools.searchPlaces("Springfield", "zh")).thenReturn(List.of(illinoisZh, ohioZh));
        when(openAi.respond(anyString(), any(ArrayNode.class), any(ArrayNode.class)))
                .thenReturn(responseWithFunctionCall(mapper, "search_places", "{\"query\":\"Springfield\"}"))
                .thenReturn(responseWithText(mapper, "你指哪一个？"));
        var service = new AssistantService(openAi, tools, mapper);
        var response = service.chat(new AssistantChatRequest("斯普林菲尔德今晚云多吗？", "zh", null, List.of()));
        assertEquals(List.of(illinoisZh, ohioZh), response.locationCandidates());

        var offered = List.of(new AssistantMessage("user", "斯普林菲尔德今晚云多吗？"),
                new AssistantMessage("assistant", "你指哪一个？", response.locationCandidates()));
        for (String reply : List.of("伊利诺伊州", "伊利诺伊的那个", "美国伊利诺伊州斯普林菲尔德")) {
            assertEquals(4250542L, selectedAfter(reply, offered), reply);
        }
        // A new question that only shares the country is not a choice.
        assertEquals(null, selectedAfter("美国芝加哥今晚呢？", offered));
    }

    private Long selectedAfter(String reply, List<AssistantMessage> history) {
        var openAi = mock(OpenAiAssistantProvider.class);
        var mapper = new ObjectMapper();
        when(openAi.respond(anyString(), any(ArrayNode.class), any(ArrayNode.class))).thenReturn(responseWithText(mapper, "好的。"));
        return new AssistantService(openAi, mock(ObservationToolsService.class), mapper)
                .chat(new AssistantChatRequest(reply, "zh", null, history)).selectedLocationId();
    }

    @Test
    void instructionsKeepTheAssistantOnTopicAndCountEstimatedKpAsUpcoming() {
        var openAi = mock(OpenAiAssistantProvider.class);
        var mapper = new ObjectMapper();
        var instructions = org.mockito.ArgumentCaptor.forClass(String.class);
        when(openAi.respond(instructions.capture(), any(ArrayNode.class), any(ArrayNode.class)))
                .thenReturn(responseWithText(mapper, "I can help with aurora forecasts."));
        new AssistantService(openAi, mock(ObservationToolsService.class), mapper)
                .chat(new AssistantChatRequest("Write a poem about cats", "en", null, List.of()));
        assertTrue(instructions.getValue().contains("Help only with aurora"));
        assertTrue(instructions.getValue().contains("use highestUpcoming"));
    }

    @Test
    void doesNotReuseCandidatesFromBeforeTheMostRecentUserReply() {
        OpenAiAssistantProvider openAi = mock(OpenAiAssistantProvider.class);
        ObjectMapper mapper = new ObjectMapper();
        ObjectNode response = mapper.createObjectNode();
        ArrayNode output = mapper.createArrayNode();
        ObjectNode answer = mapper.createObjectNode();
        answer.put("type", "message");
        ArrayNode content = mapper.createArrayNode();
        ObjectNode text = mapper.createObjectNode();
        text.put("type", "output_text");
        text.put("text", "Hello.");
        content.add(text);
        answer.set("content", content);
        output.add(answer);
        response.set("output", output);
        when(openAi.respond(anyString(), any(ArrayNode.class), any(ArrayNode.class))).thenReturn(response);
        when(openAi.model()).thenReturn("gpt-6-luna");

        List<Location> oldCandidates = List.of(
                new Location(2964574, "Dublin", "Leinster", "Dublin City", "Ireland",
                        53.33306, -6.24889, "Europe/Dublin"),
                new Location(4192510, "Dublin", "Georgia", "Laurens", "United States",
                        32.54044, -82.90375, "America/New_York"));
        AssistantChatResponse result = new AssistantService(openAi, mock(ObservationToolsService.class), mapper)
                .chat(new AssistantChatRequest("Hello", "en", null, List.of(
                        new com.aurora.observation.dto.AssistantMessage("assistant", "Which Dublin?", oldCandidates),
                        new com.aurora.observation.dto.AssistantMessage("user", "Ireland", null),
                        new com.aurora.observation.dto.AssistantMessage("assistant", "Here are the facts.", null))));

        assertEquals("Hello.", result.answer());
        assertTrue(result.locationCandidates().isEmpty());
    }

    @Test
    void executesReadOnlyToolCallBeforeReturningAnswer() {
        OpenAiAssistantProvider openAi = mock(OpenAiAssistantProvider.class);
        ObservationToolsService tools = mock(ObservationToolsService.class);
        ObjectMapper mapper = new ObjectMapper();
        AssistantService service = new AssistantService(openAi, tools, mapper);

        ObjectNode firstResponse = mapper.createObjectNode();
        ArrayNode firstOutput = mapper.createArrayNode();
        ObjectNode call = mapper.createObjectNode();
        call.put("type", "function_call");
        call.put("call_id", "call-1");
        call.put("name", "search_places");
        call.put("arguments", "{\"query\":\"Dublin\"}");
        firstOutput.add(call);
        firstResponse.set("output", firstOutput);

        ObjectNode secondResponse = mapper.createObjectNode();
        ArrayNode secondOutput = mapper.createArrayNode();
        secondOutput.add(functionCall(mapper, "get_local_night_facts", "{\"location_id\":2964574}"));
        secondResponse.set("output", secondOutput);

        ObjectNode thirdResponse = mapper.createObjectNode();
        ArrayNode thirdOutput = mapper.createArrayNode();
        ObjectNode message = mapper.createObjectNode();
        message.put("type", "message");
        ArrayNode content = mapper.createArrayNode();
        ObjectNode text = mapper.createObjectNode();
        text.put("type", "output_text");
        text.put("text", "I found the unique Dublin match in Ireland.");
        content.add(text);
        message.set("content", content);
        thirdOutput.add(message);
        thirdResponse.set("output", thirdOutput);

        when(openAi.respond(anyString(), any(ArrayNode.class), any(ArrayNode.class)))
                .thenReturn(firstResponse, secondResponse, thirdResponse);
        when(openAi.model()).thenReturn("gpt-6-luna");
        when(tools.searchPlaces("Dublin")).thenReturn(List.of(
                new Location(2964574, "Dublin", "Leinster", "County Dublin", "Ireland",
                        53.33306, -6.24889, "Europe/Dublin")));

        AssistantChatResponse response = service.chat(new AssistantChatRequest(
                "How is Dublin tonight?", "en", null, List.of()));

        assertEquals("I found the unique Dublin match in Ireland.", response.answer());
        assertEquals("gpt-6-luna", response.model());
        verify(tools).searchPlaces("Dublin");
        verify(tools).getLocalNightFacts(2964574);
    }

    @Test
    void replacesSelfCorrectedConflictingCloudValuesWithSafeGuidance() {
        OpenAiAssistantProvider openAi = mock(OpenAiAssistantProvider.class);
        ObservationToolsService tools = mock(ObservationToolsService.class);
        ObjectMapper mapper = new ObjectMapper();
        when(openAi.respond(anyString(), any(ArrayNode.class), any(ArrayNode.class)))
                .thenReturn(responseWithFunctionCall(mapper, "get_local_night_facts",
                                "{\"location_id\":2964574}"))
                .thenReturn(responseWithText(mapper,
                        "10:00 云量为 21.1%。更正：10:00 云量为 25.8%。"));
        when(openAi.model()).thenReturn("gpt-6-luna");

        AssistantChatResponse result = new AssistantService(openAi, tools, mapper).chat(
                new AssistantChatRequest("Dublin 今晚云量如何？", "zh", 2964574L, List.of()));

        assertEquals("这条回答里的逐小时云量前后矛盾。请查看页面上的当地云量预报图。",
                result.answer());
        verify(tools).getLocalNightFacts(2964574);
    }

    @Test
    void keepsCloudAnswerWhenCorrectionRepeatsTheSameHourlyValue() {
        String answer = "20:00 云量为 78.9%。更正：20:00 云量为 78.9%。";
        AssistantChatResponse result = chatWithCloudSource(answer);

        assertEquals(answer, result.answer());
    }

    @Test
    void refusesLocalFactsUntilAmbiguousPlaceIsResolved() {
        OpenAiAssistantProvider openAi = mock(OpenAiAssistantProvider.class);
        ObservationToolsService tools = mock(ObservationToolsService.class);
        ObjectMapper mapper = new ObjectMapper();
        AssistantService service = new AssistantService(openAi, tools, mapper);

        ObjectNode searchResponse = mapper.createObjectNode();
        ArrayNode searchOutput = mapper.createArrayNode();
        searchOutput.add(functionCall(mapper, "search_places", "{\"query\":\"Dublin\"}"));
        searchResponse.set("output", searchOutput);

        ObjectNode factsResponse = mapper.createObjectNode();
        ArrayNode factsOutput = mapper.createArrayNode();
        factsOutput.add(functionCall(mapper, "get_local_night_facts", "{\"location_id\":2964574}"));
        factsResponse.set("output", factsOutput);

        ObjectNode answerResponse = mapper.createObjectNode();
        ArrayNode answerOutput = mapper.createArrayNode();
        ObjectNode answer = mapper.createObjectNode();
        answer.put("type", "message");
        ArrayNode content = mapper.createArrayNode();
        ObjectNode text = mapper.createObjectNode();
        text.put("type", "output_text");
        text.put("text", "Which Dublin do you mean, Ireland or Georgia?");
        content.add(text);
        answer.set("content", content);
        answerOutput.add(answer);
        answerResponse.set("output", answerOutput);

        org.mockito.ArgumentCaptor<ArrayNode> requestInputs = org.mockito.ArgumentCaptor.forClass(ArrayNode.class);
        when(openAi.respond(anyString(), any(ArrayNode.class), any(ArrayNode.class)))
                .thenReturn(searchResponse, factsResponse, answerResponse);
        when(openAi.model()).thenReturn("gpt-6-luna");
        when(tools.searchPlaces("Dublin")).thenReturn(List.of(
                new Location(2964574, "Dublin", "Leinster", "County Dublin", "Ireland",
                        53.33306, -6.24889, "Europe/Dublin"),
                new Location(4192510, "Dublin", "Georgia", "Laurens County", "United States",
                        32.54044, -82.90375, "America/New_York")));

        AssistantChatResponse response = service.chat(new AssistantChatRequest(
                "How is Dublin tonight?", "en", null, List.of()));

        assertEquals("Which Dublin do you mean, Ireland or Georgia?", response.answer());
        assertEquals(2, response.locationCandidates().size());
        verify(tools).searchPlaces("Dublin");
        verify(tools, never()).getLocalNightFacts(2964574);
        verify(openAi, times(3)).respond(anyString(), requestInputs.capture(), any(ArrayNode.class));
        String guardedInput = requestInputs.getAllValues().get(2).toString();
        assertTrue(guardedInput.contains("location_selection_required"));
        assertTrue(guardedInput.contains("Ireland"));
        assertTrue(guardedInput.contains("Georgia"));
    }

    private ObjectNode functionCall(ObjectMapper mapper, String name, String arguments) {
        ObjectNode call = mapper.createObjectNode();
        call.put("type", "function_call");
        call.put("call_id", "call-" + name);
        call.put("name", name);
        call.put("arguments", arguments);
        return call;
    }

    @Test
    void rejectsResponseWithoutOutputItems() {
        OpenAiAssistantProvider openAi = mock(OpenAiAssistantProvider.class);
        ObjectMapper mapper = new ObjectMapper();
        when(openAi.respond(anyString(), any(ArrayNode.class), any(ArrayNode.class)))
                .thenReturn(mapper.createObjectNode());
        AssistantService service = new AssistantService(openAi, mock(ObservationToolsService.class), mapper);

        AssistantUnavailableException error = org.junit.jupiter.api.Assertions.assertThrows(
                AssistantUnavailableException.class,
                () -> service.chat(new AssistantChatRequest("Hello", "en", null, List.of())));

        assertTrue(error.getMessage().contains("invalid response"));
    }

    @Test
    void stopsAfterFiveModelToolRoundsToBoundAssistantCost() {
        OpenAiAssistantProvider openAi = mock(OpenAiAssistantProvider.class);
        ObservationToolsService tools = mock(ObservationToolsService.class);
        ObjectMapper mapper = new ObjectMapper();
        ObjectNode response = mapper.createObjectNode();
        ArrayNode output = mapper.createArrayNode();
        output.add(functionCall(mapper, "get_global_kp_forecast", "{}"));
        response.set("output", output);
        when(openAi.respond(anyString(), any(ArrayNode.class), any(ArrayNode.class)))
                .thenReturn(response);
        when(openAi.respondWithoutTools(anyString(), any(ArrayNode.class), any(ArrayNode.class)))
                .thenReturn(response);

        AssistantUnavailableException error = org.junit.jupiter.api.Assertions.assertThrows(
                AssistantUnavailableException.class,
                () -> new AssistantService(openAi, tools, mapper)
                        .chat(new AssistantChatRequest("What is the current global activity?", "en", null, List.of())));

        assertTrue(error.getMessage().contains("too many tool steps"));
        verify(openAi, times(4)).respond(anyString(), any(ArrayNode.class), any(ArrayNode.class));
        verify(openAi).respondWithoutTools(anyString(), any(ArrayNode.class), any(ArrayNode.class));
        verify(tools, times(5)).getGlobalKpForecast();
    }

    @Test
    void givesModelSafeUnavailableStatusWhenLocalFactsToolFails() {
        OpenAiAssistantProvider openAi = mock(OpenAiAssistantProvider.class);
        ObservationToolsService tools = mock(ObservationToolsService.class);
        ObjectMapper mapper = new ObjectMapper();
        when(openAi.respond(anyString(), any(ArrayNode.class), any(ArrayNode.class)))
                .thenReturn(responseWithFunctionCall(mapper, "get_local_night_facts", "{\"location_id\":42}"))
                .thenReturn(responseWithText(mapper, "Cloud data is currently unavailable."));
        when(openAi.model()).thenReturn("gpt-6-luna");
        when(tools.getLocalNightFacts(42)).thenThrow(new IllegalStateException("secret upstream URL and token"));
        org.mockito.ArgumentCaptor<ArrayNode> requestInputs = org.mockito.ArgumentCaptor.forClass(ArrayNode.class);

        AssistantChatResponse result = new AssistantService(openAi, tools, mapper).chat(
                new AssistantChatRequest("What are the clouds like?", "en", 42L, List.of()));

        assertEquals("Cloud data is currently unavailable.", result.answer());
        verify(openAi, times(2)).respond(anyString(), requestInputs.capture(), any(ArrayNode.class));
        String secondRequest = requestInputs.getAllValues().get(1).toString();
        assertTrue(secondRequest.contains("unavailable"));
        assertTrue(secondRequest.contains("currently unavailable"));
        assertFalse(secondRequest.contains("secret upstream URL"));
    }

    @Test
    void rejectsModelSuppliedLocationIdThatDiffersFromApplicationSelection() {
        OpenAiAssistantProvider openAi = mock(OpenAiAssistantProvider.class);
        ObservationToolsService tools = mock(ObservationToolsService.class);
        ObjectMapper mapper = new ObjectMapper();
        org.mockito.ArgumentCaptor<ArrayNode> requestInputs = org.mockito.ArgumentCaptor.forClass(ArrayNode.class);
        when(openAi.respond(anyString(), any(ArrayNode.class), any(ArrayNode.class)))
                .thenReturn(responseWithFunctionCall(mapper, "get_local_night_facts", "{\"location_id\":99}"))
                .thenReturn(responseWithText(mapper, "Please use the selected place."));
        when(openAi.model()).thenReturn("gpt-6-luna");

        AssistantChatResponse result = new AssistantService(openAi, tools, mapper).chat(
                new AssistantChatRequest("What are the local conditions?", "en", 42L, List.of()));

        assertEquals("Please use the selected place.", result.answer());
        verify(tools, never()).getLocalNightFacts(99);
        verify(tools, never()).getLocalNightFacts(42);
        verify(openAi, times(2)).respond(anyString(), requestInputs.capture(), any(ArrayNode.class));
        String followUpInput = requestInputs.getAllValues().get(1).toString();
        assertTrue(followUpInput.contains("location_selection_required"));
        assertFalse(followUpInput.contains("\"location_id\":99"));
    }

    @Test
    void passesLocalTimeAndSourceFreshnessFieldsToModelWithoutRecomputingThem() {
        OpenAiAssistantProvider openAi = mock(OpenAiAssistantProvider.class);
        ObservationToolsService tools = mock(ObservationToolsService.class);
        ObjectMapper mapper = new ObjectMapper();
        Instant retrievedAt = Instant.parse("2026-09-28T00:15:00Z");
        LocalDate localDate = LocalDate.of(2026, 9, 28);
        Location dublin = new Location(42, "Dublin", "Leinster", "Dublin City", "Ireland",
                53.33306, -6.24889, "Europe/Dublin");
        NightOutlook night = new NightOutlook(localDate, "+01:00", retrievedAt,
                retrievedAt.plusSeconds(86400), OutlookLevel.INSUFFICIENT_DATA,
                OutlookReasonCode.RULES_NOT_VALIDATED, null);
        OutlookResponse outlook = new OutlookResponse(dublin, retrievedAt, RuleStatus.NOT_VALIDATED,
                List.of(night));
        SourceFact<LocalAuroraActivityResponse> aurora = new SourceFact<>(FactFetchStatus.EXPIRED,
                FactTimeScope.SHORT_RANGE, retrievedAt, retrievedAt.minusSeconds(7200), retrievedAt,
                retrievedAt.minusSeconds(3600), retrievedAt.plusSeconds(3600), "NOAA", "https://example.test/aurora",
                ProviderFailure.UPSTREAM_ERROR, null);
        SourceFact<WeatherForecastResponse> clouds = new SourceFact<>(FactFetchStatus.PARTIAL,
                FactTimeScope.THREE_LOCAL_NIGHTS, retrievedAt, null, null, retrievedAt,
                retrievedAt.plusSeconds(86400), "MET Norway", "https://example.test/weather", null, null);
        ObservationFactsResponse localFacts = new ObservationFactsResponse(retrievedAt, outlook, aurora,
                clouds, null, new ForecastCoverage(ForecastCoverage.Status.NO_OVERLAP,
                FactTimeScope.SHORT_RANGE, FactTimeScope.THREE_LOCAL_NIGHTS, null, null, 0),
                FactFetchStatus.PARTIAL);
        when(openAi.respond(anyString(), any(ArrayNode.class), any(ArrayNode.class)))
                .thenReturn(responseWithFunctionCall(mapper, "get_local_night_facts", "{\"location_id\":42}"))
                .thenReturn(responseWithText(mapper, "The local outlook is incomplete and one source is expired."));
        when(openAi.model()).thenReturn("gpt-6-luna");
        when(tools.getLocalNightFacts(42)).thenReturn(localFacts);
        org.mockito.ArgumentCaptor<ArrayNode> requestInputs = org.mockito.ArgumentCaptor.forClass(ArrayNode.class);

        AssistantChatResponse response = new AssistantService(openAi, tools, mapper).chat(
                new AssistantChatRequest("What is the outlook tonight?", "en", 42L, List.of()));

        assertTrue(response.answer().contains("incomplete"));
        verify(openAi, times(2)).respond(anyString(), requestInputs.capture(), any(ArrayNode.class));
        String factsSentToModel = requestInputs.getAllValues().get(1).toString();
        assertTrue(factsSentToModel.contains("Europe/Dublin"));
        assertTrue(factsSentToModel.contains("2026-09-28"));
        assertTrue(factsSentToModel.contains("+01:00"));
        assertTrue(factsSentToModel.contains("EXPIRED"));
        assertTrue(factsSentToModel.contains("PARTIAL"));
        assertTrue(factsSentToModel.contains("NO_OVERLAP"));
        assertTrue(factsSentToModel.contains("NOAA"));
        assertTrue(factsSentToModel.contains("MET Norway"));
    }

    @Test
    void returnsSupportedLocalDatesToModelWhenRequestedNightIsOutOfRange() {
        OpenAiAssistantProvider openAi = mock(OpenAiAssistantProvider.class);
        ObservationToolsService tools = mock(ObservationToolsService.class);
        ObjectMapper mapper = new ObjectMapper();
        LocalDate requested = LocalDate.of(2026, 9, 27);
        List<LocalDate> available = List.of(requested.plusDays(1), requested.plusDays(2));
        when(openAi.respond(anyString(), any(ArrayNode.class), any(ArrayNode.class)))
                .thenReturn(responseWithFunctionCall(mapper, "get_local_night_facts", "{\"location_id\":42}"))
                .thenReturn(responseWithFunctionCall(mapper, "get_night_outlook",
                        "{\"location_id\":42,\"local_date\":\"2026-09-27\"}"))
                .thenReturn(responseWithText(mapper, "That date is outside the available local forecast."));
        when(openAi.model()).thenReturn("gpt-6-luna");
        when(tools.getLocalNightFacts(42)).thenReturn(factsForDates(available));
        org.mockito.ArgumentCaptor<ArrayNode> requestInputs = org.mockito.ArgumentCaptor.forClass(ArrayNode.class);

        AssistantChatResponse result = new AssistantService(openAi, tools, mapper).chat(
                new AssistantChatRequest("What about tonight?", "en", 42L, List.of()));

        assertEquals("That date is outside the available local forecast.", result.answer());
        verify(openAi, times(3)).respond(anyString(), requestInputs.capture(), any(ArrayNode.class));
        String secondRequest = requestInputs.getAllValues().get(1).toString();
        String thirdRequest = requestInputs.getAllValues().get(2).toString();
        assertTrue(secondRequest.contains("2026-09-28"));
        assertTrue(secondRequest.contains("2026-09-29"));
        assertTrue(thirdRequest.contains("2026-09-28"));
        assertTrue(thirdRequest.contains("2026-09-29"));
        verify(tools, never()).getNightOutlook(42, requested);
    }

    @Test
    void requiresLocalFactsBeforeAcceptingAModelSuppliedNightDate() {
        OpenAiAssistantProvider openAi = mock(OpenAiAssistantProvider.class);
        ObservationToolsService tools = mock(ObservationToolsService.class);
        ObjectMapper mapper = new ObjectMapper();
        when(openAi.respond(anyString(), any(ArrayNode.class), any(ArrayNode.class)))
                .thenReturn(responseWithFunctionCall(mapper, "get_night_outlook",
                        "{\"location_id\":42,\"local_date\":\"2026-09-28\"}"))
                .thenReturn(responseWithText(mapper, "I need to check the supported local dates first."));
        when(openAi.model()).thenReturn("gpt-6-luna");
        org.mockito.ArgumentCaptor<ArrayNode> requestInputs = org.mockito.ArgumentCaptor.forClass(ArrayNode.class);

        AssistantChatResponse result = new AssistantService(openAi, tools, mapper).chat(
                new AssistantChatRequest("What about that night?", "en", 42L, List.of()));

        assertTrue(result.answer().contains("supported local dates"));
        verify(tools, never()).getNightOutlook(42, LocalDate.of(2026, 9, 28));
        verify(openAi, times(2)).respond(anyString(), requestInputs.capture(), any(ArrayNode.class));
        assertTrue(requestInputs.getAllValues().get(1).toString().contains("local_facts_required"));
    }

    private ObservationFactsResponse factsForDates(List<LocalDate> dates) {
        Location location = new Location(42, "Dublin", "Leinster", "Dublin City", "Ireland",
                53.33306, -6.24889, "Europe/Dublin");
        List<NightOutlook> nights = dates.stream().map(date -> new NightOutlook(date, "+01:00",
                Instant.EPOCH, Instant.EPOCH, OutlookLevel.INSUFFICIENT_DATA,
                OutlookReasonCode.RULES_NOT_VALIDATED, null)).toList();
        OutlookResponse outlook = new OutlookResponse(location, Instant.EPOCH, RuleStatus.NOT_VALIDATED, nights);
        return new ObservationFactsResponse(Instant.EPOCH, outlook, null, null, null, null, null);
    }

    private ObjectNode responseWithFunctionCall(ObjectMapper mapper, String name, String arguments) {
        ObjectNode response = mapper.createObjectNode();
        ArrayNode output = mapper.createArrayNode();
        output.add(functionCall(mapper, name, arguments));
        response.set("output", output);
        return response;
    }

    private ObjectNode responseWithText(ObjectMapper mapper, String textValue) {
        ObjectNode response = mapper.createObjectNode();
        ArrayNode output = mapper.createArrayNode();
        ObjectNode message = mapper.createObjectNode();
        message.put("type", "message");
        ArrayNode content = mapper.createArrayNode();
        ObjectNode text = mapper.createObjectNode();
        text.put("type", "output_text");
        text.put("text", textValue);
        content.add(text);
        message.set("content", content);
        output.add(message);
        response.set("output", output);
        return response;
    }
}
