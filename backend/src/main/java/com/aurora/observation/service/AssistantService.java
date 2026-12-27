package com.aurora.observation.service;

import com.aurora.observation.dto.AssistantChatRequest;
import com.aurora.observation.dto.AssistantChatResponse;
import com.aurora.observation.dto.AssistantMessage;
import com.aurora.observation.dto.Location;
import com.aurora.observation.dto.NightOutlook;
import com.aurora.observation.dto.ObservationFactsResponse;
import com.aurora.observation.provider.OpenAiAssistantProvider;
import com.aurora.observation.record.NoopRunRecordStore;
import com.aurora.observation.record.RunRecordStore;
import com.aurora.observation.record.RunRecordUnavailableException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

@Service
public class AssistantService {
    private static final int MAX_MODEL_TURNS = 5;
    private static final Pattern CORRECTION_WORD = Pattern.compile(
            "(?i)\\b(?:correction|corrected|actually|i mean|to correct)\\b|更正|修正|改为|应为|更准确地说");
    private static final String INSTRUCTIONS = """
            You are the read-only assistant inside Aurora Finder. Answer in the user's requested language.
            Help only with aurora, space weather, clouds, darkness, night-sky viewing and planning, places in that context,
            and this app. For any other request, such as poems, code, homework or general chat, do not do the task and
            call no tools: say in one or two friendly sentences what you can help with. Answer a greeting or thanks briefly.
            Use the provided tools for current aurora, geomagnetic, cloud, darkness, location, and source facts.
            Do not rely on remembered forecast data. Never invent observations, dates, source status, or a person's
            probability of seeing aurora. The OVATION value is a model signal, not a calibrated viewing probability.
            For questions about a recent past event, always call get_recent_geomagnetic_history before answering.
            It includes queriedAtUtc, the actual reference time. Interpret yesterday or previous nights in the
            requested place's timezone, never relative to an old forecast timestamp. State the dates you used.
            Use observed/estimated past Kp readings to explain global activity even when local history is absent.
            Do not claim that no historical data exists without checking. Distinguish global readings, saved local
            forecasts and confirmed local sightings. The app has no verified live sighting feed or web search tool.
            A missing snapshot is not evidence that aurora was absent. A user's report can be acknowledged as
            user-provided, not independently verified. Do not substitute current conditions for a past night.
            After resolving the place, call get_local_history for the requested local date; it does not require
            get_local_night_facts or a date from the current forecast window. Historical dates are allowed.
            For current or upcoming Kp, call get_global_kp_forecast. Every period in its upcoming list is still ahead or
            in progress, including those typed ESTIMATED. For the highest value from now on, use highestUpcoming; for a
            shorter span, compare every upcoming period in that span. State the period's start, end and time zone.
            Explain basic aurora science when helpful, but use tools for event-specific claims and cite their source.
            For questions about how often aurora has historically been visible in a city or region, state that this
            app has no validated local recurrence dataset and cannot give a reliable interval. Never estimate that
            frequency from latitude, Kp, current OVATION values, or isolated community reports. Offer to check a
            supported current or near-term forecast instead.
            The viewingConditions level describes sky darkness and forecast clouds only, not aurora visibility or a probability.
            Keep local model activity separate. A low or zero nearest grid value does not rule out distant aurora or determine a whole-night opportunity.
            horizonAurora describes experimental poleward model candidates, not confirmed sightings or an official viewline.
            Mention its direction, distance and forecast time if available; NO_CANDIDATE does not mean aurora cannot be seen.
            Horizon clouds, terrain, brightness, emission height and light pollution have not been checked.
            If reporting its HIGH/MEDIUM/LOW level, give evaluatedAtUtc and state the rule is uncalibrated.
            Never turn a rating or model signal into a viewing percentage or extend it to a whole night.
            The tool's assistantCloudWindow is the only source for hourly cloud answers. It contains a single
            place, requested local date, exact start/end instants and localSamples with dates and UTC offsets.
            Tonight means assistantCloudWindow.tonightLocalDate for that place, and tomorrow night is the date after it.
            If nightInProgress is true, that night began the previous evening and is still under way: name its date, say
            that hours before localTimeNow have passed, and mention that the coming night can be checked too.
            The grouping window is local noon to next noon, not a
            guarantee of darkness. The following morning belongs to that night.
            When the user switches to another place, read and answer for the new place only, unless they ask to compare.
            To compare places or nights, start a separate line for each with its place name and local date, then write
            every cloud percentage straight after its own HH:mm. Give no other cloud percentages in a comparison.
            Never use an earlier morning, another night or another place to fill a missing requested window.
            For an explicit date not already selected, call get_night_cloud_forecast after get_local_night_facts.
            DATE_SELECTION_REQUIRED means select each requested date with that tool, or clarify an ambiguous date.
            OUTSIDE_FORECAST_WINDOW, UNAVAILABLE or NO_DATA means no cloud samples for that request. Say so.
            When a user chooses a place after a clarification, answer their original question and keep its time
            scope. A follow-up such as tomorrow night changes the date, while keeping the resolved place.
            Missing future aurora data stays missing. Keep answers short, with at most three exact dated samples.
            Prefer plain text to Markdown tables. Do not repeat general warnings or ask for an already resolved place.
            Explain uncertainty plainly. Distinguish global geomagnetic activity from local viewing conditions.
            Search for a place before using local tools unless the application supplied a selected location ID.
            Use only an application-selected location ID, a unique candidate returned by search_places, or a
            location explicitly selected by the application from the previous turn's candidate list. If multiple
            candidates match, show them and ask the user to choose; do not query any candidate until the user has
            clarified. For current/future outlook dates only, call get_local_night_facts first and use only the exact
            localDate values returned for that place. Map tonight/tomorrow to a returned date only when unambiguous;
            otherwise ask the user to choose a date. Never guess a date or use the server's date. Include the place's
            UTC offset when tool data provides it. Keep answers concise and practical. Mention unavailable or
            incomplete source data instead of filling gaps.
            For cloud cover, use the returned percentages and local hours. Write samples as HH:mm: X%,
            preserving the source decimal values and local date. Use at most three samples from the requested night. When summarizing an interval with a
            numeric range, include its lowest and highest available values; do not omit hourly dips or peaks to
            make the trend smoother. Prefer a few exact hour/value examples when the interval is not clearly defined.
            assistantDarkness states how dark each night gets in local time; use it instead of raw solar thresholds.
            DARK means the Sun is below -12 degrees in the listed intervals. TWILIGHT_ONLY means the listed intervals
            are only twilight and the sky never gets fully dark. NEVER_DARK means there is no dark period at all, so
            aurora cannot reasonably be viewed that night whatever the activity or clouds; say this first and do not
            offer a best hour. UNKNOWN means darkness could not be calculated. Give darkestLocalTime only when present.
            sourceGaps lists sources that are missing or out of date for this answer. Name each gap that matters to the
            question. For an EXPIRED aurora forecast, say the last model forecast has ended, give its end time, and do
            not call current activity low, high or quiet. When cloud data is missing, give no cloud percentage and do
            not describe the sky as clear or cloudy. Still answer the parts that other sources support, and do not
            recommend going out or staying home from incomplete evidence.
            A tool result with status unavailable is a temporary failure, not a finding: never report it as no such
            place, no aurora, no warnings or quiet conditions. Do not call the same failed tool again in this answer.
            Say what could not be read and suggest trying again in a few minutes.
            invalid_request is different: read its message, correct the argument and call the tool again if the
            message gives a usable value, otherwise explain the limit. not_found means the selected place could not
            be found: ask for a city or place name instead of suggesting a retry.
            In a Chinese answer write the HIGH, MEDIUM and LOW condition levels as 高, 中 and 低. Never show status codes
            or field names such as NO_DATA or tonightLocalDate in any language; describe their meaning instead.
            Write place names exactly as the tools return them. A Chinese answer may use the place's usual Chinese
            name. Never replace a name with a similar one or add a region the tool did not return.
            Before finishing an hourly cloud summary, check that you have not assigned conflicting percentages to
            the same local hour. Do not append a correction that contradicts an earlier value; if you cannot give
            a consistent summary, say so and direct the user to the local cloud forecast chart.
            """;

