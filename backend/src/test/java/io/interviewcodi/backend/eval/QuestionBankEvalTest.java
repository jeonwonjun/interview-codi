package io.interviewcodi.backend.eval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.interviewcodi.backend.eval.QuestionBankEval.Item;
import io.interviewcodi.backend.eval.QuestionBankEval.Result;
import io.interviewcodi.backend.practice.client.FeedbackGenerator.GeneratedFeedback;
import io.interviewcodi.backend.practice.domain.CsTopic;
import io.interviewcodi.backend.practice.domain.ExperienceQuestion;
import io.interviewcodi.backend.practice.domain.InterviewStep;
import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class QuestionBankEvalTest {

    @Test
    @DisplayName("모든 기본 질문에 다른 표현의 두 답변과 오답 또는 부족한 답변이 하나씩 있다")
    void coversEveryQuestion() throws IOException {
        List<Item> items = QuestionBankEval.load();

        assertThat(items).extracting(Item::key).doesNotHaveDuplicates();
        assertThat(items).extracting(Item::content).doesNotHaveDuplicates();
        for (CsTopic topic : CsTopic.values()) {
            assertThat(items.stream().filter(item -> item.key().startsWith("cs." + topic.slug() + ".")))
                    .hasSizeGreaterThanOrEqualTo(8);
        }
        assertThat(items.stream().filter(item -> item.project() != null)).hasSize(ExperienceQuestion.values().length);
        for (Item item : items) {
            var answers = item.answers();
            var contrast = item.cs() == null ? answers.insufficient() : answers.incorrect();
            assertThat(List.of(answers.correct(), answers.paraphrase(), contrast)).as(item.key())
                    .doesNotHaveDuplicates().allSatisfy(text -> assertThat(text).isNotBlank());
        }
    }

    @Test
    @DisplayName("기본 질문의 핵심·심화 기준과 오해 교정, 예시 질문은 구별하며 평가 답변을 그대로 입력하지 않는다")
    void separatesQuestionsFromEvaluationAnswers() throws IOException {
        for (Item item : QuestionBankEval.load()) {
            var input = item.input("제 답변입니다.");
            String probe;
            if (item.cs() != null) {
                assertThat(input.projectGuide()).isNull();
                assertThat(input.csQuestion().checkpoints()).hasSize(2).doesNotHaveDuplicates();
                assertThat(input.csQuestion().misconception()).isNotBlank();
                probe = input.csQuestion().probe();
            } else {
                assertThat(input.csQuestion()).isNull();
                assertThat(input.projectGuide().criterion()).isNotBlank();
                probe = input.projectGuide().probe();
            }
            assertThat(probe).as(item.key()).matches("[^?？]+[?？]").isNotEqualTo(item.content());
            assertThat(input.toString()).doesNotContain(item.answers().correct(), item.answers().paraphrase());
        }
    }

    @Test
    @DisplayName("생성 실패 두 건을 같은 판단으로 집계하지 않으며 일치와 수용을 구분한다")
    void distinguishesAgreementAndAcceptance() {
        var failed = new Result("key", "correct", "입력", null, "TIMEOUT", false);
        var feedback = new GeneratedFeedback("관찰", "보완", "EVIDENCE", null, "test");
        var rejected = new Result("key", "correct", "입력", feedback, null, false);
        var accepted = new Result("key", "paraphrase", "다른 표현",
                new GeneratedFeedback("관찰", null, null, null, "test"), null, true);
        var next = new Result("key", "correct", "입력",
                new GeneratedFeedback("관찰", null, null, null, "test", InterviewStep.NEXT_TOPIC), null, true);

        assertThat(QuestionBankEval.sameNextStep(failed, failed)).isFalse();
        assertThat(QuestionBankEval.sameNextStep(accepted, next)).isFalse();
        assertThat(QuestionBankEval.consistentPair(accepted, next)).isTrue();
        assertThat(QuestionBankEval.consistentPair(failed, failed)).isFalse();
        assertThat(QuestionBankEval.consistentPair(accepted, rejected)).isFalse();
        assertThat(QuestionBankEval.consistentPair(rejected, rejected)).isTrue();
    }

    @Test
    @DisplayName("평가 범위를 지정하면 일치하는 사례만 사용하고 알 수 없는 ID는 호출 전에 거부한다")
    void limitsPaidRequests() {
        var ids = List.of("a", "b", "c");

        assertThat(TextPracticeAiEval.select(ids, id -> id, "b, c", 1)).containsExactly("b");
        assertThatThrownBy(() -> TextPracticeAiEval.select(ids, id -> id, "b,missing", 1))
                .isInstanceOf(AssertionError.class);
    }
}
