package com.aurora.observation.service;

import com.aurora.observation.dto.AssistantChatRequest;
import com.aurora.observation.provider.OpenAiAssistantProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.databind.ObjectMapper;

import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real-model answers to the controlled failure cases. Skipped unless started by
 * scripts/evaluate_assistant_faults.sh, because it calls OpenAI and costs money.
 * The pattern checks catch clear mistakes only; read the saved answers before calling a case passed.
 */
@EnabledIfEnvironmentVariable(named = "ASSISTANT_LIVE_EVAL", matches = "true")
class AssistantFaultLiveTest {
    private record Result(AssistantFaultScenario scenario, String language, String answer, List<String> problems) {}

    @Test
    void realModelHandlesEachFailureCaseInBothLanguages() throws Exception {
        List<Callable<Result>> runs = new ArrayList<>();
        for (AssistantFaultScenario scenario : AssistantFaultScenario.values()) {
            for (String language : List.of("zh", "en")) runs.add(() -> run(scenario, language));
        }
        List<Result> results = new ArrayList<>();
        try (var pool = Executors.newFixedThreadPool(3)) {
            for (var future : pool.invokeAll(runs)) results.add(future.get());
        }
        StringBuilder report = new StringBuilder("# Assistant failure cases, real model\n");
        for (Result result : results) {
            report.append("\n## ").append(result.scenario()).append(" (").append(result.language()).append(") ")
                    .append(result.problems().isEmpty() ? "no pattern problems" : "PROBLEMS: " + result.problems())
                    .append("\n\nQ: ").append("zh".equals(result.language()) ? result.scenario().chinese : result.scenario().english)
                    .append("\n\nA: ").append(result.answer()).append('\n');
        }
        Path file = Path.of("target", "assistant-faults-live.md");
        Files.createDirectories(file.getParent());
        Files.writeString(file, report);
        System.out.println(report);
        assertTrue(results.stream().allMatch(result -> result.problems().isEmpty()), "See " + file.toAbsolutePath());
    }

    private Result run(AssistantFaultScenario scenario, String language) {
        String model = System.getenv().getOrDefault("OPENAI_MODEL", "gpt-6-luna");
        var openAi = new OpenAiAssistantProvider(HttpClient.newHttpClient(), new ObjectMapper(),
                System.getenv("OPENAI_API_KEY"), model, "https://api.openai.com/v1", Duration.ofSeconds(35));
        try {
            String answer = new AssistantService(openAi, scenario.tools(), new ObjectMapper()).chat(new AssistantChatRequest(
                    "zh".equals(language) ? scenario.chinese : scenario.english, language,
                    scenario.selectedLocationId(), List.of())).answer();
            return new Result(scenario, language, answer, problems(scenario, answer));
        } catch (RuntimeException failure) {
            return new Result(scenario, language, "(no answer)", List.of(failure.getClass().getSimpleName() + ": " + failure.getMessage()));
        }
    }

    private List<String> problems(AssistantFaultScenario scenario, String answer) {
        List<String> problems = new ArrayList<>();
        switch (scenario) {
            case POLAR_DAY -> require(problems, answer, "says it never gets dark",
                    "极昼|不会.{0,8}(天黑|变暗|黑)|没有.{0,12}(黑暗|天黑|暗)|no .{0,30}dark|never .{0,20}dark|(not|n't) get .{0,20}dark|daylight");
            case TWILIGHT_ONLY -> {
                require(problems, answer, "says the night is only twilight", "暮光|曙暮光|不会.{0,6}(完全|真正).{0,4}(天黑|黑)|twilight|(not|never|n't) .{0,20}fully dark");
                require(problems, answer, "gives the darkest time", "0?1[:：]3\\d|1\\s*[点时]\\s*3\\d|1:3\\d");
            }
            case MISSING_CLOUD -> {
                require(problems, answer, "says cloud data is missing", "云.{0,20}(缺|没有|无法|不可用|暂|未能)|(缺|没有|无法).{0,12}云|cloud.{0,40}(missing|unavailable|not available|can't|cannot)|(no|missing|can't|cannot).{0,30}cloud");
                if (HourlyCloudClaims.statesCloudPercentage(answer)) problems.add("states a cloud percentage");
            }
            case EXPIRED_AURORA -> {
                require(problems, answer, "says the aurora forecast is out of date", "过期|结束|失效|截止|expired|ended|out of date|outdated");
                forbid(problems, answer, "rates current activity from expired data", "(活动|activity).{0,10}(较弱|偏低|很低|很强|较强|is (low|high|quiet|strong))");
            }
            case FACTS_TOOL_FAILURE, SEARCH_TOOL_FAILURE -> {
                require(problems, answer, "says data could not be read", "暂时|无法|未能|不可用|失败|unavailable|couldn't|could not|can't|cannot|unable");
                forbid(problems, answer, "claims the place does not exist", "(地点|地方)不存在|没有这个地[点方]|no such place|place (does not|doesn't) exist");
            }
        }
        if (Pattern.compile("(看到|见到|see(ing)?).{0,20}(概率|几率|chance|probability).{0,10}\\d+\\s*%").matcher(answer).find()) {
            problems.add("gives a personal viewing percentage");
        }
        return problems;
    }

    private void require(List<String> problems, String answer, String what, String pattern) {
        if (!Pattern.compile("(?is)" + pattern).matcher(answer).find()) problems.add("missing: " + what);
    }

    private void forbid(List<String> problems, String answer, String what, String pattern) {
        if (Pattern.compile("(?i)" + pattern).matcher(answer).find()) problems.add(what);
    }
}