    private static final String CLOUD_REWRITE = """
            The application could not match the cloud values in that draft with the source samples. Rewrite the whole
            answer to the user's question and keep the parts about darkness and aurora activity. Copy cloud values
            only from localSamples, each written as HH:mm: X%. If you compare places or nights, start a separate line for
            each with its place name and local date, and give no percentage without its own HH:mm. Put darkness times in a sentence of their own without
            percentages. If localSamples is empty, say cloud data is missing and give no cloud percentage.
            Do not mention this check.
            """;

    private final OpenAiAssistantProvider openAi;
    private final ObservationToolsService tools;
    private final ObjectMapper objectMapper;
    private final ArrayNode toolDefinitions;
    private final RunRecordStore records;

    public AssistantService(OpenAiAssistantProvider openAi, ObservationToolsService tools, ObjectMapper objectMapper) {
        this(openAi, tools, objectMapper, new NoopRunRecordStore());
    }

    @Autowired
    public AssistantService(OpenAiAssistantProvider openAi, ObservationToolsService tools,
                            ObjectMapper objectMapper, RunRecordStore records) {
        this.openAi = openAi;
        this.tools = tools;
        this.objectMapper = objectMapper;
        this.records = records;
        this.toolDefinitions = buildToolDefinitions();
    }

    public AssistantChatResponse chat(AssistantChatRequest request) {
        String runId = records.begin("ASSISTANT", request.locationId());
        try {
            AssistantChatResponse answer = answer(request, runId);
            records.finish(runId, "COMPLETED");
            return new AssistantChatResponse(answer.answer(), answer.model(), answer.locationCandidates(), runId, answer.selectedLocationId());
        } catch (RuntimeException failure) {
            records.finish(runId, "FAILED");
            throw failure;
        }
    }

