package io.interviewcodi.backend.practice.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** LLM으로 이력서의 경험과 질문을 찾는다. 프롬프트는 {@code prompts/resume-analysis-v3.md}. */
public class LlmResumeAnalyzer implements ResumeAnalyzer {

    public static final String PROMPT = "resume-analysis-v3";
    // 최대 경험 5개 × 질문 3개와 인용문. 추론 토큰도 출력 토큰에 포함된다.
    private static final int MAX_OUTPUT_TOKENS = 8_192;
    private static final Map<String, Object> QUESTION = Map.of(
            "type", "object",
            "properties", Map.of(
                    "content", Map.of("type", "string", "description", "면접 질문 한 문장"),
                    "quote", Map.of("type", "string", "description", "근거가 된 이력서 문장. 원문 그대로")),
            "required", List.of("content", "quote"),
            "additionalProperties", false);
    private static final Map<String, Object> EXPERIENCE = Map.of(
            "type", "object",
            "properties", Map.of(
                    "name", Map.of("type", "string"),
                    "summary", Map.of("type", "string"),
                    "questions", Map.of("type", "array", "items", QUESTION,
                            "description", "서로 다른 근거 또는 판단을 확인하는 독립적인 질문 1~3개를 우선순위대로")),
            "required", List.of("name", "summary", "questions"),
            "additionalProperties", false);
    private static final Map<String, Object> SCHEMA = Map.of(
            "type", "object",
            "properties", Map.of("experiences", Map.of("type", "array", "items", EXPERIENCE)),
            "required", List.of("experiences"),
            "additionalProperties", false);

    private final StructuredLlmClient client;
    private final String systemInstruction = PromptLoader.load(PROMPT);
    private final String generatorName;

    public LlmResumeAnalyzer(StructuredLlmClient client) {
        this.client = client;
        this.generatorName = client.model() + "/" + PROMPT;
    }

    @Override
    public GeneratedAnalysis analyze(ResumeAnalysisInput input) {
        String prompt = "이력서:\n" + input.maskedContent() + '\n';
        JsonNode json = client.generateJson("resume-analysis", systemInstruction, prompt, "resume_analysis", SCHEMA,
                MAX_OUTPUT_TOKENS);
        JsonNode experiences = json.path("experiences");
        if (!experiences.isArray()) {
            throw new AiGenerationException("INVALID_OUTPUT", null);
        }
        List<GeneratedExperience> result = new ArrayList<>();
        for (JsonNode experience : experiences) {
            List<GeneratedResumeQuestion> questions = new ArrayList<>();
            for (JsonNode question : experience.path("questions")) {
                questions.add(new GeneratedResumeQuestion(question.path("content").asString(""),
                        question.path("quote").asString("")));
            }
            result.add(new GeneratedExperience(experience.path("name").asString(""),
                    experience.path("summary").asString(""), questions));
        }
        return new GeneratedAnalysis(result, generatorName);
    }
}
