package io.interviewcodi.backend.eval;

import static org.assertj.core.api.Assertions.assertThat;

import io.interviewcodi.backend.practice.client.AiGenerationException;
import io.interviewcodi.backend.practice.client.GeminiClient;
import io.interviewcodi.backend.practice.client.GeminiProperties;
import io.interviewcodi.backend.practice.client.LlmCall;
import io.interviewcodi.backend.practice.client.LlmResumeAnalyzer;
import io.interviewcodi.backend.practice.client.OpenAiClient;
import io.interviewcodi.backend.practice.client.OpenAiProperties;
import io.interviewcodi.backend.practice.client.ResumeAnalyzer.GeneratedAnalysis;
import io.interviewcodi.backend.practice.client.ResumeAnalyzer.GeneratedExperience;
import io.interviewcodi.backend.practice.client.ResumeAnalyzer.GeneratedResumeQuestion;
import io.interviewcodi.backend.practice.client.ResumeAnalyzer.ResumeAnalysisInput;
import io.interviewcodi.backend.practice.client.StructuredLlmClient;
import io.interviewcodi.backend.practice.domain.ContactMasker;
import io.interviewcodi.backend.practice.domain.GroundedExperience;
import io.interviewcodi.backend.practice.domain.GroundedExperience.GroundedQuestion;
import io.interviewcodi.backend.practice.domain.QuoteLocator;
import io.interviewcodi.backend.practice.service.ResumeAnalysisGrounding;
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
import java.util.function.Supplier;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * 이력서 분석(경험·질문 찾기)을 실제 LLM으로 평가한다. 일반 테스트에서 빠지고 {@code ./gradlew resumeEval}로만 돈다.
 * <p>
 * 실제 호출 전에는 계획(요청 수·유료 기준 최대 비용)만 출력한다. {@code -Deval.execute=true}가 있어야 호출한다.
 * 평가 이력서는 직접 만든 가상 이력서라 개인정보가 없다. 연락처도 가상 값이고, 서비스처럼 가린 뒤 보낸다.
 * <p>
 * 서비스와 같은 분석기({@link LlmResumeAnalyzer})와 인용문 대조({@link ResumeAnalysisGrounding})를 쓴다.
 * 지연을 끝까지 재려고 제한 시간은 서비스(30초)보다 길게 두고, 30초를 넘은 호출 수를 따로 센다.
 * <p>
 * 자동으로 경험·질문 수, 인용문 일치와 잘림, 인용문에 없는 수치, 첫 질문의 역할 표현, 물음표 수, 지연·토큰을 확인한다.
 * 질문의 전제·순서·의미 중복은 보고서({@code build/reports/resume-eval/})를 읽고 사람이 판정한다.
 */
@Tag("resume-eval")
class ResumeAnalysisAiEval {

    /** 1M 토큰당 [입력, 출력] 달러, 표준 등급. 2026-11-19 각 사 가격표. OpenAI 출력은 추론 토큰을 포함한다. */
    private static final Map<String, double[]> PRICES = Map.of(
            "gpt-6.1-terra", new double[] {1.00, 5.00},
            "gpt-6-luna", new double[] {0.10, 0.50},
            "gpt-6.2-sol", new double[] {2.00, 10.00},
            "gemini-3.8-flash", new double[] {1.50, 7.50},
            "gemini-3.1-flash-lite", new double[] {0.25, 1.50});
    /** 계획용 입력 상한 = 이력서 글자 수 + 지시문 몫. 한국어는 글자당 1토큰보다 적게 들어 넉넉한 값이다. */
    private static final long PROMPT_TOKENS = 2_500;
    /** {@link LlmResumeAnalyzer}의 출력 상한과 같다. */
    private static final long MAX_OUTPUT_TOKENS = 8_192;
    private static final long SERVICE_TIMEOUT_MILLIS = 30_000;
    private static final Pattern NUMBER = Pattern.compile("\\d+(?:[,.]\\d+)*");
    private static final Pattern ROLE = Pattern.compile("역할|맡|담당|기여|참여하신|관여|하신 (?:일|부분)");
    /** 인용문이 문장 끝(마침표·물음표·느낌표·닫는 괄호, 또는 '~다')에서 끝나는지. 줄 끝에서 잘린 인용문을 찾는다. */
    private static final Pattern SENTENCE_END = Pattern.compile("[.!?)\\]다]$");