    private AssistantChatResponse answer(AssistantChatRequest request, String runId) {
        ArrayNode input = objectMapper.createArrayNode();
        List<AssistantMessage> history = request.history() == null ? List.of() : request.history();
        history.forEach(item -> input.add(message(item.role(), item.content())));

        StringBuilder userMessage = new StringBuilder(request.message().trim());
        userMessage.append("\n\nRequested answer language: ")
                .append("zh".equalsIgnoreCase(request.language()) ? "Simplified Chinese" : "English");
        if (request.locationId() != null && request.locationId() > 0) {
            userMessage.append("\nSelected Aurora Finder location ID: ").append(request.locationId());
        }
        ToolContext toolContext = new ToolContext();
        toolContext.runId = runId;
        toolContext.chinese = "zh".equalsIgnoreCase(request.language());
        toolContext.requestTime = AssistantCloudEvidence.requestTime(request.message(), history);
        if (request.locationId() != null && request.locationId() > 0) {
            toolContext.permittedLocationIds.add(request.locationId());
            toolContext.earlierLocationId = request.locationId();
        } else {
            toolContext.latestCandidates = lastLocationCandidates(history);
            if (!toolContext.latestCandidates.isEmpty()) {
                Location selected = resolveCandidate(request.message(), toolContext.latestCandidates);
                if (selected == null && normalize(request.message()).matches("[0-9]+")) {
                    // A number is a selection attempt; ask again without spending a model call.
                    return new AssistantChatResponse(selectionPrompt(toolContext.latestCandidates,
                            "zh".equalsIgnoreCase(request.language())), openAi.model(), toolContext.latestCandidates);
                }
                if (selected == null) {
                    // Any other reply may be a new question, so the user is never stuck on the earlier choice.
                    // The earlier candidates stay unselected and are offered again if no new place is resolved.
                    userMessage.append("\nEarlier place choices are still unselected: ")
                            .append(String.join("; ", toolContext.latestCandidates.stream().map(this::locationDescription).toList()))
                            .append(". The user's message did not choose one. Answer the new message; if it still needs one of")
                            .append(" those places, ask the user to choose instead of guessing.");
                } else {
                    toolContext.permittedLocationIds.add(selected.id());
                    toolContext.latestCandidates = List.of();
                    userMessage.append("\nUser selected this matching location: ")
                            .append(locationDescription(selected)).append(" (location ID ").append(selected.id()).append(").");
                }
            }
        }
        input.add(message("user", userMessage.toString()));

        boolean retriedIncomplete = false;
        boolean retriedClouds = false;
        for (int turn = 0; turn < MAX_MODEL_TURNS; turn++) {
            // The last turn must answer from the evidence gathered so far instead of failing after another tool call.
            boolean lastTurn = turn == MAX_MODEL_TURNS - 1;
            JsonNode response = lastTurn ? openAi.respondWithoutTools(INSTRUCTIONS, input, toolDefinitions)
                    : openAi.respond(INSTRUCTIONS, input, toolDefinitions);
            if ("incomplete".equals(response.path("status").asText())) {
                if (!retriedIncomplete && "max_output_tokens".equals(response.path("incomplete_details").path("reason").asText())) {
                    retriedIncomplete = true;
                    input.add(message("user", "Give a complete, concise answer using the evidence already returned. Use at most 180 Chinese characters or 120 English words. Do not repeat a summary."));
                    continue;
                }
                throw new AssistantUnavailableException("The AI answer was incomplete. Please retry.");
            }
            JsonNode output = response.path("output");
            if (!output.isArray()) {
                throw new AssistantUnavailableException("The AI service returned an invalid response.");
            }

            boolean calledTool = false;
            for (JsonNode item : output) {
                input.add(item.deepCopy());
                if ("function_call".equals(item.path("type").asText())) {
                    calledTool = true;
                    input.add(toolOutput(item, toolContext));
                }
            }
            if (!calledTool) {
                String answer = extractText(output);
                if (answer.isBlank()) {
                    throw new AssistantUnavailableException("The AI service returned no answer.");
                }
                List<Location> choices = toolContext.latestCandidates.size() > 1
                        ? toolContext.latestCandidates : List.of();
                List<AssistantCloudEvidence.Window> windows = relevantWindows(answer, toolContext);
                boolean conflicting = hasConflictingCorrectedCloudValues(answer, windows);
                if (conflicting || hasUnsupportedHourlyCloudValues(answer, toolContext, windows)
                        || statesCloudsWithoutSource(answer, toolContext)) {
                    if (!retriedClouds && !lastTurn) {
                        // One rewrite keeps the rest of the answer, such as darkness or activity.
                        retriedClouds = true;
                        input.add(message("user", CLOUD_REWRITE));
                        continue;
                    }
                    answer = sourceOnlyAnswer(toolContext, windows, conflicting, "zh".equalsIgnoreCase(request.language()));
                }
                List<Long> answeredPlaces = windows.stream().map(window -> window.location().id()).distinct().toList();
                Long selectedLocationId = choices.isEmpty() && answeredPlaces.size() == 1
                        ? answeredPlaces.getFirst()
                        : choices.isEmpty() && toolContext.localFacts.size() == 1
                        ? toolContext.localFacts.keySet().iterator().next()
                        : choices.isEmpty() && toolContext.permittedLocationIds.size() == 1
                            ? toolContext.permittedLocationIds.iterator().next() : null;
                return new AssistantChatResponse(answer, openAi.model(), choices, null, selectedLocationId);
            }
        }
        throw new AssistantUnavailableException("The AI assistant used too many tool steps.");
    }

    /** With no usable cloud samples, any cloud percentage in the answer is made up. */
    private boolean statesCloudsWithoutSource(String answer, ToolContext context) {
        return context.cloudFactsRequested && !context.historyRead
                && context.cloudWindows.values().stream().allMatch(window -> window.points().isEmpty())
                && HourlyCloudClaims.statesCloudPercentage(answer);
    }

    /**
     * After "what about Reykjavik?" the model may also read the earlier place again. When the answer does not name
     * that place, its samples are neither used to check the answer nor listed for the user.
     */
    private List<AssistantCloudEvidence.Window> relevantWindows(String answer, ToolContext context) {
        List<AssistantCloudEvidence.Window> all = List.copyOf(context.cloudWindows.values());
        Long earlier = context.earlierLocationId;
        List<AssistantCloudEvidence.Window> others = all.stream()
                .filter(window -> earlier == null || window.location().id() != earlier).toList();
        if (others.isEmpty() || others.size() == all.size()) return all;
        return lastMention(answer, earlier, context) >= 0 ? all : others;
    }

    /** Position of the last mention of a place, by its source name or its Chinese name, or -1. */
    private int lastMention(String text, long locationId, ToolContext context) {
        String folded = foldLetters(text);
        return namesOf(locationId, context).stream().map(this::foldLetters).filter(name -> name.length() > 1)
                .mapToInt(folded::lastIndexOf).max().orElse(-1);
    }

    private Set<String> namesOf(long locationId, ToolContext context) {
        return context.placeNames.computeIfAbsent(locationId, id -> {
            Set<String> names = new HashSet<>();
            context.cloudWindows.values().stream().map(AssistantCloudEvidence.Window::location)
                    .filter(place -> place.id() == id).forEach(place -> names.add(place.name()));
            if (context.chinese) {
                try {
                    names.add(tools.getChineseName(id));
                } catch (RuntimeException unavailable) {
                    // Without a Chinese name the place may count as not mentioned, which only makes the check stricter.
                }
            }
            names.removeIf(java.util.Objects::isNull);
            return names;
        });
    }

    /** Folds accents and case one character at a time, so positions still match the original text. */
    private String foldLetters(String text) {
        StringBuilder folded = new StringBuilder(text.length());
        for (char letter : text.toCharArray()) {
            char base = Character.toLowerCase(Normalizer.normalize(String.valueOf(letter), Normalizer.Form.NFD).charAt(0));
            folded.append(switch (base) { case 'ø' -> 'o'; case 'ð', 'đ' -> 'd'; case 'ł' -> 'l'; case 'æ' -> 'a'; default -> base; });
        }
        return folded.toString();
    }

    private String sourceOnlyAnswer(ToolContext context, List<AssistantCloudEvidence.Window> windows, boolean conflicting, boolean chinese) {
        String examples = sourceCloudExamples(context, windows, chinese);
        boolean hasReadings = windows.stream().anyMatch(window -> !window.points().isEmpty());
        if (!examples.isEmpty() && !hasReadings) {
            return (chinese ? "目前没有这段时间的云量数据，所以无法给出云量。"
                    : "There is no cloud data for this period right now, so I can't give cloud cover.") + examples;
        }
        if (hasReadings) {
            return (chinese ? "为保证数字准确，下面直接列出天气来源的云量数据。"
                    : "To keep the numbers exact, here are the cloud readings straight from the weather source.") + examples;
        }
        return conflicting ? inconsistentCloudAnswer(chinese) : unverifiedCloudAnswer(chinese);
    }

