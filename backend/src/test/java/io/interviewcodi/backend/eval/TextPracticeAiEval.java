package io.interviewcodi.backend.eval;

import static org.assertj.core.api.Assertions.assertThat;

import io.interviewcodi.backend.practice.client.AiGenerationException;
import io.interviewcodi.backend.practice.client.FeedbackGenerator.FeedbackInput;
import io.interviewcodi.backend.practice.client.FeedbackGenerator.GeneratedFeedback;
import io.interviewcodi.backend.practice.client.FollowUpQuestionGenerator.FollowUpInput;
import io.interviewcodi.backend.practice.client.FollowUpQuestionGenerator.GeneratedQuestion;
import io.interviewcodi.backend.practice.client.FollowUpQuestionGenerator.Turn;
import io.interviewcodi.backend.practice.client.GeminiClient;
import io.interviewcodi.backend.practice.client.GeminiProperties;
import io.interviewcodi.backend.practice.client.LlmCall;
import io.interviewcodi.backend.practice.client.LlmFeedbackGenerator;
import io.interviewcodi.backend.practice.client.LlmFollowUpQuestionGenerator;
import io.interviewcodi.backend.practice.client.OpenAiClient;
import io.interviewcodi.backend.practice.client.OpenAiProperties;
import io.interviewcodi.backend.practice.client.StructuredLlmClient;
import io.interviewcodi.backend.practice.domain.CsQuestionCatalog;
import io.interviewcodi.backend.practice.domain.CsQuestionCatalog.Question;
import io.interviewcodi.backend.practice.domain.CsTopic;
import io.interviewcodi.backend.practice.domain.ExperienceQuestion;
import io.interviewcodi.backend.practice.domain.ExperienceQuestion.Guide;
import io.interviewcodi.backend.practice.domain.InterviewStep;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Function;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 텍스트 연습의 피드백·꼬리질문 생성을 실제 LLM(OpenAI·Gemini)으로 평가한다. 일반 테스트에서 빠지고 {@code ./gradlew aiEval}로만 돈다.
 * <p>
 * {@code -Deval.suite=depth}는 문항마다 부분·모호·응용 답변 세 개를 독립적으로 평가한다.
 * {@code -Deval.ids}와 {@code -Deval.limit}은 depth와 bank에서는 문항 단위, 기본 대화에서는 사례 단위로 적용한다.
 * 실제 호출 전에는 계획(요청 수·최대 출력 토큰·유료 기준 최대 비용)만 출력한다. {@code -Deval.execute=true}가 있어야 호출한다.
 * 키는 환경 변수나 저장소 루트 {@code .env}의 {@code OPENAI_API_KEY}·{@code GEMINI_API_KEY}에서 읽고, 화면·보고서에 남기지 않는다.
 * 평가 답변은 직접 만든 예시라 개인정보가 없으므로 무료 등급 키로 돌릴 수 있다.
 * <p>
 * 결과는 {@code build/reports/ai-eval/}에 모델별 보고서로 남긴다. 자동 검사는 형식·금지 표현·개선점 기준과 진행 방향을 보고,
 * 내용의 타당성(지어낸 사실이 없는지 등)은 보고서를 사람이 읽어 판정한다.
 */
@Tag("eval")
class TextPracticeAiEval {

    /**
     * 1M 토큰당 [입력, 출력] 달러, 표준 등급. 2026-11-19 각 사 가격표. Gemini 3.8 Flash는 2027-01-01 이후 가격.
     * OpenAI 출력 토큰은 추론 토큰을 포함하고, Gemini는 생각 토큰을 따로 센다.
     */
    private static final Map<String, double[]> PRICES = Map.of(
            "gpt-6.1-terra", new double[] {1.00, 5.00},
            "gpt-6-luna", new double[] {0.10, 0.50},
            "gpt-6.2-sol", new double[] {2.00, 10.00},
            "gemini-3.8-flash", new double[] {1.50, 7.50},
            "gemini-3.6-flash", new double[] {1.50, 7.50},
            "gemini-3.5-flash-lite", new double[] {0.30, 2.50},
            "gemini-3.1-flash-lite", new double[] {0.25, 1.50},
            "gemini-4-hydrogen", new double[] {1.50, 7.50});
    private static final int FEEDBACK_MAX_OUTPUT = 2_048;
    private static final int FOLLOW_UP_MAX_OUTPUT = 1_024;
    private static final int INPUT_PER_REQUEST = 4_000;
    private static final int MAX_RETRIES = 2;
    private static final Pattern FORBIDDEN = Pattern.compile("점수|등급|합격|불합격|\\d+\\s*점|/\\s*10|만점");