    private static final List<String> MODELS = Arrays.stream(
            System.getProperty("eval.models", "gpt-6.1-terra").split(","))
            .map(String::strip).filter(model -> !model.isEmpty()).toList();
    private static final boolean EXECUTE = Boolean.parseBoolean(System.getProperty("eval.execute", "false"));
    private static final long DELAY_MILLIS = Long.parseLong(System.getProperty("eval.delayMs", "2000"));
    private static final String THINKING = System.getProperty("eval.thinkingLevel", "low");
    /** 같은 이력서를 몇 번 돌릴지. 지연 분포를 보려면 여러 번 돌린다. */
    private static final int REPEAT = Integer.parseInt(System.getProperty("eval.repeat", "1"));
    private static final int LIMIT = Integer.parseInt(System.getProperty("eval.limit", "0"));
    /** 이 ID의 이력서만 돌린다(쉼표로 여러 개). 비우면 모두. */
    private static final List<String> IDS = Arrays.stream(System.getProperty("eval.ids", "").split(","))
            .map(String::strip).filter(id -> !id.isEmpty()).toList();
    private static final long TIMEOUT_SECONDS = Long.parseLong(System.getProperty("eval.timeoutSeconds", "120"));

    record EvalResume(String id, String note, int expectedExperiences, boolean unclearRole, String content) {
    }

    record RunResult(int generatedQuestions, int matchedQuotes, int groundedQuestions, List<String> problems) {
    }

    @Test
    @DisplayName("이력서 분석을 실제 모델로 평가한다")
    void evaluate() throws Exception {
        List<EvalResume> resumes = loadResumes();
        int requests = MODELS.size() * resumes.size() * REPEAT;
        double maxCost = MODELS.stream().mapToDouble(model -> resumes.stream().mapToDouble(resume ->
                cost(model, maxInputTokens(resume), MAX_OUTPUT_TOKENS)).sum() * REPEAT).sum();
        System.out.printf("[계획] 모델 %s, 이력서 %d개 × %d회, 요청 %d건, 생각 깊이 %s, 요청 간격 %dms, 제한 시간 %ds%n",
                MODELS, resumes.size(), REPEAT, requests, THINKING, DELAY_MILLIS, TIMEOUT_SECONDS);
        System.out.printf("[계획] 유료 등급 기준 최대 비용(입력 이력서 글자 수+%,d토큰·출력 상한 %,d토큰 가정, 503·429 재시도 제외) $%.4f%n",
                PROMPT_TOKENS, MAX_OUTPUT_TOKENS, maxCost);
        if (!EXECUTE) {
            System.out.println("[계획] 실제 호출하려면 -Deval.execute=true 를 붙여 다시 실행한다.");
            return;
        }
        Path dir = Path.of("build/reports/resume-eval");
        Files.createDirectories(dir);
        for (String model : MODELS) {
            String report = evaluateModel(model, resumes);
            Path out = dir.resolve(model + "-" + THINKING + "-" + LlmResumeAnalyzer.PROMPT
                    + (IDS.isEmpty() ? "" : "-" + String.join("+", IDS)) + ".md");
            Files.writeString(out, report);
            System.out.println(report);
            System.out.println("[보고서] " + out.toAbsolutePath());
        }
    }

    private String evaluateModel(String model, List<EvalResume> resumes) throws Exception {
        List<LlmCall> calls = Collections.synchronizedList(new ArrayList<>());
        LlmResumeAnalyzer analyzer = new LlmResumeAnalyzer(clientFor(model, calls));
        StringBuilder detail = new StringBuilder();
        int runs = 0;
        int passed = 0;
        int generatedQuestions = 0;
        int matchedQuotes = 0;
        int groundedQuestions = 0;
        String generator = model;
        for (EvalResume resume : resumes) {
            String masked = ContactMasker.mask(resume.content());
            detail.append("\n## ").append(resume.id()).append(" — ").append(resume.note()).append("\n\n")
                    .append("기대 경험 수 ").append(resume.expectedExperiences())
                    .append(resume.unclearRole() ? ", 역할이 불분명한 이력서" : "").append("\n");
            for (int round = 1; round <= REPEAT; round++) {
                runs++;
                detail.append("\n### ").append(round).append("회차\n\n");
                try {
                    GeneratedAnalysis analysis = withRetry(() -> analyzer.analyze(new ResumeAnalysisInput(masked)));
                    generator = analysis.generator();
                    RunResult result = check(resume, masked, analysis, detail);
                    generatedQuestions += result.generatedQuestions();
                    matchedQuotes += result.matchedQuotes();
                    groundedQuestions += result.groundedQuestions();
                    passed += result.problems().isEmpty() ? 1 : 0;
                    detail.append("\n- 자동 검사: ")
                            .append(result.problems().isEmpty() ? "통과" : String.join(", ", result.problems()))
                            .append('\n');
                } catch (AiGenerationException ex) {
                    detail.append("- 생성 실패 ").append(ex.getErrorType()).append('\n');
                }
                Thread.sleep(DELAY_MILLIS);
            }
        }
        return summary(model, generator, resumes.size(), runs, passed, generatedQuestions, matchedQuotes,
                groundedQuestions, calls)
                + "\n# 이력서별 결과\n" + detail;
    }

