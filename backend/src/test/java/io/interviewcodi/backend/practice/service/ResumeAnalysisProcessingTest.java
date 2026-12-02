package io.interviewcodi.backend.practice.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import io.interviewcodi.backend.TestcontainersConfiguration;
import io.interviewcodi.backend.auth.TestLogin;
import io.interviewcodi.backend.practice.client.AiGenerationException;
import io.interviewcodi.backend.practice.client.ResumeAnalyzer;
import io.interviewcodi.backend.practice.client.ResumeAnalyzer.GeneratedAnalysis;
import io.interviewcodi.backend.practice.client.ResumeAnalyzer.GeneratedExperience;
import io.interviewcodi.backend.practice.client.ResumeAnalyzer.GeneratedResumeQuestion;
import io.interviewcodi.backend.practice.client.ResumeAnalyzer.ResumeAnalysisInput;
import io.interviewcodi.backend.user.service.UserAccountService;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.session.SessionRepository;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * 이력서 분석 요청(RESUME_ANALYSIS)의 처리. 워커 스케줄은 꺼 두고 {@link AiRequestProcessingService}를 직접 부른다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class ResumeAnalysisProcessingTest {

    private static final String ORIGIN = "http://localhost";
    private static final AtomicLong NEXT_KAKAO_USER_ID = new AtomicLong(10_000_000L);

    /** PDF에서 뽑은 글처럼 한 문장이 줄바꿈으로 끊겨 있다. */
    private static final String RESUME = """
            전원준 | dev.jun@example.com | 010-1234-5678

            주문 서비스 백엔드 (2023.03 ~ 2024.02)
            - 주문 조회 API 응답 시간을
              1200ms에서 300ms로 줄였습니다.
            - 결제 실패 시 재시도 큐를 도입했습니다.
            """;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AiRequestProcessingService processing;

    @Autowired
    private UserAccountService userAccountService;

    @Autowired
    private SessionRepository<?> sessionRepository;

    @Autowired
    private JdbcClient jdbcClient;

    @MockitoBean
    private ResumeAnalyzer resumeAnalyzer;

    private Cookie me;

    @BeforeEach
    void setUp() {
        // 다른 테스트 클래스가 남긴 대기 요청을 이 테스트에서 처리하지 않도록 정리한다.
        jdbcClient.sql("""
                        update ai_requests
                        set status = 'DISCARDED', discard_reason = 'PRACTICE_DELETED', finished_at = now(),
                            lease_token = null, lease_until = null
                        where status in ('PENDING', 'RUNNING')
                        """)
                .update();
        me = TestLogin.sessionCookie(sessionRepository,
                userAccountService.findOrCreateByKakaoUserId(NEXT_KAKAO_USER_ID.incrementAndGet()));
    }

    @Test
    @DisplayName("원문에서 찾은 인용문의 질문만 남기고, 인용문은 AI가 옮긴 문자열이 아니라 원문 그대로 저장한다")
    void keepsOnlyGroundedQuestionsWithOriginalQuote() throws Exception {
        when(resumeAnalyzer.analyze(any())).thenReturn(analysis(
                experience("주문 서비스",
                        question("응답 시간을 어떻게 재셨나요?", "주문 조회 API 응답 시간을 1200ms에서 300ms로 줄였습니다."),
                        question("캐시 적중률은 얼마였나요?", "Redis 캐시로 적중률 95%를 달성했습니다."),
                        question("재시도 간격은 어떻게 정하셨나요?", "결제 실패 시 재시도 큐를 도입했습니다.")),
                experience("지어낸 프로젝트",
                        question("쿠버네티스는 왜 쓰셨나요?", "쿠버네티스로 배포를 자동화했습니다."))));
        long resumeId = createResume(RESUME);

        assertThat(processing.processNext()).isTrue();

        assertThat(analysisStatus(resumeId)).isEqualTo("SUCCEEDED");
        mockMvc.perform(get("/api/resumes/{id}", resumeId).cookie(me))
                .andExpect(jsonPath("$.analysis.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.experiences.length()").value(1))
                .andExpect(jsonPath("$.experiences[0].name").value("주문 서비스"))
                .andExpect(jsonPath("$.experiences[0].orderNo").value(1));
        assertThat(questions(resumeId)).containsExactly(
                "1|응답 시간을 어떻게 재셨나요?|주문 조회 API 응답 시간을\n  1200ms에서 300ms로 줄였습니다.",
                "2|재시도 간격은 어떻게 정하셨나요?|결제 실패 시 재시도 큐를 도입했습니다.");
        mockMvc.perform(get("/api/resumes").cookie(me))
                .andExpect(jsonPath("$.items[0].analysisStatus").value("SUCCEEDED"))
                .andExpect(jsonPath("$.items[0].experienceCount").value(1));
    }

    @Test
    @DisplayName("분석기에는 이메일·전화번호를 가린 본문을 보내고, 가린 자리를 인용한 질문은 버린다")
    void sendsMaskedContentAndRejectsQuotesOfMasks() throws Exception {
        when(resumeAnalyzer.analyze(any())).thenReturn(analysis(experience("주문 서비스",
                question("연락처를 알려 주세요.", "[이메일] | [전화번호]"),
                question("재시도 큐는 왜 도입하셨나요?", "결제 실패 시 재시도 큐를 도입했습니다."))));
        long resumeId = createResume(RESUME);

        processing.processNext();

        ArgumentCaptor<ResumeAnalysisInput> input = ArgumentCaptor.forClass(ResumeAnalysisInput.class);
        verify(resumeAnalyzer).analyze(input.capture());
        assertThat(input.getValue().maskedContent())
                .doesNotContain("dev.jun@example.com", "010-1234-5678")
                .contains("[이메일]", "[전화번호]", "결제 실패 시 재시도 큐를 도입했습니다.");
        assertThat(questions(resumeId)).containsExactly("1|재시도 큐는 왜 도입하셨나요?|결제 실패 시 재시도 큐를 도입했습니다.");
        // DB에는 원문을 그대로 둔다(본인이 불러와 고칠 수 있게).
        mockMvc.perform(get("/api/resumes/{id}", resumeId).cookie(me))
                .andExpect(jsonPath("$.content").value(org.hamcrest.Matchers.containsString("dev.jun@example.com")));
    }

    @Test
    @DisplayName("인용문이 모두 원문과 다르면 한 번 더 시도하고, 또 다르면 경험 0개로 끝낸다")
    void retriesOnceWhenAllQuotesAreUngrounded() throws Exception {
        when(resumeAnalyzer.analyze(any())).thenReturn(analysis(experience("주문 서비스",
                question("캐시 적중률은 얼마였나요?", "Redis 캐시로 적중률 95%를 달성했습니다."))));
        long resumeId = createResume(RESUME);
        long requestId = latestRequestId(resumeId);

        processing.processNext();

        assertThat(requestColumn(requestId, "status")).isEqualTo("PENDING");
        assertThat(requestColumn(requestId, "last_error")).isEqualTo("UNGROUNDED_QUOTES");

        makeAvailableNow(requestId);
        processing.processNext();

        assertThat(requestColumn(requestId, "status")).isEqualTo("SUCCEEDED");
        assertThat(requestColumn(requestId, "attempt_count")).isEqualTo("2");
        assertThat(questions(resumeId)).isEmpty();
    }

    @Test
    @DisplayName("프로젝트 경험이 없다고 하면 다시 시도하지 않고 경험 0개로 끝낸다")
    void succeedsWithoutExperiences() throws Exception {
        when(resumeAnalyzer.analyze(any())).thenReturn(new GeneratedAnalysis(List.of(), "test"));
        long resumeId = createResume("자격증: 정보처리기사\n기술: Java, Spring");

        processing.processNext();

        assertThat(analysisStatus(resumeId)).isEqualTo("SUCCEEDED");
        mockMvc.perform(get("/api/resumes/{id}", resumeId).cookie(me))
                .andExpect(jsonPath("$.experiences.length()").value(0));
    }

    @Test
    @DisplayName("분석하는 동안 이력서를 지우면 결과를 반영하지 않는다")
    void discardsResultWhenResumeDeletedDuringAnalysis() throws Exception {
        long resumeId = createResume(RESUME);
        when(resumeAnalyzer.analyze(any())).thenAnswer(invocation -> {
            mockMvc.perform(write(delete("/api/resumes/{id}", resumeId))).andExpect(status().isNoContent());
            return analysis(experience("주문 서비스",
                    question("재시도 큐는 왜 도입하셨나요?", "결제 실패 시 재시도 큐를 도입했습니다.")));
        });
        long requestId = latestRequestId(resumeId);

        processing.processNext();

        assertThat(requestColumn(requestId, "status")).isEqualTo("DISCARDED");
        assertThat(requestColumn(requestId, "discard_reason")).isEqualTo("RESUME_DELETED");
        assertThat(questions(resumeId)).isEmpty();
    }

    @Test
    @DisplayName("꺼낸 뒤 이력서가 이미 지워졌으면 AI를 부르지 않고 버린다")
    void skipsAnalyzerWhenResumeAlreadyDeleted() throws Exception {
        long resumeId = createResume(RESUME);
        long requestId = latestRequestId(resumeId);
        // 꺼낸 뒤에 지운 경우를 흉내 낸다: 요청은 대기 상태로 두고 이력서만 지운다.
        jdbcClient.sql("update resumes set deleted_at = now() where id = :id").param("id", resumeId).update();

        processing.processNext();

        verify(resumeAnalyzer, never()).analyze(any());
        assertThat(requestColumn(requestId, "status")).isEqualTo("DISCARDED");
        assertThat(requestColumn(requestId, "discard_reason")).isEqualTo("RESUME_DELETED");
    }

    @Test
    @DisplayName("제공자 오류가 세 번이면 FAILED로 끝나고, 다시 요청하면 새 분석을 쌓는다")
    void retriesFailedAnalysisOnRequest() throws Exception {
        when(resumeAnalyzer.analyze(any())).thenThrow(new AiGenerationException("TIMEOUT", null));
        long resumeId = createResume(RESUME);
        long failedId = latestRequestId(resumeId);
        for (int attempt = 1; attempt <= 3; attempt++) {
            makeAvailableNow(failedId);
            processing.processNext();
        }
        assertThat(requestColumn(failedId, "status")).isEqualTo("FAILED");
        mockMvc.perform(get("/api/resumes/{id}", resumeId).cookie(me))
                .andExpect(jsonPath("$.analysis.status").value("FAILED"));

        mockMvc.perform(write(post("/api/resumes/{id}/analysis-requests", resumeId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.analysis.status").value("PENDING"));
        long retryId = latestRequestId(resumeId);
        assertThat(retryId).isNotEqualTo(failedId);

        mockMvc.perform(write(post("/api/resumes/{id}/analysis-requests", resumeId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.analysis.id").value(retryId));
    }

    @Test
    @DisplayName("성공한 분석은 다시 요청해도 새로 만들지 않고, 다른 사용자의 이력서는 404다")
    void rejectsInvalidAnalysisRequests() throws Exception {
        when(resumeAnalyzer.analyze(any())).thenReturn(new GeneratedAnalysis(List.of(), "test"));
        long resumeId = createResume(RESUME);
        processing.processNext();

        mockMvc.perform(write(post("/api/resumes/{id}/analysis-requests", resumeId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.analysis.status").value("SUCCEEDED"));

        Cookie other = TestLogin.sessionCookie(sessionRepository,
                userAccountService.findOrCreateByKakaoUserId(NEXT_KAKAO_USER_ID.incrementAndGet()));
        mockMvc.perform(post("/api/resumes/{id}/analysis-requests", resumeId).cookie(other).header("Origin", ORIGIN))
                .andExpect(status().isNotFound());
    }

    private static GeneratedAnalysis analysis(GeneratedExperience... experiences) {
        return new GeneratedAnalysis(List.of(experiences), "test");
    }

    private static GeneratedExperience experience(String name, GeneratedResumeQuestion... questions) {
        return new GeneratedExperience(name, name + " 설명", List.of(questions));
    }

    private static GeneratedResumeQuestion question(String content, String quote) {
        return new GeneratedResumeQuestion(content, quote);
    }

    private long createResume(String content) throws Exception {
        String body = mockMvc.perform(write(post("/api/resumes")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clientRequestId\":\"" + UUID.randomUUID() + "\",\"title\":\"이력서\",\"content\":"
                                + json(content) + "}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(body, "$.id")).longValue();
    }

    private MockHttpServletRequestBuilder write(MockHttpServletRequestBuilder builder) {
        return builder.cookie(me).header("Origin", ORIGIN);
    }

    private long latestRequestId(long resumeId) {
        return jdbcClient.sql("select max(id) from ai_requests where resume_id = :id")
                .param("id", resumeId).query(Long.class).single();
    }

    private String analysisStatus(long resumeId) {
        return requestColumn(latestRequestId(resumeId), "status");
    }

    private void makeAvailableNow(long requestId) {
        jdbcClient.sql("update ai_requests set available_at = now() where id = :id").param("id", requestId).update();
    }

    private String requestColumn(long requestId, String column) {
        return jdbcClient.sql("select " + column + "::text from ai_requests where id = :id")
                .param("id", requestId).query(String.class).single();
    }

    /** 경험 순서대로 "질문 순서|질문|인용문". */
    private List<String> questions(long resumeId) {
        return jdbcClient.sql("""
                        select q.order_no || '|' || q.content || '|' || q.source_quote
                        from resume_questions q
                        join resume_experiences e on e.id = q.resume_experience_id
                        where e.resume_id = :id
                        order by e.order_no, q.order_no
                        """)
                .param("id", resumeId).query(String.class).list();
    }

    private static String json(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"";
    }
}