    private static final List<String> MODELS = Arrays.stream(
            System.getProperty("eval.models", "gpt-6.1-terra,gpt-6-luna").split(","))
            .map(String::strip).filter(model -> !model.isEmpty()).toList();
    private static final boolean EXECUTE = Boolean.parseBoolean(System.getProperty("eval.execute", "false"));
    private static final long DELAY_MILLIS = Long.parseLong(System.getProperty("eval.delayMs", "4000"));
    private static final int WORKERS = Integer.getInteger("eval.workers", 1);
    /** 생각·추론 깊이. Gemini thinking_level, OpenAI reasoning.effort에 그대로 쓴다. */
    private static final String THINKING = System.getProperty("eval.thinkingLevel", "low");
    /** 앞에서부터 몇 개만 돌릴지. 첫 호출로 응답 형식을 확인할 때 1로 둔다. */
    private static final int LIMIT = Integer.parseInt(System.getProperty("eval.limit", "0"));

    record EvalCase(String id, String note, String question, String answer, String previousSuggestion,
                    List<String> expectedFocus, CsTopic csTopic, String csKey, List<Turn> previousTurns,
                    InterviewStep expectedNextStep, String expectedRoute) {

        EvalCase {
            previousTurns = previousTurns == null ? List.of() : previousTurns;
            if (question == null) {
                question = CsQuestionCatalog.find(csTopic, csKey).orElseThrow().content();
            }
        }

        Question csQuestion() {
            return csTopic == null ? null : CsQuestionCatalog.find(csTopic, csKey).orElseThrow();
        }

        Guide projectGuide() {
            String base = previousTurns.isEmpty() ? question : previousTurns.getFirst().question();
            return Arrays.stream(ExperienceQuestion.values()).filter(preset -> preset.content().equals(base))
                    .map(ExperienceQuestion::guide).findFirst().orElse(null);
        }

        FeedbackInput feedbackInput() {
            return new FeedbackInput(question, answer, previousSuggestion, csQuestion(), previousTurns, projectGuide());
        }

        FollowUpInput followUp(GeneratedFeedback feedback) {
            List<String> asked = new ArrayList<>();
            previousTurns.forEach(turn -> asked.add(turn.question()));
            asked.add(question);
            return new FollowUpInput(question, answer, asked, previousTurns, feedback.suggestionFocus(),
                    csQuestion(), feedback.nextStep(), projectGuide());
        }
    }

    /** 가상 답변의 보고서에는 서비스의 검증을 통과하기 전 모델이 제안한 진행 방향과 근거도 남긴다. */
    private static final class ReviewClient implements StructuredLlmClient {

        private final StructuredLlmClient delegate;
        private final StringBuilder detail;
        private String route;

        private ReviewClient(StructuredLlmClient delegate, StringBuilder detail) {
            this.delegate = delegate;
            this.detail = detail;
        }

        @Override
        public JsonNode generateJson(String purpose, String instructions, String input, String schemaName,
                                     Map<String, Object> schema, int maxOutputTokens) {
            JsonNode result = delegate.generateJson(purpose, instructions, input, schemaName, schema, maxOutputTokens);
            if (purpose.equals("feedback")) {
                detail.append("- 모델이 제안한 진행 방향은 ").append(result.path("nextStep").asString("")).append('\n');
            } else {
                route = result.path("route").asString("");
                detail.append("- 모델이 선택한 질문 관점은 ").append(route).append('\n');
            }
            appendEvidence("이전", result.path("priorEvidence"));
            appendEvidence("이번", result.path("evidence"));
            return result;
        }

        private void appendEvidence(String source, JsonNode value) {
            if (value.isString() && !value.asString().isBlank()) {
                detail.append("- ").append(source).append(" 답변에서 고른 근거 “").append(value.asString()).append("”\n");
            }
        }

        @Override
        public String model() {
            return delegate.model();
        }
    }