    /** 서비스와 같은 기준으로 인용문을 대조하고, 버린 질문과 남은 질문을 모두 보고서에 적는다. */
    static RunResult check(EvalResume resume, String masked, GeneratedAnalysis analysis, StringBuilder detail) {
        List<String> problems = new ArrayList<>();
        int generated = 0;
        int matched = 0;
        for (GeneratedExperience experience : analysis.experiences()) {
            detail.append("- AI가 찾은 경험: **").append(experience.name()).append("** — ")
                    .append(experience.summary()).append('\n');
            if (experience.questions().isEmpty()) {
                problems.add(experience.name() + " 질문 없음");
            }
            for (GeneratedResumeQuestion question : experience.questions()) {
                generated++;
                Optional<String> quote = QuoteLocator.locate(masked, question.quote());
                if (quote.isPresent()) {
                    matched++;
                }
                detail.append("  - ").append(quote.isPresent() ? "" : "[버림: 인용문 불일치] ")
                        .append(question.content()).append('\n')
                        .append("    > ").append(oneLine(question.quote())).append('\n');
            }
        }
        List<GroundedExperience> grounded = ResumeAnalysisGrounding.ground(masked, analysis);
        int kept = grounded.stream().mapToInt(experience -> experience.questions().size()).sum();
        detail.append("- 저장될 결과: 경험 ").append(grounded.size()).append("개, 질문 ").append(kept).append("개\n");

        if (grounded.size() != resume.expectedExperiences()) {
            problems.add("경험 " + grounded.size() + "개(기대 " + resume.expectedExperiences() + ")");
        }
        if (matched < generated) {
            problems.add("인용문 불일치 " + (generated - matched) + "건");
        }
        if (kept < matched) {
            problems.add("인용문 일치 후 제외 " + (matched - kept) + "건(중복·형식·상한 확인)");
        }
        for (GroundedExperience experience : grounded) {
            if (resume.unclearRole() && !ROLE.matcher(experience.questions().getFirst().content()).find()) {
                problems.add(experience.name() + " 첫 질문에서 역할 확인 필요");
            }
            for (GroundedQuestion question : experience.questions()) {
                if (question.content().chars().filter(ch -> ch == '?').count() > 1) {
                    problems.add("물음표 둘 이상: " + question.content());
                }
                if (!SENTENCE_END.matcher(question.quote().strip()).find()) {
                    problems.add("문장 중간에서 잘린 인용문: " + oneLine(question.quote()));
                }
                List<String> invented = numbersNotIn(question.content(), question.quote());
                if (!invented.isEmpty()) {
                    problems.add("인용문에 없는 수치 " + invented + ": " + question.content());
                }
            }
        }
        return new RunResult(generated, matched, kept, problems);
    }

    /** 다른 프로젝트의 수치나 긴 숫자의 일부가 잘못 근거로 인정되지 않도록 해당 인용문의 수와 대조한다. */
    private static List<String> numbersNotIn(String question, String quote) {
        List<String> numbers = NUMBER.matcher(quote).results().map(MatchResult::group).toList();
        return NUMBER.matcher(question).results().map(MatchResult::group)
                .filter(number -> !numbers.contains(number)).distinct().toList();
    }

    private static <T> T withRetry(Supplier<T> call) throws InterruptedException {
        for (int attempt = 0; ; attempt++) {
            try {
                return call.get();
            } catch (AiGenerationException ex) {
                boolean transientError = ex.getErrorType().equals("HTTP_503") || ex.getErrorType().equals("HTTP_429");
                if (!transientError || attempt >= 2) {
                    throw ex;
                }
                Thread.sleep(10_000L * (attempt + 1));
            }
        }
    }

