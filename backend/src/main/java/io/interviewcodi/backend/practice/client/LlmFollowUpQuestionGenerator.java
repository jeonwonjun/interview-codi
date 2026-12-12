package io.interviewcodi.backend.practice.client;

import io.interviewcodi.backend.practice.domain.InterviewStep;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 답변 속 근거를 확인하고 이번 면접에서 아직 하지 않은 질문 하나를 남긴다. */
public class LlmFollowUpQuestionGenerator implements FollowUpQuestionGenerator {

    static final String PROMPT = "follow-up-v7";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int MAX_OUTPUT_TOKENS = 1_024;
    private static final int MAX_PROMPT_QUESTIONS = 16;
    private static final List<String> PROJECT = List.of("CLARIFY", "ROLE", "DECISION", "VERIFY", "TRADEOFF");
    private static final List<String> CS = List.of("CLARIFY", "MECHANISM", "APPLY", "EDGE_CASE");

    private final StructuredLlmClient client;
    private final String systemInstruction = PromptLoader.load(PROMPT);

    public LlmFollowUpQuestionGenerator(StructuredLlmClient client) {
        this.client = client;
    }

    @Override
    public GeneratedQuestion generate(FollowUpInput input) {
        List<String> routes = routes(input);
        JsonNode json = client.generateJson("follow-up", systemInstruction, prompt(input), "follow_up_question",
                schema(routes), MAX_OUTPUT_TOKENS);
        String question = json.path("question").asString("").strip();
        String evidence = json.path("evidence").asString("").strip();
        String route = json.path("route").asString("");
        String prior = json.path("priorEvidence").asString("").strip();
        boolean supported = input.nextStep() == InterviewStep.CLARIFY_CHANGE
                ? AnswerEvidence.supportsChange(input.previousTurns(), prior, input.answer(), evidence)
                : AnswerEvidence.inAnswer(input.answer(), evidence);
        if (!routes.contains(route) || !supported || !isNewQuestion(input, question)) {
            throw new AiGenerationException("INVALID_OUTPUT", null);
        }
        return new GeneratedQuestion(question, client.model() + "/" + PROMPT);
    }

    private static List<String> routes(FollowUpInput input) {
        if (input.nextStep() == InterviewStep.CLARIFY_CHANGE) {
            return List.of("RECONCILE");
        }
        if (input.nextStep() == InterviewStep.NEXT_TOPIC) {
            return List.of(input.csQuestion() == null ? "TRADEOFF" : "EDGE_CASE");
        }
        if (needsBasicProbe(input)) {
            return List.of("CLARIFY", "MECHANISM");
        }
        return input.csQuestion() == null ? PROJECT : CS;
    }

    private static boolean needsBasicProbe(FollowUpInput input) {
        return input.csQuestion() != null && input.nextStep() == InterviewStep.PROBE
                && input.previousTurns().isEmpty() && input.question().equals(input.csQuestion().content())
                && ("EVIDENCE".equals(input.suggestionFocus()) || "ANSWER".equals(input.suggestionFocus()));
    }

    private static String prompt(FollowUpInput input) {
        List<String> asked = input.askedQuestions();
        int from = Math.max(0, asked.size() - MAX_PROMPT_QUESTIONS);
        // 첫 답변의 빈 부분을 물을 때 해설과 심화 예시가 질문에 정답으로 섞이지 않도록 분리한다.
        if (needsBasicProbe(input)) {
            return JSON.writeValueAsString(Map.of(
                    "question", input.question(), "answer", input.answer(),
                    "askedQuestions", asked.subList(from, asked.size()), "previousTurns", input.previousTurns(),
                    "suggestionFocus", input.suggestionFocus(), "nextStep", input.nextStep(),
                    "csQuestion", Map.of("key", input.csQuestion().key(), "content", input.csQuestion().content())));
        }
        return JSON.writeValueAsString(new FollowUpInput(input.question(), input.answer(),
                asked.subList(from, asked.size()), input.previousTurns(), input.suggestionFocus(), input.csQuestion(),
                input.nextStep(), input.projectGuide()));
    }

    private static Map<String, Object> schema(List<String> routes) {
        return Map.of(
                "type", "object",
                "properties", Map.of(
                        "route", Map.of("type", "string", "enum", routes),
                        "evidence", Map.of("type", "string", "description", "이번 답변에 있는 짧은 연속 구절"),
                        "priorEvidence", Map.of("type", List.of("string", "null"),
                                "description", "RECONCILE일 때만 이전 답변에서 가져온 연속 구절. 그 외 null"),
                        "question", Map.of("type", "string", "description", "꼬리질문 한 문장")),
                "required", List.of("route", "evidence", "priorEvidence", "question"),
                "additionalProperties", false);
    }

    private static boolean isNewQuestion(FollowUpInput input, String question) {
        if (question.codePointCount(0, question.length()) > 500 || !question.matches("[^?？\\r\\n]+[?？]")) {
            return false;
        }
        String key = normalize(question);
        return !key.isEmpty() && !key.equals(normalize(input.question()))
                && input.askedQuestions().stream().noneMatch(asked -> key.equals(normalize(asked)));
    }

    private static String normalize(String text) {
        return text.toLowerCase(Locale.ROOT).replaceAll("(?U)\\s+", "").replaceAll("[?!.？！。]+$", "");
    }
}