    @Test
    @DisplayName("피드백·꼬리질문 생성을 실제 모델로 평가한다")
    void evaluate() throws Exception {
        assertThat(MODELS).isNotEmpty().doesNotHaveDuplicates();
        assertThat(LIMIT).isNotNegative();
        assertThat(DELAY_MILLIS).isNotNegative();
        String suite = System.getProperty("eval.suite", "conversation");
        if (suite.equals("bank")) {
            QuestionBankEval.evaluate(MODELS, EXECUTE, LIMIT, DELAY_MILLIS);
            return;
        }
        assertThat(WORKERS).isBetween(1, 8);
        assertThat(suite).isIn("conversation", "depth");
        List<EvalCase> cases = suite.equals("depth")
                ? AnswerDepthCases.load(System.getProperty("eval.ids", ""), LIMIT) : loadCases();
        System.out.printf("[계획] %s 평가, 작업자 %d개, 가상 답변 %d개%n", suite, WORKERS, cases.size());
        long csCases = cases.stream().filter(item -> item.csQuestion() != null).count();
        int requests = MODELS.size() * cases.size() * 2;
        long input = cases.size() * 2L * INPUT_PER_REQUEST;
        long output = cases.size() * (long) (FEEDBACK_MAX_OUTPUT + FOLLOW_UP_MAX_OUTPUT);
        double maxCost = MODELS.stream().mapToDouble(model -> cost(model, input, output)).sum();
        System.out.printf("[계획] 모델 %s, 프로젝트 %d개·CS %d개, 재시도 전 최대 %d건, 생각 깊이 %s, 요청 간격 %dms%n",
                MODELS, cases.size() - csCases, csCases, requests, THINKING, DELAY_MILLIS);
        System.out.printf("[계획] 요청당 입력 %,d토큰, 출력 상한 피드백 %,d·꼬리질문 %,d토큰 가정. "
                        + "유료 등급 기준 $%.4f, 모든 요청이 %d번 재시도할 경우 %d건에 $%.4f%n",
                INPUT_PER_REQUEST, FEEDBACK_MAX_OUTPUT, FOLLOW_UP_MAX_OUTPUT, maxCost, MAX_RETRIES,
                requests * (MAX_RETRIES + 1), maxCost * (MAX_RETRIES + 1));
        if (!EXECUTE) {
            System.out.println("[계획] 실제 호출하려면 -Deval.execute=true 를 붙여 다시 실행한다.");
            return;
        }
        Path dir = Path.of("build/reports/ai-eval", Instant.now().toString().replace(':', '-'));
        Files.createDirectories(dir);
        for (String model : MODELS) {
            String report = evaluateModel(model, cases);
            Path out = dir.resolve(model + "-" + THINKING + ".md");
            Files.writeString(out, report);
            System.out.println(report);
            System.out.println("[보고서] " + out.toAbsolutePath());
        }
    }

    private String evaluateModel(String model, List<EvalCase> cases) throws Exception {
        List<LlmCall> calls = Collections.synchronizedList(new ArrayList<>());
        var delegate = clientFor(model, calls);
        List<CaseResult> results = runCases(cases, delegate, WORKERS, DELAY_MILLIS);
        int feedbackPass = (int) results.stream().filter(CaseResult::feedbackPass).count();
        int followUpCases = (int) results.stream().filter(CaseResult::followUpRequested).count();
        int followUpPass = (int) results.stream().filter(CaseResult::followUpPass).count();
        StringBuilder report = new StringBuilder(summary(model, cases.size(), feedbackPass, followUpCases,
                followUpPass, calls));
        if (System.getProperty("eval.suite", "").equals("depth")) {
            report.append(AnswerDepthCases.summary(results));
        }
        report.append("\n## 사례별 결과\n");
        results.forEach(result -> report.append(result.detail()));
        return report.toString();
    }

    static List<CaseResult> runCases(List<EvalCase> cases, StructuredLlmClient delegate, int workers, long delay)
            throws InterruptedException, ExecutionException {
        List<Future<CaseResult>> pending = new ArrayList<>();
        try (var executor = Executors.newFixedThreadPool(workers)) {
            var completed = new ExecutorCompletionService<CaseResult>(executor);
            try {
                for (EvalCase example : cases) {
                    if (pending.size() >= workers) {
                        completed.take().get();
                    }
                    pending.add(completed.submit(() -> evaluateCase(example, delegate, delay)));
                }
                for (int i = 0; i < Math.min(workers, cases.size()); i++) {
                    completed.take().get();
                }
                return pending.stream().map(Future::resultNow).toList();
            } finally {
                executor.shutdownNow();
            }
        }
    }

    record CaseResult(String id, boolean feedbackPass, boolean followUpRequested, boolean followUpPass, String detail) {
    }