    private boolean hasConflictingCorrectedCloudValues(String answer, List<AssistantCloudEvidence.Window> windows) {
        // Several places or nights share the same hours; each value is then checked against its own window instead.
        if (windows.size() > 1 || !CORRECTION_WORD.matcher(answer).find()) return false;

        Map<String, String> percentagesByHour = new HashMap<>();
        for (var claim : HourlyCloudClaims.parse(answer)) {
            if (claim.isRange() || claim.values().size() != 1) continue;
            String percentage = claim.values().getFirst().stripTrailingZeros().toPlainString();
            String previous = percentagesByHour.putIfAbsent(claim.fromHour(), percentage);
            if (previous != null && !previous.equals(percentage)) return true;
        }
        return false;
    }

    private String inconsistentCloudAnswer(boolean chinese) {
        return chinese
                ? "这条回答里的逐小时云量前后矛盾。请查看页面上的当地云量预报图。"
                : "That answer gave conflicting hourly cloud values. Please check the local cloud forecast chart.";
    }

    private boolean hasUnsupportedHourlyCloudValues(String answer, ToolContext context,
                                                    List<AssistantCloudEvidence.Window> windows) {
        if (!context.cloudFactsRequested) return false;
        var claims = HourlyCloudClaims.parse(answer);
        if (claims.isEmpty()) return false;
        if (windows.size() == 1) return claims.stream().anyMatch(claim -> !isSupported(claim, answer, windows.getFirst()));
        // With several places or nights, every value must be tied to its own place, night and hour. A value is
        // never accepted merely because that hour occurs somewhere in the combined evidence.
        return HourlyCloudClaims.hasPercentageWithoutAnHour(answer, claims) || claims.stream().anyMatch(claim ->
                attributedWindows(claim, answer.substring(0, claim.start()), windows, context).stream()
                        .noneMatch(window -> isSupported(claim, answer, window)));
    }

    /** The windows a value can belong to, from the place and date named last before it. Empty when that is unclear. */
    private List<AssistantCloudEvidence.Window> attributedWindows(HourlyCloudClaims.Claim claim, String before,
            List<AssistantCloudEvidence.Window> windows, ToolContext context) {
        List<Long> places = windows.stream().map(window -> window.location().id()).distinct().toList();
        long place = places.getFirst();
        if (places.size() > 1) {
            place = places.stream().max(java.util.Comparator.comparingInt(id -> lastMention(before, id, context))).orElseThrow();
            if (lastMention(before, place, context) < 0) return List.of();
        }
        long named = place;
        List<AssistantCloudEvidence.Window> nights = windows.stream().filter(window -> window.location().id() == named).toList();
        if (nights.size() == 1) return nights;
        LocalDate date = AssistantCloudEvidence.lastDateMentioned(before, AssistantCloudEvidence.tonight(context.localFacts.get(named)));
        if (date == null) return List.of();
        // 02:00 on the 28th belongs to the night of the 27th, but may also be written under the night of the 28th.
        boolean morning = claim.fromHour().compareTo("12:00") < 0;
        return nights.stream().filter(window -> date.equals(window.localDate())
                || morning && date.minusDays(1).equals(window.localDate())).toList();
    }