    private static StructuredLlmClient clientFor(String model, List<LlmCall> calls) throws IOException {
        Duration timeout = Duration.ofSeconds(TIMEOUT_SECONDS);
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

    private static String summary(String model, String generator, int resumes, int runs, int passed,
                                  int generatedQuestions, int matchedQuotes, int groundedQuestions, List<LlmCall> calls) {
        List<LlmCall> ok = calls.stream().filter(call -> call.status().equals("completed")).toList();
        List<Long> latencies = ok.stream().map(LlmCall::latencyMillis).sorted().toList();
        long overServiceTimeout = latencies.stream().filter(latency -> latency > SERVICE_TIMEOUT_MILLIS).count();
        double avgIn = ok.stream().mapToInt(LlmCall::inputTokens).average().orElse(0);
        double avgOut = ok.stream().mapToInt(LlmCall::outputTokens).average().orElse(0);
        double avgThought = ok.stream().mapToInt(LlmCall::thoughtTokens).average().orElse(0);
        int maxOut = ok.stream().mapToInt(call -> call.outputTokens()
                + (model.startsWith("gpt-") ? 0 : call.thoughtTokens())).max().orElse(0);
        double avgCost = cost(model, Math.round(avgIn),
                Math.round(model.startsWith("gpt-") ? avgOut : avgOut + avgThought));
        return """
                # %s 이력서 분석 평가 (%s)

                조건: 가상 이력서 %d개 × %d회, 생각 깊이 %s, 요청 간격 %dms, 순차 호출, 제한 시간 %ds. 생성기 %s.

                | 자동 검사 통과 | 인용문 일치 / 생성 질문 | 저장될 질문 | 성공 / 전체 호출 |
                | --- | --- | --- | --- |
                | %d / %d | %d / %d | %d | %d / %d |

                | 지연 p50 / p95 / 최대 | 30초 초과 | 평균 토큰 입력 / 출력 / 추론 | 최대 출력 | 유료 기준 호출당 평균 비용 |
                | --- | --- | --- | --- | --- |
                | %d / %d / %d ms | %d건 | %.0f / %.0f / %.0f | %d | $%.5f |

                오류: %s

                비용은 표준 등급 단가 기준이다. OpenAI는 출력 토큰(추론 포함), Gemini는 출력+생각 토큰으로 계산한다.

                ## 직접 검토할 항목

                - 각 질문이 같은 프로젝트의 인용문에서 확인할 수 있는 사실만 전제하는가?
                - 첫 질문이 불분명한 역할이나 핵심 판단, 수치의 측정 조건 등 가장 필요한 설명을 먼저 확인하는가?
                - 이미 설명한 내용은 되묻지 않고, 예외나 대안은 실제 경험과 가정을 구분하는가?
                - 질문마다 하나만 묻고, 앞 질문을 건너뛰어도 서로 다른 답을 할 수 있는가?
                """.formatted(model, Instant.now(), resumes, REPEAT, THINKING, DELAY_MILLIS, TIMEOUT_SECONDS,
                generator, passed, runs, matchedQuotes, generatedQuestions, groundedQuestions, ok.size(), calls.size(),
                percentile(latencies, 0.5), percentile(latencies, 0.95),
                latencies.isEmpty() ? 0 : latencies.getLast(), overServiceTimeout, avgIn, avgOut, avgThought, maxOut,
                avgCost, calls.stream().map(LlmCall::status).filter(status -> !status.equals("completed")).toList());
    }

    private static String oneLine(String value) {
        return value == null ? "" : value.replaceAll("\\s+", " ").strip();
    }

    private static long percentile(List<Long> sorted, double p) {
        if (sorted.isEmpty()) {
            return 0;
        }
        return sorted.get((int) Math.min(sorted.size() - 1, Math.ceil(p * sorted.size()) - 1));
    }

    private static long maxInputTokens(EvalResume resume) {
        return resume.content().codePointCount(0, resume.content().length()) + PROMPT_TOKENS;
    }

    private static double cost(String model, long inputTokens, long outputTokens) {
        double[] price = PRICES.getOrDefault(model, new double[] {0, 0});
        return (inputTokens * price[0] + outputTokens * price[1]) / 1_000_000;
    }

    private static List<EvalResume> loadResumes() throws IOException {
        try (InputStream in = ResumeAnalysisAiEval.class.getResourceAsStream("/eval/resume-analysis-v1.json")) {
            EvalResume[] resumes = JsonMapper.builder().build().readValue(in, EvalResume[].class);
            assertThat(resumes).isNotEmpty();
            List<EvalResume> all = Arrays.stream(resumes)
                    .filter(resume -> IDS.isEmpty() || IDS.contains(resume.id())).toList();
            return LIMIT > 0 ? all.subList(0, Math.min(LIMIT, all.size())) : all;
        }
    }

    /** 환경 변수, 없으면 저장소 루트·backend 폴더의 .env에서 키만 읽는다. 값은 출력하지 않는다. */
    private static String loadApiKey(String name) throws IOException {
        String fromEnv = System.getenv(name);
        if (fromEnv != null && !fromEnv.isBlank()) {
            return fromEnv.strip();
        }
        for (Path path : List.of(Path.of("../.env"), Path.of(".env"))) {
            if (!Files.exists(path)) {
                continue;
            }
            for (String line : Files.readAllLines(path)) {
                if (line.startsWith(name + "=") && line.length() > name.length() + 1) {
                    return line.substring(name.length() + 1).strip();
                }
            }
        }
        throw new IllegalStateException(name + "가 없습니다.");
    }
}