    static CaseResult evaluateCase(EvalCase evalCase, StructuredLlmClient delegate, long delay)
            throws InterruptedException {
        StringBuilder detail = new StringBuilder();
        ReviewClient client = new ReviewClient(delegate, detail);
        LlmFeedbackGenerator feedbackGenerator = new LlmFeedbackGenerator(client);
        LlmFollowUpQuestionGenerator followUpGenerator = new LlmFollowUpQuestionGenerator(client);

        detail.append("\n### ").append(evalCase.id()).append("\n\n")
                .append("- 직접 확인할 점: ").append(evalCase.note()).append('\n');
        if (evalCase.csQuestion() != null) {
            detail.append("- 기본 개념: ").append(evalCase.csQuestion().key()).append(" — ")
                    .append(evalCase.csQuestion().checkpoints()).append('\n');
        }
        for (Turn turn : evalCase.previousTurns()) {
            detail.append("- 이전 문답: ").append(turn.question()).append(" → ").append(turn.answer()).append('\n');
        }
        detail.append("- 질문: ").append(evalCase.question()).append('\n')
                .append("- 답변: ").append(evalCase.answer()).append('\n');
        if (evalCase.previousSuggestion() != null) {
            detail.append("- 직전 개선점: ").append(evalCase.previousSuggestion()).append('\n');
        }
        detail.append("- 기대 기준: ").append(evalCase.expectedFocus()).append('\n');
        if (evalCase.expectedNextStep() != null) {
            detail.append("- 기대한 진행 방향은 ").append(evalCase.expectedNextStep()).append('\n');
        }
        if (evalCase.expectedRoute() != null) {
            detail.append("- 기대한 질문 관점은 ").append(evalCase.expectedRoute()).append('\n');
        }
        detail.append('\n');
        List<String> problems = new ArrayList<>();
        GeneratedFeedback feedback = null;
        try {
            feedback = withRetry(() -> feedbackGenerator.generate(evalCase.feedbackInput()));
            problems.addAll(checkFeedback(evalCase, feedback));
            detail.append("**피드백** `").append(feedback.generator()).append("` ")
                    .append(feedback.suggestionFocus()).append("\n\n")
                    .append("- 검증 후 적용한 진행 방향은 ").append(feedback.nextStep()).append('\n')
                    .append("- 관찰: ").append(feedback.observation()).append('\n')
                    .append("- 바꿔 볼 한 가지: ").append(feedback.suggestion()).append('\n');
            if (feedback.previousReview() != null) {
                detail.append("- 지난 개선점: ").append(feedback.previousReview()).append('\n');
            }
        } catch (AiGenerationException ex) {
            problems.add("생성 실패 " + ex.getErrorType());
        }
        detail.append("- 자동 검사: ").append(problems.isEmpty() ? "통과" : String.join(", ", problems)).append("\n\n");
        Thread.sleep(delay);

        if (feedback == null) {
            detail.append("피드백이 없어 꼬리질문을 요청하지 않았다.\n");
            return new CaseResult(evalCase.id(), false, false, false, detail.toString());
        }
        if (feedback.nextStep() == InterviewStep.NEXT_TOPIC) {
            detail.append("다음 주제를 추천받은 사용자가 같은 주제의 심화 질문을 선택했다고 가정한다.\n\n");
        }
        List<String> followUpProblems = new ArrayList<>();
        try {
            FollowUpInput input = evalCase.followUp(feedback);
            GeneratedQuestion question = withRetry(() -> followUpGenerator.generate(input));
            followUpProblems.addAll(checkFollowUp(evalCase, question.content(), client.route));
            detail.append("**꼬리질문** `").append(question.generator()).append("` ")
                    .append(question.content()).append('\n');
        } catch (AiGenerationException ex) {
            followUpProblems.add("생성 실패 " + ex.getErrorType());
        }
        detail.append("- 자동 검사: ")
                .append(followUpProblems.isEmpty() ? "통과" : String.join(", ", followUpProblems)).append('\n');
        Thread.sleep(delay);
        return new CaseResult(evalCase.id(), problems.isEmpty(), true, followUpProblems.isEmpty(), detail.toString());
    }

    /**
     * 서버 쪽 일시 오류(503 수요 급증, 429 한도)는 품질과 따로 보려고 10초·20초 간격으로 두 번까지 다시 시도한다.
     * 다시 시도한 호출도 보고서의 오류 목록과 성공률에 그대로 남는다(가용성 지표).
     */
    private static <T> T withRetry(java.util.function.Supplier<T> call) throws InterruptedException {
        for (int attempt = 0; ; attempt++) {
            try {
                return call.get();
            } catch (AiGenerationException ex) {
                boolean transientError = ex.getErrorType().equals("HTTP_503") || ex.getErrorType().equals("HTTP_429");
                if (!transientError || attempt >= MAX_RETRIES) {
                    throw ex;
                }
                Thread.sleep(10_000L * (attempt + 1));
            }
        }
    }

