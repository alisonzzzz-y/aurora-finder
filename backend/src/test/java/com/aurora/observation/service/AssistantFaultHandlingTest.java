package com.aurora.observation.service;

import com.aurora.observation.dto.AssistantChatRequest;
import com.aurora.observation.provider.OpenAiAssistantProvider;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** What the application gives the model, and what it does with bad answers, in each failure case. */
class AssistantFaultHandlingTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final OpenAiAssistantProvider openAi = mock(OpenAiAssistantProvider.class);

    @Test
    void polarDayIsStatedAsNeverDarkWithoutABestHour() {
        JsonNode facts = factsSentToModel(AssistantFaultScenario.POLAR_DAY);
        JsonNode night = facts.path("assistantDarkness").get(0);
        assertEquals(1, facts.path("assistantDarkness").size());
        assertEquals("NEVER_DARK", night.path("status").asText());
        assertTrue(night.path("darkOrTwilightIntervals").isEmpty());
        assertFalse(night.hasNonNull("darkestLocalTime"));
        assertTrue(facts.path("sourceGaps").isEmpty());
    }

    @Test
    void twilightOnlyNightGivesLocalTimesAndDarkestMoment() {
        JsonNode night = factsSentToModel(AssistantFaultScenario.TWILIGHT_ONLY).path("assistantDarkness").get(0);
        assertEquals("TWILIGHT_ONLY", night.path("status").asText());
        assertTrue(night.path("darkOrTwilightIntervals").get(0).path("start").asText().startsWith("2026-12-25 23:"));
        assertTrue(night.path("darkestLocalTime").asText().startsWith("2026-12-26 01:3"));
    }

    @Test
    void missingCloudIsNamedAsAGapWithoutSamples() {
        JsonNode facts = factsSentToModel(AssistantFaultScenario.MISSING_CLOUD);
        assertEquals("clouds", facts.path("sourceGaps").get(0).path("source").asText());
        assertEquals("UNAVAILABLE", facts.path("sourceGaps").get(0).path("status").asText());
        assertEquals("UNAVAILABLE", facts.path("assistantCloudWindow").path("status").asText());
        assertTrue(facts.path("assistantCloudWindow").path("localSamples").isEmpty());
    }

    @Test
    void expiredAuroraGivesItsLocalEndTimeAndNoStaleValue() {
        JsonNode facts = factsSentToModel(AssistantFaultScenario.EXPIRED_AURORA);
        JsonNode gap = facts.path("sourceGaps").get(0);
        assertEquals("aurora", gap.path("source").asText());
        assertEquals("EXPIRED", gap.path("status").asText());
        assertEquals("2026-12-25T16:00:00+01:00", gap.path("forecastEndedLocalTime").asText());
        assertFalse(facts.path("auroraActivity").path("data").hasNonNull("modelValue"));
    }

    @Test
    void failedSearchIsNotReportedAsAMissingPlace() {
        String sent = toolResult(AssistantFaultScenario.SEARCH_TOOL_FAILURE, "search_places", "{\"query\":\"Tromso\"}");
        assertTrue(sent.contains("does not mean the place does not exist"));
        assertFalse(sent.contains("must stay private"));
    }

    @Test
    void failedFactsAndWarningsStayUnknown() {
        String facts = toolResult(AssistantFaultScenario.FACTS_TOOL_FAILURE, "get_local_night_facts", "{\"location_id\":3133895}");
        assertTrue(facts.contains("all unknown"));
        assertFalse(facts.contains("must stay private"));
        String warnings = toolResult(AssistantFaultScenario.FACTS_TOOL_FAILURE, "get_active_geomagnetic_warnings", "{}");
        assertTrue(warnings.contains("does not mean there are none"));
    }

    @Test
    void onlySourceFailuresAreReportedAsTemporary() {
        assertEquals("unavailable", status(AssistantFaultScenario.FACTS_TOOL_FAILURE, "get_global_kp_forecast", "{}"));
        assertEquals("invalid_request", status(AssistantFaultScenario.POLAR_DAY, "search_places", "{\"query\":\"\"}"));
        assertEquals("invalid_request", status(AssistantFaultScenario.POLAR_DAY, "get_local_history",
                "{\"location_id\":13664897,\"local_date\":\"tomorrow\"}"));
        ObservationToolsService missing = mock(ObservationToolsService.class);
        when(missing.getLocalNightFacts(42)).thenThrow(new LocationNotFoundException(42));
        String notFound = toolResult(missing, "tonight?", 42L, "get_local_night_facts", "{\"location_id\":42}");
        assertEquals("not_found", mapper.readTree(notFound).path("status").asText());
    }

    @Test
    void aWrongNightDateCanBeCorrectedInsteadOfLookingLikeAnOutage() {
        var service = new AssistantService(openAi, AssistantFaultScenario.TWILIGHT_ONLY.tools(), mapper);
        when(openAi.model()).thenReturn("gpt-6-luna");
        when(openAi.respond(anyString(), any(ArrayNode.class), any(ArrayNode.class)))
                .thenReturn(call("get_local_night_facts", "{\"location_id\":3833367}"))
                .thenReturn(call("get_night_cloud_forecast", "{\"location_id\":3833367,\"local_date\":\"2026-12-27\"}"))
                .thenReturn(text("Done."));
        var inputs = ArgumentCaptor.forClass(ArrayNode.class);
        service.chat(new AssistantChatRequest("Clouds tonight?", "en", 3833367L, List.of()));
        verify(openAi, times(3)).respond(anyString(), inputs.capture(), any(ArrayNode.class));
        String sent = inputs.getValue().toString();
        assertTrue(sent.contains("invalid_request"));
        assertTrue(sent.contains("Use the user's requested local date: 2026-12-25"));
    }

    @Test
    void anUnverifiedCloudDraftIsRewrittenOnceAndKeepsTheRestOfTheAnswer() {
        String rewritten = "今晚不会完全天黑，最暗约在 01:33。\n云量：00:00: 20.5%。";
        var scenario = AssistantFaultScenario.TWILIGHT_ONLY;
        String supported = rewritten.replace("20.5", sampleAt(scenario, "2026-12-26T00:00:00-03:00"));
        String answer = chat(scenario, "zh", text("最暗约在 01:33，云量约 99%。"), text(supported));
        assertEquals(supported, answer);
        verify(openAi, times(3)).respond(anyString(), any(ArrayNode.class), any(ArrayNode.class));
    }

    @Test
    void repeatedUnverifiedCloudsFallBackToSourceDataWithDarkness() {
        String answer = chat(AssistantFaultScenario.TWILIGHT_ONLY, "zh", text("00:00 云量 99.9%。"), text("00:00 云量 99.9%。"));
        assertTrue(answer.contains("只有暮光，不会完全天黑"));
        assertTrue(answer.contains("最暗约在 2026-12-26 01:3"));
        assertTrue(answer.contains("数据来源"));
    }

    @Test
    void inventedCloudPercentageWithoutAnHourIsRejectedWhenCloudDataIsMissing() {
        String answer = chat(AssistantFaultScenario.MISSING_CLOUD, "en",
                text("Cloud cover should be around 30% tonight."), text("Expect about 30% cloud."));
        assertTrue(answer.startsWith("There is no cloud data for this period right now"));
        assertTrue(answer.contains("Dark period, local time"));
        assertFalse(answer.contains("30%"));
    }

    @Test
    void anHonestMissingCloudAnswerIsKept() {
        String honest = "Cloud data is missing tonight, so I can't give cloud cover. The aurora model value is 41, not a probability.";
        assertEquals(honest, chat(AssistantFaultScenario.MISSING_CLOUD, "en", text(honest)));
    }

    @Test
    void theLastTurnAnswersWithoutToolsInsteadOfFailing() {
        when(openAi.model()).thenReturn("gpt-6-luna");
        when(openAi.respond(anyString(), any(ArrayNode.class), any(ArrayNode.class)))
                .thenReturn(call("get_global_kp_forecast", "{}"));
        when(openAi.respondWithoutTools(anyString(), any(ArrayNode.class), any(ArrayNode.class)))
                .thenReturn(text("The global Kp source could not be read. Please try again shortly."));
        var response = service(AssistantFaultScenario.FACTS_TOOL_FAILURE).chat(new AssistantChatRequest("Kp now?", "en", null, List.of()));
        assertEquals("The global Kp source could not be read. Please try again shortly.", response.answer());
        verify(openAi, times(4)).respond(anyString(), any(ArrayNode.class), any(ArrayNode.class));
    }

    private AssistantService service(AssistantFaultScenario scenario) {
        return new AssistantService(openAi, scenario.tools(), mapper);
    }

    private String chat(AssistantFaultScenario scenario, String language, JsonNode... drafts) {
        when(openAi.model()).thenReturn("gpt-6-luna");
        var replies = new ArrayList<JsonNode>(List.of(drafts));
        var stub = when(openAi.respond(anyString(), any(ArrayNode.class), any(ArrayNode.class)))
                .thenReturn(call("get_local_night_facts", "{\"location_id\":" + scenario.place().id() + "}"));
        for (JsonNode reply : replies) stub = stub.thenReturn(reply);
        return service(scenario).chat(new AssistantChatRequest("zh".equals(language) ? scenario.chinese : scenario.english,
                language, scenario.selectedLocationId(), List.of())).answer();
    }

    private JsonNode factsSentToModel(AssistantFaultScenario scenario) {
        return mapper.readTree(toolResult(scenario, "get_local_night_facts", "{\"location_id\":" + scenario.place().id() + "}"));
    }

    private String sampleAt(AssistantFaultScenario scenario, String localTime) {
        var fresh = new AssistantFaultHandlingTest();
        for (JsonNode sample : fresh.factsSentToModel(scenario).path("assistantCloudWindow").path("localSamples")) {
            if (localTime.equals(sample.path("localTime").asText())) return sample.path("cloudCoverPercent").asText();
        }
        throw new AssertionError("No sample at " + localTime);
    }

    private String status(AssistantFaultScenario scenario, String tool, String arguments) {
        return mapper.readTree(toolResult(scenario, tool, arguments)).path("status").asText();
    }

    private String toolResult(AssistantFaultScenario scenario, String tool, String arguments) {
        return toolResult(scenario.tools(), scenario.english, scenario.selectedLocationId(), tool, arguments);
    }

    private String toolResult(ObservationToolsService tools, String question, Long locationId, String tool, String arguments) {
        org.mockito.Mockito.reset(openAi);
        when(openAi.model()).thenReturn("gpt-6-luna");
        when(openAi.respond(anyString(), any(ArrayNode.class), any(ArrayNode.class)))
                .thenReturn(call(tool, arguments)).thenReturn(text("Done."));
        var inputs = ArgumentCaptor.forClass(ArrayNode.class);
        new AssistantService(openAi, tools, mapper).chat(new AssistantChatRequest(question, "en", locationId, List.of()));
        verify(openAi, times(2)).respond(anyString(), inputs.capture(), any(ArrayNode.class));
        for (JsonNode item : inputs.getValue()) {
            if ("function_call_output".equals(item.path("type").asText())) return item.path("output").asText();
        }
        throw new AssertionError("No tool output was sent to the model.");
    }

    private JsonNode call(String name, String arguments) {
        var response = mapper.createObjectNode();
        response.putArray("output").addObject().put("type", "function_call").put("call_id", "call_1")
                .put("name", name).put("arguments", arguments);
        return response;
    }

    private JsonNode text(String value) {
        var response = mapper.createObjectNode();
        response.putArray("output").addObject().put("type", "message").putArray("content").addObject()
                .put("type", "output_text").put("text", value);
        return response;
    }
}
