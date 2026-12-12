package io.interviewcodi.backend.practice.client;

import io.interviewcodi.backend.practice.domain.InterviewStep;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 현재 답변의 피드백과 대화를 이어 가는 방법을 같은 요청에서 판단한다. */
public class LlmFeedbackGenerator implements FeedbackGenerator {

    static final String PROMPT = "feedback-v5";
    private static final String CS_PROMPT = "cs-feedback-v4";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Set<String> FOCUSES = Set.of("ACCURACY", "ANSWER", "EVIDENCE", "ORDER");
    private static final int MAX_OUTPUT_TOKENS = 2_048;
    private static final Map<String, Object> SCHEMA = Map.of(
            "type", "object",
            "properties", Map.of(
                    "observation", Map.of("type", "string", "description", "이번 답변에서 확인한 부분"),
                    "suggestion", nullableString("다음 답변에서 바꿔 볼 한 가지. 충분하면 null"),
                    "suggestionFocus", Map.of("type", List.of("string", "null"),
                            "enum", Arrays.asList("ACCURACY", "ANSWER", "EVIDENCE", "ORDER", null),
                            "description", "suggestion을 고른 기준. suggestion이 null이면 null"),
                    "previousReview", nullableString("직전 개선점을 보완했는지. 주어지지 않았으면 null"),
                    "nextStep", Map.of("type", "string", "enum",
                            Arrays.stream(InterviewStep.values()).map(Enum::name).toList()),
                    "priorEvidence", nullableString("CLARIFY_CHANGE일 때 이전 답변의 연속 구절, 그 외 null"),
                    "evidence", nullableString("CLARIFY_CHANGE일 때 이번 답변의 연속 구절, 그 외 null")),
            "required", List.of("observation", "suggestion", "suggestionFocus", "previousReview",
                    "nextStep", "priorEvidence", "evidence"),
            "additionalProperties", false);

    private static final String INTERVIEW_STEP = PromptLoader.load("interview-step-v2");
    private static final String PROJECT_INSTRUCTION = PromptLoader.load(PROMPT) + "\n" + INTERVIEW_STEP;
    private static final String CS_INSTRUCTION = PromptLoader.load(CS_PROMPT) + "\n" + INTERVIEW_STEP;

    private final StructuredLlmClient client;

    public LlmFeedbackGenerator(StructuredLlmClient client) {
        this.client = client;
    }

    @Override
    public GeneratedFeedback generate(FeedbackInput input) {
        boolean cs = input.csQuestion() != null;
        JsonNode json = client.generateJson("feedback", cs ? CS_INSTRUCTION : PROJECT_INSTRUCTION,
                JSON.writeValueAsString(input), "feedback", SCHEMA, MAX_OUTPUT_TOKENS);
        String observation = text(json, "observation");
        String suggestion = text(json, "suggestion");
        String focus = text(json, "suggestionFocus");
        String review = input.previousSuggestion() == null ? null : text(json, "previousReview");
        boolean consistent = (suggestion == null) == (focus == null) && (focus == null || FOCUSES.contains(focus));
        if (observation == null || !consistent) {
            throw new AiGenerationException("INVALID_OUTPUT", null);
        }
        InterviewStep step = nextStep(input, json, suggestion);
        return new GeneratedFeedback(observation, suggestion, focus, review,
                client.model() + "/" + (cs ? CS_PROMPT : PROMPT), step);
    }

    private static InterviewStep nextStep(FeedbackInput input, JsonNode json, String suggestion) {
        // 진행 추천이 불확실해도 유효한 피드백을 잃지 않고, 평소처럼 꼬리질문을 선택할 수 있게 한다.
        String step = text(json, "nextStep");
        if (InterviewStep.CLARIFY_CHANGE.name().equals(step)
                && AnswerEvidence.supportsChange(input.previousTurns(), text(json, "priorEvidence"), input.answer(),
                        text(json, "evidence"))) {
            return InterviewStep.CLARIFY_CHANGE;
        }
        if (InterviewStep.NEXT_TOPIC.name().equals(step) && suggestion == null) {
            return InterviewStep.NEXT_TOPIC;
        }
        return InterviewStep.PROBE;
    }

    private static Map<String, Object> nullableString(String description) {
        return Map.of("type", List.of("string", "null"), "description", description);
    }

    private static String text(JsonNode json, String field) {
        JsonNode node = json.path(field);
        if (node.isNull() || node.isMissingNode()) {
            return null;
        }
        String value = node.asString("").strip();
        return value.isEmpty() ? null : value;
    }
}