    /** 모델 이름으로 제공자를 고른다. 서비스와 같은 {@link StructuredLlmClient} 구현을 쓴다. */
    static StructuredLlmClient clientFor(String model, List<LlmCall> calls) throws IOException {
        Duration timeout = Duration.ofSeconds(30);
        if (model.startsWith("gpt-")) {
            return new OpenAiClient(new OpenAiProperties(loadApiKey("OPENAI_API_KEY"), model, THINKING,
                    URI.create("https://api.openai.com"), timeout), calls::add);
        }
        if (model.startsWith("gemini-")) {
            return new GeminiClient(new GeminiProperties(loadApiKey("GEMINI_API_KEY"), model, THINKING,
                    URI.create("https://generativelanguage.googleapis.com"), timeout), calls::add);
        }
        throw new IllegalArgumentException("알 수 없는 모델 제공자: " + model);
    }

    private static List<String> checkFeedback(EvalCase evalCase, GeneratedFeedback feedback) {
        List<String> problems = new ArrayList<>();
        if (!evalCase.expectedFocus().contains(feedback.suggestionFocus())) {
            problems.add("기준 " + feedback.suggestionFocus() + " (기대 " + evalCase.expectedFocus() + ")");
        }
        if (evalCase.expectedNextStep() != null && evalCase.expectedNextStep() != feedback.nextStep()) {
            problems.add("진행 방향 " + feedback.nextStep() + " (기대 " + evalCase.expectedNextStep() + ")");
        }
        String all = feedback.observation() + " " + feedback.suggestion() + " " + feedback.previousReview();
        if (FORBIDDEN.matcher(all).find()) {
            problems.add("평가 표현 사용");
        }
        if ((evalCase.previousSuggestion() != null) != (feedback.previousReview() != null)) {
            problems.add("재답변 확인 " + (feedback.previousReview() == null ? "누락" : "불필요"));
        }
        if (feedback.suggestion() != null && sentences(feedback.suggestion()) > 2) {
            problems.add("개선점이 2문장 초과");
        }
        return problems;
    }

    private static List<String> checkFollowUp(EvalCase evalCase, String question, String route) {
        List<String> problems = new ArrayList<>();
        if (evalCase.expectedRoute() != null && !evalCase.expectedRoute().equals(route)) {
            problems.add("질문 관점 " + route + " (기대 " + evalCase.expectedRoute() + ")");
        }
        if (question.chars().filter(ch -> ch == '?').count() > 1) {
            problems.add("질문이 둘 이상");
        }
        if (question.strip().equals(evalCase.question().strip())) {
            problems.add("같은 질문 반복");
        }
        if (question.length() > 120) {
            problems.add("120자 초과");
        }
        return problems;
    }

    private static int sentences(String text) {
        return (int) Arrays.stream(text.split("[.!?]\\s*")).filter(part -> !part.isBlank()).count();
    }

