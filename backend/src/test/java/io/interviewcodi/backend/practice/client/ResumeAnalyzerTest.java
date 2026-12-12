package io.interviewcodi.backend.practice.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.interviewcodi.backend.practice.client.ResumeAnalyzer.GeneratedAnalysis;
import io.interviewcodi.backend.practice.client.ResumeAnalyzer.ResumeAnalysisInput;
import io.interviewcodi.backend.practice.domain.GroundedExperience;
import io.interviewcodi.backend.practice.domain.GroundedExperience.GroundedQuestion;
import io.interviewcodi.backend.practice.service.ResumeAnalysisGrounding;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ResumeAnalyzerTest {

    private static final String RESUME = """
            - 좌석 예약 API에 유니크 제약을 적용했습니다.
            - 중복 요청은 409로 응답합니다.
            - 동시 요청을 재현하는 통합 테스트를 작성했습니다.
            """;

    @Test
    @DisplayName("v3 분석에서 인용을 확인한 뒤 같은 질문을 한 번만 남기고 원래 순서대로 최대 세 개를 저장한다")
    void keepsDistinctGroundedQuestionsInOrder() {
        GeneratedAnalysis analysis = analyze("""
                {"experiences":[{"name":"좌석 예약","summary":"중복 예약 방지","questions":[
                  {"content":"예약 API에 유니크 제약을 둔 이유는 무엇인가요?","quote":"이력서에 없는 문장입니다."},
                  {"content":"중복 요청은 어떻게 확인했나요?"},
                  {"content":"예약 API에 유니크 제약을 둔 이유는 무엇인가요?","quote":"좌석 예약 API에 유니크 제약을 적용했습니다."},
                  {"content":"예약 api에  유니크 제약을 둔 이유는 무엇인가요？","quote":"중복 요청은 409로 응답합니다."},
                  {"content":"중복 요청에 409를 선택한 기준은 무엇인가요?","quote":"중복 요청은 409로 응답합니다."},
                  {"content":"동시 요청을 어떻게 재현했나요?","quote":"동시 요청을 재현하는 통합 테스트를 작성했습니다."},
                  {"content":"테스트의 통과 기준은 무엇인가요?","quote":"동시 요청을 재현하는 통합 테스트를 작성했습니다."}
                ]}]}
                """);

        List<GroundedExperience> grounded = ResumeAnalysisGrounding.ground(RESUME, analysis);

        assertThat(analysis.generator()).isEqualTo("stub/resume-analysis-v3");
        assertThat(grounded).singleElement().satisfies(experience -> assertThat(experience.questions()).containsExactly(
                new GroundedQuestion("예약 API에 유니크 제약을 둔 이유는 무엇인가요?", "좌석 예약 API에 유니크 제약을 적용했습니다."),
                new GroundedQuestion("중복 요청에 409를 선택한 기준은 무엇인가요?", "중복 요청은 409로 응답합니다."),
                new GroundedQuestion("동시 요청을 어떻게 재현했나요?", "동시 요청을 재현하는 통합 테스트를 작성했습니다.")));
    }

    @Test
    @DisplayName("질문 중복은 경험마다 따로 확인하고 유효한 질문이 한 개인 경험도 남긴다")
    void scopesDuplicatesToEachExperience() {
        GeneratedAnalysis analysis = analyze("""
                {"experiences":[
                  {"name":"좌석 예약","summary":"","questions":[
                    {"content":"어떤 부분을 맡았나요?","quote":"좌석 예약 API에 유니크 제약을 적용했습니다."}]},
                  {"name":"동시 요청 테스트","summary":"","questions":[
                    {"content":"어떤 부분을 맡았나요?","quote":"동시 요청을 재현하는 통합 테스트를 작성했습니다."}]},
                  {"name":"인용 없는 경험","summary":"","questions":[{"content":"질문입니다.","quote":null}]}
                ]}
                """);

        List<GroundedExperience> grounded = ResumeAnalysisGrounding.ground(RESUME, analysis);

        assertThat(grounded).extracting(GroundedExperience::name).containsExactly("좌석 예약", "동시 요청 테스트");
        assertThat(grounded).allSatisfy(experience -> assertThat(experience.questions()).hasSize(1));
    }

    @Test
    @DisplayName("개발용 분석기도 인용할 수 있는 줄마다 서로 다른 질문을 제공한다")
    void keepsDistinctFakeQuestions() {
        FakeResumeAnalyzer analyzer = new FakeResumeAnalyzer(new FakeLatency(Duration.ZERO, Duration.ZERO));

        GeneratedAnalysis analysis = analyzer.analyze(new ResumeAnalysisInput(RESUME));
        List<GroundedExperience> grounded = ResumeAnalysisGrounding.ground(RESUME, analysis);

        assertThat(grounded).singleElement().satisfies(experience -> assertThat(experience.questions())
                .extracting(GroundedQuestion::content).hasSize(3).doesNotHaveDuplicates());
    }

    private GeneratedAnalysis analyze(String response) {
        StructuredLlmClient client = mock(StructuredLlmClient.class);
        when(client.model()).thenReturn("stub");
        when(client.generateJson(eq("resume-analysis"), eq(PromptLoader.load("resume-analysis-v3")),
                eq("이력서:\n" + RESUME + '\n'), eq("resume_analysis"), anyMap(), anyInt()))
                .thenReturn(JsonMapper.builder().build().readTree(response));
        return new LlmResumeAnalyzer(client).analyze(new ResumeAnalysisInput(RESUME));
    }
}
