package com.aurora.observation.service;

import com.aurora.observation.dto.ObservationFactsResponse;
import com.aurora.observation.dto.SolarDarkness;
import com.aurora.observation.dto.SolarDarkness.Threshold;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

/** States how dark one local night gets, in local time, so the assistant does not infer it from empty intervals. */
final class AssistantDarkness {
    enum Status {
        /** The Sun drops below -12 degrees, the darkness rule used by the page. */
        DARK,
        /** The Sun only reaches civil-to-nautical twilight; the sky never gets properly dark. */
        TWILIGHT_ONLY,
        /** The Sun stays above -6 degrees all night: polar day or a bright night. */
        NEVER_DARK,
        UNKNOWN
    }

    record LocalInterval(String start, String end) {}

    /** darkestLocalTime is null when there is no darkness or the interval is cut by the noon-to-noon window. */
    record Night(LocalDate localDate, Status status, List<LocalInterval> darkOrTwilightIntervals, String darkestLocalTime) {}

    private static final DateTimeFormatter LOCAL = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private AssistantDarkness() {}

    /** Every night when date is null, otherwise only that night. */
    static List<Night> nights(ObservationFactsResponse facts, LocalDate date) {
        if (facts == null || facts.outlook() == null || facts.outlook().nights() == null
                || facts.outlook().location() == null) return List.of();
        ZoneId zone = ZoneId.of(facts.outlook().location().timezone());
        return facts.outlook().nights().stream()
                .filter(night -> date == null || date.equals(night.localDate()))
                .map(night -> night(night.localDate(), darknessFor(facts, night.localDate(), night.solarDarkness()),
                        night.evaluationWindowStartUtc(), night.evaluationWindowEndUtc(), zone)).toList();
    }

    private static SolarDarkness darknessFor(ObservationFactsResponse facts, LocalDate date, SolarDarkness fallback) {
        if (facts.solarDarkness() == null || facts.solarDarkness().data() == null) return fallback;
        return facts.solarDarkness().data().stream().filter(night -> date.equals(night.localDate()))
                .map(night -> night.solarDarkness()).filter(java.util.Objects::nonNull).findFirst().orElse(fallback);
    }

    private static Night night(LocalDate date, SolarDarkness darkness, Instant windowStart, Instant windowEnd, ZoneId zone) {
        var nautical = threshold(darkness, Threshold.NAUTICAL_TWILIGHT);
        if (nautical == null) return new Night(date, Status.UNKNOWN, List.of(), null);
        if (!nautical.intervals().isEmpty()) return withIntervals(date, Status.DARK, nautical, windowStart, windowEnd, zone);
        var civil = threshold(darkness, Threshold.CIVIL_TWILIGHT);
        if (civil == null) return new Night(date, Status.UNKNOWN, List.of(), null);
        if (!civil.intervals().isEmpty()) return withIntervals(date, Status.TWILIGHT_ONLY, civil, windowStart, windowEnd, zone);
        return new Night(date, Status.NEVER_DARK, List.of(), null);
    }

    private static SolarDarkness.ThresholdWindow threshold(SolarDarkness darkness, Threshold wanted) {
        if (darkness == null || darkness.thresholds() == null) return null;
        return darkness.thresholds().stream().filter(item -> item.threshold() == wanted
                && item.status() != SolarDarkness.Status.CALCULATION_FAILED && item.intervals() != null).findFirst().orElse(null);
    }

    private static Night withIntervals(LocalDate date, Status status, SolarDarkness.ThresholdWindow window,
                                       Instant windowStart, Instant windowEnd, ZoneId zone) {
        String darkest = null;
        if (window.intervals().size() == 1) {
            var only = window.intervals().getFirst();
            // The Sun is lowest halfway between two equal elevations, unless the window cut the interval short.
            boolean whole = only.startUtc().isAfter(windowStart) && only.endUtc().isBefore(windowEnd);
            if (whole) darkest = local(only.startUtc().plus(Duration.between(only.startUtc(), only.endUtc()).dividedBy(2)), zone);
        }
        return new Night(date, status, window.intervals().stream()
                .map(item -> new LocalInterval(local(item.startUtc(), zone), local(item.endUtc(), zone))).toList(), darkest);
    }

    private static String local(Instant instant, ZoneId zone) {
        return LOCAL.format(instant.atZone(zone));
    }

    /** One plain sentence for the source-based fallback answer. Empty when nothing is known. */
    static String sentence(Night night, boolean chinese) {
        return switch (night.status()) {
            case NEVER_DARK -> chinese ? "这一晚太阳始终没有低到让天空变暗，没有适合看极光的黑暗时段。"
                    : "The Sun never gets low enough for darkness on this night, so there is no dark period for aurora viewing.";
            case TWILIGHT_ONLY, DARK -> {
                String times = night.darkOrTwilightIntervals().stream().map(item -> item.start() + " – " + item.end())
                        .collect(java.util.stream.Collectors.joining("; "));
                String darkest = night.darkestLocalTime() == null ? ""
                        : chinese ? "，最暗约在 " + night.darkestLocalTime() : ", darkest around " + night.darkestLocalTime();
                yield night.status() == Status.DARK
                        ? (chinese ? "天黑时段（当地时间）：" : "Dark period, local time: ") + times + darkest + (chinese ? "。" : ".")
                        : (chinese ? "这一晚只有暮光，不会完全天黑（当地时间）：" : "Only twilight on this night, never fully dark, local time: ")
                            + times + darkest + (chinese ? "。" : ".");
            }
            case UNKNOWN -> "";
        };
    }
}
