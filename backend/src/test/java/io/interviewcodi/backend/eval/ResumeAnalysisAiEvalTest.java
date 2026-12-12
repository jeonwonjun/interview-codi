package io.interviewcodi.backend.eval;

import static org.assertj.core.api.Assertions.assertThat;

import io.interviewcodi.backend.eval.ResumeAnalysisAiEval.EvalResume;
import io.interviewcodi.backend.eval.ResumeAnalysisAiEval.RunResult;
import io.interviewcodi.backend.practice.client.ResumeAnalyzer.GeneratedAnalysis;
import io.interviewcodi.backend.practice.client.ResumeAnalyzer.GeneratedExperience;
import io.interviewcodi.backend.practice.client.ResumeAnalyzer.GeneratedResumeQuestion;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ResumeAnalysisAiEvalTest {

    private static final String QUOTE = "팀에서 검색 API 응답 시간을 140ms로 줄였습니다.";
    private static final EvalResume RESUME = new EvalResume("team", "팀 성과만 명시", 1, true,
            QUOTE + "\n다른 프로젝트에서 이용자 40명을 모집했습니다.");
    private static final GeneratedResumeQuestion ROLE = new GeneratedResumeQuestion(
            "검색 API 개선에서 맡은 부분은 무엇인가요?", QUOTE);

    @Test
    @DisplayName("역할이 모호한 경험은 역할 확인 한 문항만 있어도 평가를 통과한다")
    void acceptsSingleQuestion() {
        RunResult result = check(ROLE);

        assertThat(result.problems()).isEmpty();
    }

    @Test
    @DisplayName("다른 경험에 있거나 더 긴 숫자의 일부인 수치는 근거로 인정하지 않고 역할 질문 순서도 확인한다")
    void checksNumbersAndPriority() {
        GeneratedResumeQuestion question = new GeneratedResumeQuestion("40ms는 어떤 환경에서 측정했나요?", QUOTE);

        RunResult result = check(question, ROLE);

        assertThat(result.problems()).containsExactlyInAnyOrder(
                "검색 첫 질문에서 역할 확인 필요", "인용문에 없는 수치 [40]: 40ms는 어떤 환경에서 측정했나요?");
    }

    @Test
    @DisplayName("중복으로 제외된 질문과 인용문이 일치하지 않는 질문은 별도로 집계한다")
    void separatesQuoteMismatchAndDuplicate() {
        RunResult result = check(ROLE, ROLE, new GeneratedResumeQuestion("무엇을 맡았나요?", "없는 인용문입니다."));

        assertThat(result.generatedQuestions()).isEqualTo(3);
        assertThat(result.matchedQuotes()).isEqualTo(2);
        assertThat(result.groundedQuestions()).isEqualTo(1);
        assertThat(result.problems()).containsExactly("인용문 불일치 1건", "인용문 일치 후 제외 1건(중복·형식·상한 확인)");
    }

    private RunResult check(GeneratedResumeQuestion... questions) {
        GeneratedExperience experience = new GeneratedExperience("검색", "", List.of(questions));
        GeneratedAnalysis analysis = new GeneratedAnalysis(List.of(experience), "stub");
        return ResumeAnalysisAiEval.check(RESUME, RESUME.content(), analysis, new StringBuilder());
    }
}