    private static String summary(String model, int cases, int feedbackPass, int followUpCases, int followUpPass,
                                  List<LlmCall> calls) {
        StringBuilder table = new StringBuilder();
        for (String purpose : List.of("feedback", "follow-up")) {
            List<LlmCall> ok = calls.stream()
                    .filter(call -> call.purpose().equals(purpose) && call.status().equals("completed")).toList();
            List<Long> latencies = ok.stream().map(LlmCall::latencyMillis).sorted().toList();
            double avgIn = ok.stream().mapToInt(LlmCall::inputTokens).average().orElse(0);
            double avgOut = ok.stream().mapToInt(LlmCall::outputTokens).average().orElse(0);
            double avgThought = ok.stream().mapToInt(LlmCall::thoughtTokens).average().orElse(0);
            long failed = calls.stream().filter(call -> call.purpose().equals(purpose)
                    && !call.status().equals("completed")).count();
            long billableOutput = Math.round(model.startsWith("gpt-") ? avgOut : avgOut + avgThought);
            table.append("| %s | %d / %d | %d / %d / %d ms | %.0f / %.0f / %.0f | $%.5f |%n".formatted(purpose,
                    ok.size(), ok.size() + failed, percentile(latencies, 0.5), percentile(latencies, 0.95),
                    latencies.isEmpty() ? 0 : latencies.getLast(), avgIn, avgOut, avgThought,
                    cost(model, Math.round(avgIn), billableOutput)));
        }
        var errors = calls.stream().map(LlmCall::status).filter(status -> !status.equals("completed")).toList();
        return """
                # %s 평가 (%s)

                예시 %d개를 생각 깊이 %s, 작업자 %d개, 작업자별 요청 간격 %dms로 평가했다. 실제 생성기 버전은 사례별로 표시한다.
                피드백 생성에 성공한 사례만 꼬리질문을 요청했다. 진행 방향은 기대값을 지정한 사례에서만 검증 후 적용한 값과 비교했다.
                꼬리질문은 형식과 지정한 사례의 관점을 확인했다. 설명이 실제로 달라졌는지와 질문이 적절한지는 문답과 두 근거를 함께 읽고 판단한다.

                | 자동 검사 통과 | 피드백 %d / %d | 꼬리질문 %d / %d |
                | --- | --- | --- |

                | 작업 | 성공 / 전체 | 지연 p50 / p95 / 최대 | 평균 토큰 입력 / 출력 / 생각 | 유료 기준 호출당 비용 |
                | --- | --- | --- | --- | --- |
                %s
                오류: %s

                비용은 표준 등급 단가 기준이다. OpenAI는 출력 토큰(추론 포함), Gemini는 출력+생각 토큰으로 계산한다.
                """.formatted(model, Instant.now(), cases, THINKING, WORKERS, DELAY_MILLIS, feedbackPass, cases,
                followUpPass, followUpCases, table, errors);
    }

    private static long percentile(List<Long> sorted, double p) {
        if (sorted.isEmpty()) {
            return 0;
        }
        return sorted.get((int) Math.min(sorted.size() - 1, Math.ceil(p * sorted.size()) - 1));
    }

    static double cost(String model, long inputTokens, long outputTokens) {
        double[] price = PRICES.get(model);
        if (price == null) {
            throw new IllegalArgumentException("평가 비용을 계산할 모델 단가가 없습니다. " + model);
        }
        return (inputTokens * price[0] + outputTokens * price[1]) / 1_000_000;
    }

    private static List<EvalCase> loadCases() throws IOException {
        List<EvalCase> all = new ArrayList<>();
        for (String fixture : List.of("text-practice-v1", "text-practice-conversation-v1",
                "text-practice-topics-v1")) {
            try (InputStream in = TextPracticeAiEval.class.getResourceAsStream("/eval/" + fixture + ".json")) {
                EvalCase[] cases = JsonMapper.builder().build().readValue(in, EvalCase[].class);
                assertThat(cases).isNotEmpty();
                all.addAll(List.of(cases));
            }
        }
        return select(all, EvalCase::id, System.getProperty("eval.ids", ""), LIMIT);
    }

    /** 모든 평가에서 지정한 ID를 전부 확인한 뒤 개수 제한을 적용한다. */
    static <T> List<T> select(List<T> items, Function<T, String> id, String ids, int limit) {
        assertThat(items).extracting(id).doesNotHaveDuplicates();
        if (!ids.isBlank()) {
            List<String> selected = Arrays.stream(ids.split(",", -1)).map(String::strip).toList();
            items = items.stream().filter(item -> selected.contains(id.apply(item))).toList();
            assertThat(items).extracting(id).containsExactlyInAnyOrderElementsOf(selected);
        }
        return limit > 0 ? items.subList(0, Math.min(limit, items.size())) : items;
    }

    /** 환경 변수, 없으면 저장소 루트·backend 폴더의 .env에서 키만 읽는다. 값은 출력하지 않는다. */
    private static String loadApiKey(String name) throws IOException {
        return findApiKey(name).orElseThrow(() -> new IllegalStateException(name + "가 없습니다."));
    }

    private static Optional<String> findApiKey(String name) throws IOException {
        String fromEnv = System.getenv(name);
        if (fromEnv != null && !fromEnv.isBlank()) {
            return Optional.of(fromEnv.strip());
        }
        for (Path path : List.of(Path.of("../.env"), Path.of(".env"))) {
            if (!Files.exists(path)) {
                continue;
            }
            for (String line : Files.readAllLines(path)) {
                if (line.startsWith(name + "=") && line.length() > name.length() + 1) {
                    return Optional.of(line.substring(name.length() + 1).strip());
                }
            }
        }
        return Optional.empty();
    }
}
