package io.interviewcodi.backend.practice.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.interviewcodi.backend.practice.client.FeedbackGenerator.FeedbackInput;
import io.interviewcodi.backend.practice.client.FollowUpQuestionGenerator.FollowUpInput;
import io.interviewcodi.backend.practice.client.FollowUpQuestionGenerator.Turn;
import io.interviewcodi.backend.practice.domain.CsQuestionCatalog;
import io.interviewcodi.backend.practice.domain.CsQuestionCatalog.Question;
import io.interviewcodi.backend.practice.domain.CsTopic;
import io.interviewcodi.backend.practice.domain.InterviewStep;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class AdaptiveInterviewTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Question INDEX = CsQuestionCatalog.find(CsTopic.DATABASE, "cs.database.index").orElseThrow();
    private static final String ANSWER = "읽는 범위가 줄어들어요.";
    private static final String QUESTION = "거의 모든 행이 일치하면 조회 비용은 어떻게 달라질까요?";
    private final Client client = new Client();
    private final LlmFollowUpQuestionGenerator generator = new LlmFollowUpQuestionGenerator(client);

    @Test
    @DisplayName("CS 면접은 이전 설명, 현재 피드백의 기준, 출발 개념을 한 요청에 담는다")
    void includesContext() {
        client.respond("APPLY", "읽는 범위", QUESTION);

        var result = generator.generate(csInput());

        assertThat(result.content()).isEqualTo(QUESTION);
        assertThat(result.generator()).isEqualTo("model/follow-up-v7");
        assertThat(client.input).contains("인덱스", "이전 설명", "EVIDENCE", INDEX.checkpoints().getFirst());
        assertThat(client.routes()).contains("APPLY", "MECHANISM", "EDGE_CASE").doesNotContain("ROLE");
    }

    @Test
    @DisplayName("CS 첫 답변이 불완전하면 해설과 예시를 숨기고 뜻이나 동작 원리만 묻는다")
    void withholdsSolutionsForIncompleteAnswers() {
        for (String focus : List.of("EVIDENCE", "ANSWER")) {
            var input = new FollowUpInput(INDEX.content(), ANSWER, List.of(INDEX.content()), List.of(), focus,
                    INDEX, InterviewStep.PROBE);
            client.respond("MECHANISM", "범위", "살펴볼 범위를 어떻게 좁힐 수 있을까요?");

            generator.generate(input);

            assertThat(client.input).contains(INDEX.content(), INDEX.key(), ANSWER, focus)
                    .doesNotContain("checkpoints", "misconception", "probe", INDEX.checkpoints().getFirst(),
                            INDEX.probe(), INDEX.misconception());
            assertThat(client.routes()).contains("CLARIFY", "MECHANISM").doesNotContain("APPLY", "EDGE_CASE");
            client.respond("EDGE_CASE", "범위", QUESTION);
            assertThatThrownBy(() -> generator.generate(input)).isInstanceOf(AiGenerationException.class);
        }
    }

    @Test
    @DisplayName("오개념을 바로잡을 때와 기본 설명을 마친 뒤에는 문항 기준을 계속 참고한다")
    void retainsReferenceWhenUseful() {
        var mistake = new FollowUpInput(INDEX.content(), "항상 빨라요.", List.of(), List.of(), "ACCURACY",
                INDEX, InterviewStep.PROBE);
        client.respond("CLARIFY", "항상", QUESTION);
        generator.generate(mistake);
        assertThat(client.input).contains(INDEX.misconception());

        var correct = new FollowUpInput(INDEX.content(), ANSWER, List.of(), List.of(), null, INDEX,
                InterviewStep.PROBE);
        client.respond("APPLY", "범위", "주문 번호를 하나 찾을 때는 어떤 순서로 읽을까요?");
        generator.generate(correct);
        assertThat(client.input).contains(INDEX.checkpoints().getFirst(), INDEX.probe());
    }

    @Test
    @DisplayName("이전 답변에만 있는 내용을 이번 답변의 근거로 내면 버린다")
    void requiresCurrentEvidence() {
        client.respond("APPLY", "이전 설명", QUESTION);

        assertThatThrownBy(() -> generator.generate(csInput())).isInstanceOf(AiGenerationException.class);
    }

    @Test
    @DisplayName("같은 질문, 여러 질문, 면접 종류에 맞지 않는 관점은 채택하지 않는다")
    void rejectsInvalidRoutesAndRepeats() {
        client.respond("MECHANISM", "범위", "왜   빠른가요？");
        assertThatThrownBy(() -> generator.generate(csInput())).isInstanceOf(AiGenerationException.class);
        client.respond("APPLY", "범위", "어떤 경우인가요? 왜 그런가요?");
        assertThatThrownBy(() -> generator.generate(csInput())).isInstanceOf(AiGenerationException.class);
        client.respond("ROLE", "범위", "어떤 기능을 담당하셨나요?");
        assertThatThrownBy(() -> generator.generate(csInput())).isInstanceOf(AiGenerationException.class);
    }

    @Test
    @DisplayName("프로젝트 성과의 측정 근거를 묻고 CS의 개념 기준은 섞지 않는다")
    void projectVerification() {
        String question = "응답 시간은 어떤 조건에서 비교하셨나요?";
        client.respond("VERIFY", "100ms", question);
        var input = new FollowUpInput("어떤 결과가 있었나요?", "응답 시간이 100ms 줄었습니다.", List.of());

        assertThat(generator.generate(input).content()).isEqualTo(question);
        assertThat(client.routes()).contains("VERIFY", "DECISION").doesNotContain("MECHANISM");
    }

    @Test
    @DisplayName("CS 피드백은 기술 개념을 기준으로 삼되 직전 개선점을 전달한다")
    void feedbackForCs() {
        client.output = JSON.readTree("""
                {"observation":"탐색 범위를 설명했어요.","suggestion":null,"suggestionFocus":null,
                 "previousReview":"원리를 덧붙였어요.", "nextStep":"PROBE","evidence":null,"priorEvidence":null}
                """);

        var result = new LlmFeedbackGenerator(client).generate(new FeedbackInput("왜 빠른가요?", ANSWER,
                "탐색 원리를 말해 보세요.", INDEX, List.of()));

        assertThat(client.input).contains(INDEX.content(), INDEX.checkpoints().getLast(), "탐색 원리를 말해 보세요.");
        assertThat(client.instructions).contains("CS 면접");
        assertThat(result.previousReview()).isEqualTo("원리를 덧붙였어요.");
        assertThat(result.generator()).endsWith("/cs-feedback-v4");
    }

    @Test
    @DisplayName("지금과 앞선 답변의 구절이 모두 있을 때만 설명이 달라진 지점을 확인한다")
    void comparesTwoAnswers() {
        var input = new FeedbackInput("설계는 누가 했나요?", "동료가 설계했습니다.", null, null,
                List.of(new Turn("맡은 일은 무엇인가요?", "API를 제가 설계했습니다.")));
        var feedback = new LlmFeedbackGenerator(client);

        client.change("제가 설계", "동료가 설계");
        assertThat(feedback.generate(input).nextStep()).isEqualTo(InterviewStep.CLARIFY_CHANGE);
        assertThat(client.input).contains("API를 제가 설계했습니다.", "동료가 설계했습니다.");
        assertThat(client.instructions).contains("명시적인 정정", "이전 문답 수");

        client.change("맡은 일", "동료가 설계");
        assertThat(feedback.generate(input).nextStep()).isEqualTo(InterviewStep.PROBE);
        client.change("제가 설계", "두 명이 설계");
        assertThat(feedback.generate(input).nextStep()).isEqualTo(InterviewStep.PROBE);
        client.change("설계", "설계");
        assertThat(feedback.generate(input).nextStep()).isEqualTo(InterviewStep.PROBE);
        client.change("제가 설계", "동료가 설계");
        assertThat(feedback.generate(new FeedbackInput("첫 질문", input.answer(), null)).nextStep())
                .isEqualTo(InterviewStep.PROBE);
    }

    @Test
    @DisplayName("같은 답변의 다른 부분을 인용해 설명이 바뀌었다고 판단하지 않는다")
    void ignoresIdenticalAnswers() {
        var input = new FeedbackInput("왜 그런가요?", "읽는 범위가 줄어들어요!", null, INDEX,
                List.of(new Turn(INDEX.content(), ANSWER)));
        client.change("읽는 범위", "줄어들어요");
        assertThat(new LlmFeedbackGenerator(client).generate(input).nextStep()).isEqualTo(InterviewStep.PROBE);
    }

    @Test
    @DisplayName("조건을 확인하는 질문은 양쪽 답변에 근거하고 다른 관점을 섞지 않는다")
    void requiresTwoAnchorsForReconciliation() {
        var input = new FollowUpInput("누가 설계했나요?", "동료가 전담했어요.", List.of(),
                List.of(new Turn("맡은 일은요?", "설계는 혼자 했어요.")), null, null, InterviewStep.CLARIFY_CHANGE);
        String question = "두 분은 설계에서 각각 어떤 부분을 맡으셨나요?";
        client.output = JSON.valueToTree(Map.of("route", "RECONCILE", "priorEvidence", "혼자",
                "evidence", "동료가 전담", "question", question));

        assertThat(generator.generate(input).content()).isEqualTo(question);
        assertThat(client.routes()).contains("RECONCILE").doesNotContain("TRADEOFF");
        client.respond("RECONCILE", "동료가 전담", question);
        assertThatThrownBy(() -> generator.generate(input)).isInstanceOf(AiGenerationException.class);
        client.output = JSON.valueToTree(Map.of("route", "RECONCILE", "priorEvidence", "맡은 일",
                "evidence", "동료가 전담", "question", question));
        assertThatThrownBy(() -> generator.generate(input)).isInstanceOf(AiGenerationException.class);
        client.output = JSON.valueToTree(Map.of("route", "ROLE", "priorEvidence", "혼자",
                "evidence", "동료가 전담", "question", question));
        assertThatThrownBy(() -> generator.generate(input)).isInstanceOf(AiGenerationException.class);
    }

    @Test
    @DisplayName("개선점이 남으면 다음 주제를 권하지 않고 충분해도 원하면 심화 질문을 낸다")
    void explicitDeepDiveAfterRecommendation() {
        var feedback = new LlmFeedbackGenerator(client);
        FeedbackInput input = new FeedbackInput("원리를 설명해 주세요.", ANSWER, null, INDEX,
                List.of(new Turn(INDEX.content(), "원하는 데이터를 찾습니다.")));
        client.output = JSON.readTree("""
                {"observation":"범위를 언급했어요.","suggestion":"근거를 더해 보세요.",
                 "suggestionFocus":"EVIDENCE","nextStep":"NEXT_TOPIC"}
                """);
        assertThat(feedback.generate(input).nextStep()).isEqualTo(InterviewStep.PROBE);

        client.output = JSON.readTree("""
                {"observation":"범위를 설명했어요.","suggestion":null,"suggestionFocus":null,"nextStep":"NEXT_TOPIC"}
                """);
        var result = feedback.generate(input);
        assertThat(result.nextStep()).isEqualTo(InterviewStep.NEXT_TOPIC);
        client.respond("EDGE_CASE", "범위", QUESTION);
        var followUp = new FollowUpInput(input.question(), ANSWER, List.of(), input.previousTurns(), null, INDEX,
                result.nextStep());
        assertThat(generator.generate(followUp).content()).isEqualTo(QUESTION);
        assertThat(client.input).contains("NEXT_TOPIC", INDEX.key());
        assertThat(client.routes()).isEqualTo("[\"EDGE_CASE\"]");
        client.respond("MECHANISM", "범위", QUESTION);
        assertThatThrownBy(() -> generator.generate(followUp)).isInstanceOf(AiGenerationException.class);

        var project = new FollowUpInput("무슨 일을 했나요?", "배포를 맡았습니다.", List.of(), List.of(), null,
                null, InterviewStep.NEXT_TOPIC);
        client.respond("TRADEOFF", "배포", "배포 중 접속이 끊기면 안 된다면 무엇을 바꾸시겠어요?");
        generator.generate(project);
        assertThat(client.routes()).isEqualTo("[\"TRADEOFF\"]");
    }

    private FollowUpInput csInput() {
        return new FollowUpInput("어떤 원리인가요?", ANSWER, List.of("왜 빠른가요?", "어떤 원리인가요?"),
                List.of(new Turn("왜 빠른가요?", "이전 설명")), "EVIDENCE", INDEX, InterviewStep.PROBE);
    }

    private static final class Client implements StructuredLlmClient {

        private String input;
        private String instructions;
        private Map<String, Object> schema;
        private JsonNode output;

        String routes() {
            return JSON.valueToTree(schema).path("properties").path("route").path("enum").toString();
        }

        void change(String prior, String current) {
            output = JSON.valueToTree(Map.of("observation", "이번 설명을 들었어요.",
                    "nextStep", "CLARIFY_CHANGE", "priorEvidence", prior, "evidence", current));
        }

        void respond(String route, String evidence, String question) {
            output = JSON.valueToTree(Map.of("route", route, "evidence", evidence, "question", question));
        }

        @Override
        public JsonNode generateJson(String purpose, String instructions, String input, String schemaName,
                                     Map<String, Object> schema, int maxOutputTokens) {
            this.input = input;
            this.instructions = instructions;
            this.schema = schema;
            return output;
        }

        @Override
        public String model() {
            return "model";
        }
    }
}
