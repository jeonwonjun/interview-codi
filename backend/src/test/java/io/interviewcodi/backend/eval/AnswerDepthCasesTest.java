package io.interviewcodi.backend.eval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.interviewcodi.backend.eval.TextPracticeAiEval.CaseResult;
import io.interviewcodi.backend.eval.TextPracticeAiEval.EvalCase;
import io.interviewcodi.backend.practice.client.AiGenerationException;
import io.interviewcodi.backend.practice.client.FeedbackGenerator.GeneratedFeedback;
import io.interviewcodi.backend.practice.client.StructuredLlmClient;
import io.interviewcodi.backend.practice.domain.InterviewStep;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class AnswerDepthCasesTest {

    @Test
    @DisplayName("기본 질문마다 기존 세 답변과 다른 세 가지 답변을 독립적으로 평가한다")
    void coversEveryQuestion() throws IOException {
        var questions = QuestionBankEval.load();
        var cases = AnswerDepthCases.load("", 0);
        assertThat(cases).hasSize(questions.size() * 3);
        assertThat(cases).extracting(EvalCase::id).doesNotHaveDuplicates();
        assertThat(cases).extracting(EvalCase::answer).doesNotHaveDuplicates();
        assertThat(cases).extracting(EvalCase::expectedRoute).doesNotContainNull();
        for (var item : questions) {
            var examples = cases.stream().filter(c -> c.id().startsWith(item.key() + ".")).toList();
            var original = item.answers();
            var contrast = item.cs() == null ? original.insufficient() : original.incorrect();
            assertThat(examples).extracting(EvalCase::answer).doesNotContain(original.correct(),
                    original.paraphrase(), contrast);
            assertThat(examples).extracting(EvalCase::id).containsExactly(item.key() + ".partial",
                    item.key() + ".ambiguous", item.key() + ".applied");
            for (EvalCase example : examples) {
                assertThat(example.feedbackInput()).isEqualTo(item.input(example.answer()));
                var response = new GeneratedFeedback("관찰", null, null, null, "test");
                var followUp = example.followUp(response);
                assertThat(followUp.answer()).isEqualTo(example.answer());
                assertThat(followUp.previousTurns()).isEmpty();
                assertThat(followUp.askedQuestions()).containsExactly(item.content());
                assertThat(followUp.toString()).doesNotContain(example.note());
            }
        }
    }

    @Test
    @DisplayName("문항 단위로 선택해 세 답변을 함께 비교하고 없는 문항이 섞이면 호출 전에 차단한다")
    void selectsWholeGroups() throws IOException {
        var cases = AnswerDepthCases.load("cs.database.index, role", 1);

        assertThat(cases).hasSize(3);
        assertThat(cases).extracting(EvalCase::csKey).containsOnly("cs.database.index");
        assertThat(cases).extracting(EvalCase::expectedNextStep)
                .containsExactly(InterviewStep.PROBE, InterviewStep.PROBE, InterviewStep.NEXT_TOPIC);
        assertThat(cases).extracting(EvalCase::expectedRoute).containsExactly("MECHANISM", "CLARIFY", "EDGE_CASE");
        assertThatThrownBy(() -> AnswerDepthCases.load("cs.database.index, missing", 1))
                .isInstanceOf(AssertionError.class);
    }

    @Test
    @DisplayName("평가가 틀린 경우에도 실제 모델의 피드백으로 질문을 만들고 기대값과 메모를 전송하지 않는다")
    void followsActualFeedback() throws Exception {
        var group = AnswerDepthCases.load("cs.os.race", 0);
        var example = group.getFirst();
        var client = new ReviewStub();

        CaseResult result = TextPracticeAiEval.evaluateCase(example, client, 0);

        assertThat(result.feedbackPass()).isFalse();
        assertThat(result.followUpRequested()).isTrue();
        assertThat(result.followUpPass()).isFalse();
        assertThat(result.detail()).contains(example.note(), "NEXT_TOPIC", "EDGE_CASE", "MECHANISM");
        assertThat(client.inputs).hasSize(2).allSatisfy(input -> assertThat(input)
                .contains(example.answer()).doesNotContain(example.note(), example.id(), group.get(1).answer(),
                        group.getLast().answer()));
        assertThat(client.inputs.getLast()).contains("NEXT_TOPIC");
    }

    @Test
    @DisplayName("피드백 생성 실패는 미통과로 남기고 후속 요청 수에는 포함하지 않는다")
    void accountsForFailures() throws Exception {
        var cases = AnswerDepthCases.load("cs.os.race", 0);
        var client = new ReviewStub();
        client.fail = true;

        CaseResult failure = TextPracticeAiEval.evaluateCase(cases.getFirst(), client, 0);
        client.fail = false;
        CaseResult success = TextPracticeAiEval.evaluateCase(cases.getLast(), client, 0);

        assertThat(client.inputs).hasSize(3);
        assertThat(failure.followUpRequested()).isFalse();
        assertThat(failure.detail()).contains("TIMEOUT");
        assertThat(AnswerDepthCases.summary(List.of(failure, success)))
                .contains("partial | 0/1 | 0/0 | 0/1", "applied | 1/1 | 1/1 | 1/1");
    }

    @Test
    @DisplayName("예상하지 못한 오류가 나면 대기 중인 사례의 유료 요청을 시작하지 않는다")
    void stopsAfterUnexpectedFailure() throws IOException {
        var cases = AnswerDepthCases.load("role", 0);
        var client = new ReviewStub();
        client.unexpectedFailure = true;

        assertThatThrownBy(() -> TextPracticeAiEval.runCases(cases, client, 1, 0))
                .isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(IllegalStateException.class);
        assertThat(client.inputs).hasSize(1);
    }

    private static final class ReviewStub implements StructuredLlmClient {

        private static final JsonMapper JSON = JsonMapper.builder().build();
        private final List<String> inputs = new ArrayList<>();
        private boolean fail;
        private boolean unexpectedFailure;

        @Override
        public JsonNode generateJson(String purpose, String instructions, String input, String schemaName,
                                     Map<String, Object> schema, int maxOutputTokens) {
            inputs.add(input);
            if (unexpectedFailure) {
                throw new IllegalStateException();
            }
            if (fail) {
                throw new AiGenerationException("TIMEOUT", null);
            }
            if (purpose.equals("feedback")) {
                return JSON.readTree("""
                        {"observation":"상황을 설명했어요.","suggestion":null,"suggestionFocus":null,
                         "previousReview":null,"nextStep":"NEXT_TOPIC","priorEvidence":null,"evidence":null}
                        """);
            }
            String answer = JSON.readTree(input).path("answer").asString();
            return JSON.valueToTree(Map.of("route", "EDGE_CASE", "evidence", answer.substring(0, 6),
                    "question", "만약 작업이 서로 다른 프로세스에 있다면 어떻게 달라질까요?"));
        }

        @Override
        public String model() {
            return "test";
        }
    }
}