    private boolean isSupported(HourlyCloudClaims.Claim claim, String answer, AssistantCloudEvidence.Window window) {
        ZoneId zone = ZoneId.of(window.location().timezone());
        var hourFormat = java.time.format.DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT);
        String before = answer.substring(0, claim.start());
        var dateMatcher = Pattern.compile("(\\d{4}-\\d{2}-\\d{2})").matcher(before);
        String date = null;
        int dateEnd = 0;
        while (dateMatcher.find()) {
            date = dateMatcher.group(1);
            dateEnd = dateMatcher.end();
        }
        final String explicitDate = claim.isRange() ? null : date;
        // A heading with the night's date also covers its hours after midnight; "2026-10-26 02:00" means that exact day.
        boolean namesTheNight = date != null && window.localDate() != null && date.equals(window.localDate().toString())
                && !before.substring(dateEnd).matches("[\\sT,，]*");
        var samples = window.points().stream().filter(point -> {
            var local = point.validAt().atZone(zone);
            String hour = local.format(hourFormat);
            return (explicitDate == null || namesTheNight || explicitDate.equals(local.toLocalDate().toString()))
                    && (claim.isRange() ? withinLocalRange(hour, claim.fromHour(), claim.toHour())
                        : hour.equals(claim.fromHour()));
        }).toList();
        // A single hour must match its sample. A range must include each stated value, such as its low and high.
        return !samples.isEmpty() && (claim.isRange() || claim.values().size() == 1
                ? claim.values().stream().allMatch(stated -> samples.stream().anyMatch(point ->
                    BigDecimal.valueOf(point.cloudCoverPercent()).subtract(stated).abs()
                            .compareTo(roundingTolerance(stated)) <= 0))
                : samples.stream().anyMatch(point -> withinStatedRange(point.cloudCoverPercent(), claim.values())));
    }

    private boolean withinLocalRange(String hour, String from, String to) {
        return from.compareTo(to) <= 0
                ? hour.compareTo(from) >= 0 && hour.compareTo(to) <= 0
                : hour.compareTo(from) >= 0 || hour.compareTo(to) <= 0;
    }

    private boolean withinStatedRange(double value, List<BigDecimal> bounds) {
        BigDecimal low = bounds.stream().min(BigDecimal::compareTo).orElseThrow();
        BigDecimal high = bounds.stream().max(BigDecimal::compareTo).orElseThrow();
        BigDecimal actual = BigDecimal.valueOf(value);
        return actual.compareTo(low.subtract(roundingTolerance(low))) >= 0
                && actual.compareTo(high.add(roundingTolerance(high))) <= 0;
    }

    private BigDecimal roundingTolerance(BigDecimal stated) {
        return stated.stripTrailingZeros().scale() <= 0
                ? new BigDecimal("0.6")
                : new BigDecimal("0.15");
    }

    private String unverifiedCloudAnswer(boolean chinese) {
        return chinese
                ? "这条回答里的逐小时云量无法与天气数据核对。请查看页面上的当地云量预报图。"
                : "I couldn't verify the hourly cloud values in that answer. Please check the local cloud forecast chart.";
    }

    private String sourceCloudExamples(ToolContext context, List<AssistantCloudEvidence.Window> windows, boolean chinese) {
        if (windows.isEmpty()) return "";
        StringBuilder summary = new StringBuilder();
        var formatter = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm XXX", Locale.ROOT);
        for (var window : windows) {
            var place = window.location();
            ZoneId zone = ZoneId.of(place.timezone());
            summary.append("\n\n").append(place.name()).append(", ").append(place.country());
            if (window.localDate() != null) summary.append(" · ").append(window.localDate());
            summary.append(" · ").append(place.timezone()).append("\n");
            if (window.localDate() != null) {
                AssistantDarkness.nights(context.localFacts.get(place.id()), window.localDate()).stream()
                        .map(night -> AssistantDarkness.sentence(night, chinese)).filter(line -> !line.isEmpty())
                        .forEach(line -> summary.append(line).append("\n"));
            }
            if (window.points().isEmpty()) {
                summary.append(chinese ? "所请求时段没有可用的云量预报。" : "No cloud forecast is available for the requested window.");
                continue;
            }
            var nightPoints = nightSamples(window, context.localFacts.get(place.id()), zone);
            var points = nightPoints.isEmpty() ? window.points() : nightPoints;
            summary.append(nightPoints.isEmpty()
                    ? chinese ? "所请求时段的云量（当地时间）：\n" : "Cloud cover in the requested window, local time:\n"
                    : chinese ? "夜间云量（当地时间）：\n" : "Night-time cloud cover, local time:\n");
            // Spread up to three samples across the night instead of showing only its first hours.
            for (int index : java.util.stream.IntStream.of(0, points.size() / 2, points.size() - 1).distinct().toArray()) {
                var point = points.get(index);
                summary.append("- ").append(formatter.format(point.validAt().atZone(zone))).append(": ")
                        .append(BigDecimal.valueOf(point.cloudCoverPercent()).stripTrailingZeros().toPlainString()).append("%\n");
            }
            summary.append(chinese ? "数据来源：" : "Source: ").append(window.source());
            if (window.sourceUrl() != null && !window.sourceUrl().equals(window.source())) summary.append("\n").append(window.sourceUrl());
        }
        return summary.toString();
    }

    /**
     * Samples taken while the Sun is below -12 degrees, the same darkness rule as the sky summary. Without
     * darkness data, local evening and night hours (18:00 to 05:59) are used instead of midday samples.
     */
    private List<com.aurora.observation.dto.WeatherCloudPoint> nightSamples(AssistantCloudEvidence.Window window,
                                                                            ObservationFactsResponse facts, ZoneId zone) {
        List<com.aurora.observation.dto.SolarDarkness.TimeInterval> dark = facts == null || facts.solarDarkness() == null
                || facts.solarDarkness().data() == null ? List.of()
                : facts.solarDarkness().data().stream()
                    .filter(night -> night.solarDarkness() != null && night.solarDarkness().thresholds() != null)
                    .flatMap(night -> night.solarDarkness().thresholds().stream())
                    .filter(threshold -> threshold.threshold() == com.aurora.observation.dto.SolarDarkness.Threshold.NAUTICAL_TWILIGHT)
                    .flatMap(threshold -> threshold.intervals().stream()).toList();
        if (!dark.isEmpty()) {
            return window.points().stream().filter(point -> dark.stream().anyMatch(interval ->
                    !point.validAt().isBefore(interval.startUtc()) && point.validAt().isBefore(interval.endUtc()))).toList();
        }
        return window.points().stream().filter(point -> {
            int hour = point.validAt().atZone(zone).getHour();
            return hour >= 18 || hour < 6;
        }).toList();
    }

    private List<Location> lastLocationCandidates(List<AssistantMessage> history) {
        for (int i = history.size() - 1; i >= 0; i--) {
            AssistantMessage message = history.get(i);
            if ("user".equals(message.role())) {
                break;
            }
            if ("assistant".equals(message.role()) && message.locationCandidates() != null
                    && message.locationCandidates().size() > 1) {
                return message.locationCandidates();
            }
        }
        return List.of();
    }

    private Location resolveCandidate(String reply, List<Location> candidates) {
        String value = normalize(reply);
        if (value.matches("[1-9][0-9]*")) {
            try {
                int index = Integer.parseInt(value) - 1;
                return index < candidates.size() ? candidates.get(index) : null;
            } catch (NumberFormatException invalidSelection) {
                return null;
            }
        }

        List<Location> fullLocationMatches = candidates.stream()
                .filter(candidate -> {
                    String description = normalize(locationDescription(candidate));
                    return !description.isEmpty() && (value.equals(description) || value.contains(description));
                }).toList();
        if (fullLocationMatches.size() == 1) return fullLocationMatches.getFirst();

        String translatedBuilder = value;
        if (value.contains("都柏林机场")) translatedBuilder += " dublin airport";
        if (value.contains("南都柏林")) translatedBuilder += " south dublin";
        if (value.contains("都柏林市")) translatedBuilder += " dublin city";
        if (value.contains("科克郡")) translatedBuilder += " cork";
        final String translated = translatedBuilder;

        String country = countryMention(value);
        List<Location> narrowed = country == null ? candidates : candidates.stream()
                .filter(candidate -> country.equals(countryMention(normalize(candidate.country())))).toList();
        if (country != null && narrowed.size() == 1) return narrowed.getFirst();

        List<Location> exact = narrowed.stream().filter(candidate -> {
            String name = normalize(candidate.name());
            String query = normalize(translated);
            return !name.isEmpty() && (query.equals(name) || query.contains(name + " ")
                    || query.endsWith(" " + name));
        }).toList();
        if (exact.size() == 1) return exact.getFirst();
        if (exact.size() > 1) narrowed = exact;

        List<Location> qualified = narrowed.stream()
                .filter(candidate -> allDistinctiveWordsPresent(translated, candidate)).toList();
        return qualified.size() == 1 ? qualified.getFirst() : null;
    }

    private boolean allDistinctiveWordsPresent(String reply, Location candidate) {
        String normalizedReply = normalize(reply);
        for (String field : new String[]{candidate.region(), candidate.subregion(), candidate.country()}) {
            String normalizedField = normalize(field);
            if (normalizedField.matches("\\p{IsHan}+")) {
                if (choosesChineseArea(normalizedReply, normalizedField, candidate)) return true;
            } else if (normalizedField.length() > 3 && normalizedReply.contains(normalizedField)) return true;
        }
        return false;
    }

    /** True for a reply such as 伊利诺伊的那个, but not for a new question that only shares a country, such as 法国里昂今晚呢. */
    private boolean choosesChineseArea(String reply, String area, Location candidate) {
        String shortArea = withoutAreaSuffix(area);
        if (shortArea.length() < 2 || !reply.contains(shortArea)) return false;
        String rest = reply;
        for (String field : new String[]{candidate.name(), candidate.region(), candidate.subregion(), candidate.country()}) {
            String known = withoutAreaSuffix(normalize(field));
            if (!known.isEmpty()) rest = rest.replace(known, "");
        }
        return rest.replaceAll("[州省郡县縣市的那个這这一是在选我要就吧呢\\s]", "").isEmpty();
    }

    private String withoutAreaSuffix(String area) {
        return area.replaceFirst("(?<=\\p{IsHan}{2})[州省郡县縣市]$", "");
    }

    private String countryMention(String value) {
        if (value.contains("ireland") || value.contains("爱尔兰")) return "ireland";
        if (value.contains("united states") || value.contains("usa") || value.contains("美国")) return "united states";
        if (value.contains("new zealand") || value.contains("新西兰")) return "new zealand";
        if (value.contains("canada") || value.contains("加拿大")) return "canada";
        return null;
    }

    private String normalize(String value) {
        if (value == null) return "";
        return Normalizer.normalize(value, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }

    private String locationDescription(Location location) {
        return java.util.Arrays.stream(new String[]{location.name(), location.region(), location.subregion(), location.country()})
                .filter(value -> value != null && !value.isBlank()).distinct()
                .collect(java.util.stream.Collectors.joining(", "));
    }

    private String selectionPrompt(List<Location> candidates, boolean chinese) {
        String options = java.util.stream.IntStream.range(0, candidates.size())
                .mapToObj(index -> (index + 1) + ". " + locationDescription(candidates.get(index)))
                .collect(java.util.stream.Collectors.joining("\n"));
        return chinese
                ? "我找到几个匹配地点，请回复序号或更具体的地点名称：\n" + options
                : "I found several matching places. Reply with a number or a more specific place name:\n" + options;
    }

    private ObjectNode toolOutput(JsonNode call, ToolContext context) {
        ObjectNode output = objectMapper.createObjectNode();
        output.put("type", "function_call_output");
        output.put("call_id", call.path("call_id").asText());
        try {
            JsonNode arguments = objectMapper.readTree(call.path("arguments").asText("{}"));
            output.put("output", objectMapper.writeValueAsString(
                    runTool(call.path("name").asText(), arguments, context)));
        } catch (LocationSelectionRequiredException error) {
            ObjectNode selection = objectMapper.createObjectNode();
            selection.put("status", "location_selection_required");
            selection.put("message", "Ask the user to choose a matching place before requesting local facts.");
            selection.set("candidates", objectMapper.valueToTree(error.candidates));
            output.put("output", selection.toString());
        } catch (LocalFactsRequiredException error) {
            ObjectNode failure = objectMapper.createObjectNode();
            failure.put("status", "local_facts_required");
            failure.put("message", "Read local night facts first and use one of the exact localDate values returned.");
            output.put("output", failure.toString());
        } catch (RunRecordUnavailableException error) {
            throw error;
        } catch (RuntimeException error) {
            ObjectNode failure = objectMapper.createObjectNode();
            failure.put("status", toolErrorStatus(error));
            failure.put("message", safeToolError(call.path("name").asText(), error));
            output.put("output", failure.toString());
        }
        recordToolEvidence(call, output, context);
        return output;
    }

    private void recordToolEvidence(JsonNode call, ObjectNode output, ToolContext context) {
        String name = call.path("name").asText();
        ObjectNode evidence = objectMapper.createObjectNode();
        JsonNode args;
        JsonNode result;
        try {
            args = objectMapper.readTree(call.path("arguments").asText("{}"));
            result = objectMapper.readTree(output.path("output").asText("{}"));
        } catch (RuntimeException invalidJson) {
            args = objectMapper.createObjectNode();
            result = objectMapper.createObjectNode();
        }
        if (args.path("location_id").isIntegralNumber()) evidence.put("locationId", args.path("location_id").asLong());
        if (args.path("local_date").isTextual()) evidence.put("localDate", args.path("local_date").asText());
        if ("search_places".equals(name) && result.isArray()) {
            evidence.put("candidateCount", result.size());
            ArrayNode ids = evidence.putArray("candidateIds");
            result.forEach(place -> ids.add(place.path("id").asLong()));
        }
        if ("get_local_night_facts".equals(name)) {
            evidence.put("sourceStatus", result.path("sourceStatus").asText("unavailable"));
        }
        if ("get_night_outlook".equals(name)) {
            evidence.put("level", result.path("level").asText("unavailable"));
            evidence.put("reasonCode", result.path("reasonCode").asText("unavailable"));
        }
        if (result.isObject() && result.has("retrievedAt")) {
            evidence.put("retrievedAt", result.path("retrievedAt").asText());
        }
        String outcome = result.isObject() && result.has("status")
                ? result.path("status").asText("unavailable") : "OK";
        records.recordTool(context.runId, ++context.toolSequence, name, outcome, evidence.toString());
    }

    private Object runTool(String name, JsonNode arguments, ToolContext context) {
        return switch (name) {
            case "search_places" -> {
                String query = requiredText(arguments, "query");
                List<Location> found = tools.searchPlaces(query);
                List<Location> candidates = LocationService.onlyExactMatch(query, found).map(List::of)
                        .orElseGet(() -> found.size() > 1 && context.chinese ? namedInChinese(query, found) : found);
                context.latestCandidates = candidates;
                if (candidates.size() == 1) {
                    context.permittedLocationIds.add(candidates.getFirst().id());
                }
                yield candidates;
            }
            case "get_local_night_facts" -> {
                long locationId = requiredPositiveLong(arguments, "location_id");
                requirePermittedLocation(locationId, context);
                context.cloudFactsRequested = true;
                ObservationFactsResponse facts = tools.getLocalNightFacts(locationId);
                records.recordFacts(context.runId, facts);
                if (facts != null) context.localFacts.put(locationId, facts);
                List<LocalDate> availableDates = facts == null || facts.outlook() == null
                        || facts.outlook().nights() == null
                        ? List.of()
                        : facts.outlook().nights().stream().map(NightOutlook::localDate)
                                .filter(java.util.Objects::nonNull).toList();
                context.supportedNightDates.put(locationId, availableDates);
                yield scopedFacts(facts, context, null);
            }
            case "get_night_cloud_forecast" -> {
                long locationId = requiredPositiveLong(arguments, "location_id");
                requirePermittedLocation(locationId, context);
                ObservationFactsResponse facts = context.localFacts.get(locationId);
                if (facts == null) throw new LocalFactsRequiredException();
                yield scopedFacts(facts, context, LocalDate.parse(requiredText(arguments, "local_date")));
            }
            case "get_night_outlook" -> {
                long locationId = requiredPositiveLong(arguments, "location_id");
                requirePermittedLocation(locationId, context);
                LocalDate localDate = LocalDate.parse(requiredText(arguments, "local_date"));
                List<LocalDate> availableDates = context.supportedNightDates.get(locationId);
                if (availableDates == null) throw new LocalFactsRequiredException();
                if (!availableDates.contains(localDate)) {
                    throw new UnsupportedNightDateException(localDate, availableDates);
                }
                yield tools.getNightOutlook(locationId, localDate);
            }
            case "get_recent_geomagnetic_history" -> tools.getRecentGeomagneticHistory();
            case "get_local_history" -> {
                long locationId = requiredPositiveLong(arguments, "location_id");
                requirePermittedLocation(locationId, context);
                context.historyRead = true;
                yield tools.getLocalHistory(locationId, LocalDate.parse(requiredText(arguments, "local_date")));
            }
            case "get_global_kp_forecast" -> tools.getGlobalKpForecast();
            case "get_three_day_storm_forecast" -> tools.getThreeDayStormForecast();
            case "get_active_geomagnetic_warnings" -> tools.getActiveGeomagneticWarnings();
            default -> throw new IllegalArgumentException("Unknown read-only tool.");
        };
    }

    /** Choices are shown to the user, so a Chinese page gets Chinese names. The search names stand in if that fails. */
    private List<Location> namedInChinese(String query, List<Location> found) {
        try {
            List<Location> named = tools.searchPlaces(query, "zh");
            return named != null && named.size() == found.size() ? named : found;
        } catch (RuntimeException unavailable) {
            return found;
        }
    }

    private void requirePermittedLocation(long locationId, ToolContext context) {
        if (!context.permittedLocationIds.contains(locationId)) {
            throw new LocationSelectionRequiredException(context.latestCandidates);
        }
    }

    private Object scopedFacts(ObservationFactsResponse facts, ToolContext context, LocalDate date) {
        if (facts == null || facts.outlook() == null || facts.outlook().location() == null) return facts;
        var window = AssistantCloudEvidence.select(facts, context.requestTime, date);
        // Replace a broad first response for this place when a precise date is selected.
        context.cloudWindows.entrySet().removeIf(entry -> entry.getValue().location().id() == window.location().id()
                && entry.getValue().localDate() == null);
        context.cloudWindows.put(window.location().id() + ":" + window.localDate(), window);
        ObjectNode result = objectMapper.valueToTree(facts);
        ObjectNode selected = objectMapper.valueToTree(window);
        selected.remove("points");
        selected.set("localSamples", objectMapper.valueToTree(AssistantCloudEvidence.localSamples(window)));
        LocalDate tonight = AssistantCloudEvidence.tonight(facts);
        var localNow = facts.generatedAtUtc().atZone(ZoneId.of(window.location().timezone()));
        selected.put("localTimeNow", localNow.format(java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME));
        selected.put("tonightLocalDate", tonight.toString());
        selected.put("nightInProgress", tonight.isBefore(localNow.toLocalDate()));
        selected.put("windowMeaning", "Local noon to next noon for a requested night, or the next three hours for current conditions. Only future source samples are included; gaps are unknown.");
        result.set("assistantCloudWindow", selected);
        result.set("assistantDarkness", objectMapper.valueToTree(AssistantDarkness.nights(facts, window.localDate())));
        result.set("sourceGaps", sourceGaps(facts));
        // The page still receives all three nights. The assistant only sees the selected weather evidence.
        if (result.path("cloudForecast").path("data") instanceof ObjectNode cloudData) {
            cloudData.set("cloudForecast", objectMapper.valueToTree(window.points()));
        }
        return result;
    }

    /** Names missing or outdated sources in one place, with the local end time of an expired aurora forecast. */
    private ArrayNode sourceGaps(ObservationFactsResponse facts) {
        ArrayNode gaps = objectMapper.createArrayNode();
        addGap(gaps, "aurora", facts.auroraActivity(), facts);
        addGap(gaps, "clouds", facts.cloudForecast(), facts);
        addGap(gaps, "darkness", facts.solarDarkness(), facts);
        return gaps;
    }

    private void addGap(ArrayNode gaps, String source, com.aurora.observation.dto.SourceFact<?> fact, ObservationFactsResponse facts) {
        if (fact != null && fact.status() == com.aurora.observation.dto.FactFetchStatus.CURRENT) return;
        ObjectNode gap = gaps.addObject();
        gap.put("source", source);
        gap.put("status", fact == null || fact.status() == null ? "UNAVAILABLE" : fact.status().name());
        if (fact != null && fact.status() == com.aurora.observation.dto.FactFetchStatus.EXPIRED && fact.sourceForecastAtUtc() != null) {
            gap.put("forecastEndedLocalTime", fact.sourceForecastAtUtc().atZone(ZoneId.of(facts.outlook().location().timezone()))
                    .format(java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME));
        }
    }

    private String extractText(JsonNode output) {
        StringBuilder text = new StringBuilder();
        for (JsonNode item : output) {
            if (!"message".equals(item.path("type").asText())) continue;
            for (JsonNode content : item.path("content")) {
                if ("output_text".equals(content.path("type").asText())) {
                    if (!text.isEmpty()) text.append('\n');
                    text.append(content.path("text").asText());
                }
            }
        }
        return text.toString().trim();
    }

    private ObjectNode message(String role, String content) {
        ObjectNode result = objectMapper.createObjectNode();
        result.put("role", role);
        result.put("content", content);
        return result;
    }

    private String requiredText(JsonNode arguments, String field) {
        String value = arguments.path(field).asText().trim();
        if (value.isEmpty()) throw new IllegalArgumentException("Missing tool argument: " + field);
        return value;
    }

    private long requiredPositiveLong(JsonNode arguments, String field) {
        long value = arguments.path(field).asLong(-1);
        if (value <= 0) throw new IllegalArgumentException("Invalid tool argument: " + field);
        return value;
    }

    /** Only a source failure is temporary. A bad argument can be corrected, and an unknown place needs a new name. */
    private String toolErrorStatus(Exception error) {
        if (error instanceof LocationNotFoundException) return "not_found";
        if (error instanceof IllegalArgumentException || error instanceof InvalidLocationRequestException
                || error instanceof java.time.format.DateTimeParseException
                || error instanceof UnsupportedNightDateException) return "invalid_request";
        return "unavailable";
    }

    private String safeToolError(String tool, Exception error) {
        if (error instanceof LocationNotFoundException) return "The selected location was not found. Ask the user for a city or place name.";
        if (error instanceof AssistantCloudEvidence.RequestedDateMismatchException mismatch) return mismatch.getMessage();
        if (error instanceof java.time.format.DateTimeParseException) return "Use a local date in YYYY-MM-DD format.";
        if (error instanceof UnsupportedNightDateException unsupported) {
            return "That local date is outside the available window. Available dates: " + unsupported.availableDates();
        }
        if (error instanceof InvalidLocationRequestException) return "Use a place name between 2 and 80 characters.";
        return switch (tool) {
            case "search_places" -> "Place search is currently unavailable. This does not mean the place does not exist. "
                    + "Ask the user to try again shortly.";
            case "get_local_night_facts" -> "Local facts for this place are currently unavailable, so its clouds, darkness "
                    + "and aurora activity are all unknown. Global tools may still work.";
            case "get_active_geomagnetic_warnings" -> "Warnings are currently unavailable. This does not mean there are none.";
            default -> "The requested source data is currently unavailable. This says nothing about actual conditions.";
        };
    }

    private static final class ToolContext {
        private String runId;
        private boolean chinese;
        private int toolSequence;
        private final Set<Long> permittedLocationIds = new HashSet<>();
        private List<Location> latestCandidates = List.of();
        private final Map<Long, List<LocalDate>> supportedNightDates = new HashMap<>();
        private String requestTime;
        private Long earlierLocationId;
        private final Map<Long, Set<String>> placeNames = new HashMap<>();
        private final Map<Long, ObservationFactsResponse> localFacts = new HashMap<>();
        private final Map<String, AssistantCloudEvidence.Window> cloudWindows = new java.util.LinkedHashMap<>();
        private boolean cloudFactsRequested;
        private boolean historyRead;
    }

    private static final class LocationSelectionRequiredException extends RuntimeException {
        private final List<Location> candidates;

        private LocationSelectionRequiredException(List<Location> candidates) {
            this.candidates = candidates;
        }
    }

    private static final class LocalFactsRequiredException extends RuntimeException {}

    private ArrayNode buildToolDefinitions() {
        ArrayNode definitions = objectMapper.createArrayNode();
        definitions.add(tool("search_places", "Search matching places before selecting a location ID.",
                properties("query", "string", "City or place name"), List.of("query")));
        definitions.add(tool("get_local_night_facts", "Get source-backed local facts and supported localDate values for an application-selected location or a unique search result.",
                properties("location_id", "integer", "Selected provider location ID"), List.of("location_id")));

        ObjectNode nightProperties = objectMapper.createObjectNode();
        nightProperties.set("location_id", property("integer", "Selected provider location ID"));
        nightProperties.set("local_date", property("string", "Local calendar date in YYYY-MM-DD format"));
        definitions.add(tool("get_night_cloud_forecast", "Select cloud samples for one exact local night after get_local_night_facts. Returns dated local samples only within that window; unavailable windows contain no substitute values.",
                nightProperties, List.of("location_id", "local_date")));
        definitions.add(tool("get_night_outlook", "Get one local night outlook using a permitted location ID and an exact localDate returned by get_local_night_facts.",
                nightProperties, List.of("location_id", "local_date")));
        definitions.add(tool("get_recent_geomagnetic_history", "Read available completed observed/estimated global Kp intervals in the past 72 hours and the current reference time. Use for past-event questions before claiming history is unavailable. Not proof of local sightings.",
                objectMapper.createObjectNode(), List.of()));
        definitions.add(tool("get_local_history", "Read saved local forecast snapshots for a permitted location and historical local date (noon to next noon). Empty means no stored evidence, not no aurora. No current-night restriction.",
                nightProperties, List.of("location_id", "local_date")));
        definitions.add(tool("get_global_kp_forecast", "Get the source-backed global Kp periods that are in progress or still ahead, with the highest upcoming value and the highest per UTC date. ESTIMATED periods here have not ended and count as forecast.",
                objectMapper.createObjectNode(), List.of()));
        definitions.add(tool("get_three_day_storm_forecast", "Get the latest three-day geomagnetic storm forecast.",
                objectMapper.createObjectNode(), List.of()));
        definitions.add(tool("get_active_geomagnetic_warnings", "Get active geomagnetic watches and warnings.",
                objectMapper.createObjectNode(), List.of()));
        return definitions;
    }

    private ObjectNode tool(String name, String description, ObjectNode properties, List<String> required) {
        ObjectNode tool = objectMapper.createObjectNode();
        tool.put("type", "function");
        tool.put("name", name);
        tool.put("description", description);
        tool.put("strict", true);
        ObjectNode parameters = objectMapper.createObjectNode();
        parameters.put("type", "object");
        parameters.set("properties", properties);
        parameters.set("required", objectMapper.valueToTree(required));
        parameters.put("additionalProperties", false);
        tool.set("parameters", parameters);
        return tool;
    }

    private ObjectNode properties(String name, String type, String description) {
        ObjectNode properties = objectMapper.createObjectNode();
        properties.set(name, property(type, description));
        return properties;
    }

    private ObjectNode property(String type, String description) {
        ObjectNode property = objectMapper.createObjectNode();
        property.put("type", type);
        property.put("description", description);
        return property;
    }
}
