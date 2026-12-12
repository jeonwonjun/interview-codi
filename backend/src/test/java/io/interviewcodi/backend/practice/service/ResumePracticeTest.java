package io.interviewcodi.backend.practice.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import io.interviewcodi.backend.TestcontainersConfiguration;
import io.interviewcodi.backend.auth.TestLogin;
import io.interviewcodi.backend.practice.client.FeedbackGenerator;
import io.interviewcodi.backend.practice.client.FeedbackGenerator.GeneratedFeedback;
import io.interviewcodi.backend.practice.client.FollowUpQuestionGenerator;
import io.interviewcodi.backend.practice.client.FollowUpQuestionGenerator.GeneratedQuestion;
import io.interviewcodi.backend.practice.client.ResumeAnalyzer;
import io.interviewcodi.backend.practice.client.ResumeAnalyzer.GeneratedAnalysis;
import io.interviewcodi.backend.practice.client.ResumeAnalyzer.GeneratedExperience;
import io.interviewcodi.backend.practice.client.ResumeAnalyzer.GeneratedResumeQuestion;
import io.interviewcodi.backend.practice.client.SpeechToTextClient;
import io.interviewcodi.backend.practice.client.SpeechToTextClient.Transcription;
import io.interviewcodi.backend.practice.domain.ExperienceQuestion;
import io.interviewcodi.backend.user.service.UserAccountService;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.session.SessionRepository;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;

/**
 * 이력서 연습의 시작·넘기기 순서와, 이력서 삭제 뒤 진행·결과 반영을 막는 순서. 워커 스케줄은 꺼 두고
 * {@link AiRequestProcessingService}를 직접 부른다. 처리 도중 삭제는 생성기 안에서 삭제 요청을 보내 재현한다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class ResumePracticeTest {

    private static final String ORIGIN = "http://localhost";
    private static final AtomicLong NEXT_KAKAO_USER_ID = new AtomicLong(11_000_000L);
    private static final byte[] WEBM = {0x1A, 0x45, (byte) 0xDF, (byte) 0xA3, 0x01, 0x02, 0x03, 0x04};

    private static final String RESUME = """
            주문 서비스 백엔드 (2023.03 ~ 2024.02)
            - 주문 조회 API 응답 시간을 1200ms에서 300ms로 줄였습니다.
            - 결제 실패 시 재시도 큐를 도입했습니다.
            - 팀 코드 리뷰 규칙을 정리했습니다.

            사내 위키 검색 개선
            - 검색 색인을 매일 새로 만들도록 바꿨습니다.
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

    @MockitoBean
    private FeedbackGenerator feedbackGenerator;

    @MockitoBean
    private FollowUpQuestionGenerator followUpGenerator;

    @MockitoBean
    private SpeechToTextClient speechToTextClient;

    private long myUserId;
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
        myUserId = userAccountService.findOrCreateByKakaoUserId(NEXT_KAKAO_USER_ID.incrementAndGet());
        me = TestLogin.sessionCookie(sessionRepository, myUserId);
        when(resumeAnalyzer.analyze(any())).thenReturn(new GeneratedAnalysis(List.of(
                experience("주문 서비스",
                        question("응답 시간은 어떻게 재셨나요?", "주문 조회 API 응답 시간을 1200ms에서 300ms로 줄였습니다."),
                        question("재시도 큐는 왜 도입하셨나요?", "결제 실패 시 재시도 큐를 도입했습니다."),
                        question("리뷰 규칙에서 본인 역할은 무엇이었나요?", "팀 코드 리뷰 규칙을 정리했습니다.")),
                experience("사내 위키 검색",
                        question("색인을 매일 새로 만든 이유는 무엇인가요?", "검색 색인을 매일 새로 만들도록 바꿨습니다."))),
                "test"));
        when(feedbackGenerator.generate(any())).thenReturn(feedback());
    }

    @Test
    @DisplayName("고른 경험의 1번 이력서 질문과 인용문으로 시작하고, 상세에 이력서와 경험 이름을 붙인다")
    void startsWithFirstResumeQuestionOfChosenExperience() throws Exception {
        Analyzed resume = analyzedResume();

        mockMvc.perform(write(post("/api/practices")).contentType(MediaType.APPLICATION_JSON)
                        .content(startBody(resume.id(), resume.experienceIds().getFirst())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.startMode").value("RESUME"))
                .andExpect(jsonPath("$.canProceed").value(true))
                .andExpect(jsonPath("$.hasNextTopic").value(true))
                .andExpect(jsonPath("$.readOnlyReason").doesNotExist())
                .andExpect(jsonPath("$.resume.id").value(resume.id()))
                .andExpect(jsonPath("$.resume.title").value("이력서"))
                .andExpect(jsonPath("$.resume.experienceName").value("주문 서비스"))
                .andExpect(jsonPath("$.resume.deleted").value(false))
                .andExpect(jsonPath("$.questions.length()").value(1))
                .andExpect(jsonPath("$.questions[0].content").value("응답 시간은 어떻게 재셨나요?"))
                .andExpect(jsonPath("$.questions[0].sourceKind").value("RESUME"))
                .andExpect(jsonPath("$.questions[0].sourceQuote")
                        .value("주문 조회 API 응답 시간을 1200ms에서 300ms로 줄였습니다."));
    }

    @Test
    @DisplayName("자료 없는 연습은 이력서 정보와 인용문 없이 그대로 시작한다")
    void experiencePracticeHasNoResume() throws Exception {
        mockMvc.perform(write(post("/api/practices")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"startMode\":\"EXPERIENCE\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.resume").doesNotExist())
                .andExpect(jsonPath("$.questions[0].sourceKind").value("EXPERIENCE_PRESET"))
                .andExpect(jsonPath("$.questions[0].sourceQuote").doesNotExist());
    }

    @Test
    @DisplayName("이력서·경험을 빠뜨리거나, 남의 이력서·다른 이력서의 경험·분석 전 이력서·지운 이력서로는 시작하지 않는다")
    void rejectsInvalidResumeStart() throws Exception {
        Analyzed mine = analyzedResume();
        Analyzed other = analyzedResume();
        long notAnalyzed = createResume();
        Cookie stranger = TestLogin.sessionCookie(sessionRepository,
                userAccountService.findOrCreateByKakaoUserId(NEXT_KAKAO_USER_ID.incrementAndGet()));

        start("{\"startMode\":\"RESUME\",\"resumeId\":" + mine.id() + "}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        mockMvc.perform(post("/api/practices").cookie(stranger).header("Origin", ORIGIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(startBody(mine.id(), mine.experienceIds().getFirst())))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESUME_NOT_FOUND"));
        start(startBody(mine.id(), other.experienceIds().getFirst()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESUME_EXPERIENCE_NOT_FOUND"));
        start(startBody(notAnalyzed, mine.experienceIds().getFirst()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESUME_EXPERIENCE_NOT_FOUND"));

        deleteResume(mine.id());
        start(startBody(mine.id(), mine.experienceIds().getFirst()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESUME_NOT_FOUND"));
        assertThat(countPractices()).isZero();
    }

    @Test
    @DisplayName("넘기면 같은 경험의 다음 이력서 질문, 그다음 고정 질문을 내고, 다 쓰면 NO_MORE_QUESTIONS다")
    void skipsThroughResumeQuestionsThenPresets() throws Exception {
        Analyzed resume = analyzedResume();
        long practiceId = startPractice(resume.id(), resume.experienceIds().getFirst());

        long second = skip(currentQuestionId(practiceId))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.sourceKind").value("RESUME"))
                .andExpect(jsonPath("$.content").value("재시도 큐는 왜 도입하셨나요?"))
                .andExpect(jsonPath("$.sourceQuote").value("결제 실패 시 재시도 큐를 도입했습니다."))
                .andReturn().getResponse().getContentAsString().transform(ResumePracticeTest::id);
        skip(second)
                .andExpect(jsonPath("$.sourceKind").value("RESUME"))
                .andExpect(jsonPath("$.content").value("리뷰 규칙에서 본인 역할은 무엇이었나요?"));
        mockMvc.perform(get("/api/practices/{id}", practiceId).cookie(me))
                .andExpect(jsonPath("$.hasNextTopic").value(true));
        // 같은 경험의 질문을 다 쓰면 다른 경험(사내 위키 검색)의 질문이 아니라 고정 질문으로 간다.
        for (ExperienceQuestion preset : ExperienceQuestion.values()) {
            skip(currentQuestionId(practiceId))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.sourceKind").value("EXPERIENCE_PRESET"))
                    .andExpect(jsonPath("$.content").value(preset.content()))
                    .andExpect(jsonPath("$.sourceQuote").doesNotExist());
        }
        mockMvc.perform(get("/api/practices/{id}", practiceId).cookie(me))
                .andExpect(jsonPath("$.hasNextTopic").value(false));
        skip(currentQuestionId(practiceId))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NO_MORE_QUESTIONS"));
    }

    @Test
    @DisplayName("이력서를 지우면 연결된 연습은 기록만 보이고 진행 요청과 마치기는 모두 RESUME_DELETED로 막는다")
    void blocksProgressAfterResumeDeleted() throws Exception {
        Analyzed resume = analyzedResume();
        long practiceId = startPractice(resume.id(), resume.experienceIds().getFirst());
        long questionId = currentQuestionId(practiceId);
        Submitted answer = submitAnswer(questionId);
        processing.processNext();

        deleteResume(resume.id());

        mockMvc.perform(get("/api/practices/{id}", practiceId).cookie(me))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.canProceed").value(false))
                .andExpect(jsonPath("$.hasNextTopic").value(false))
                .andExpect(jsonPath("$.readOnlyReason").value("RESUME_DELETED"))
                .andExpect(jsonPath("$.resume.deleted").value(true))
                .andExpect(jsonPath("$.questions[0].sourceQuote")
                        .value("주문 조회 API 응답 시간을 1200ms에서 300ms로 줄였습니다."))
                .andExpect(jsonPath("$.questions[0].attempts[0].feedback.observation").value("관찰"));
        mockMvc.perform(get("/api/practices").cookie(me))
                .andExpect(jsonPath("$.items[0].id").value(practiceId))
                .andExpect(jsonPath("$.items[0].firstQuestion").value("응답 시간은 어떻게 재셨나요?"))
                .andExpect(jsonPath("$.items[0].readOnlyReason").value("RESUME_DELETED"))
                .andExpect(jsonPath("$.items[0].canProceed").value(false));

        expectResumeDeleted(write(post("/api/questions/{id}/answers", questionId))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"clientRequestId\":\"" + UUID.randomUUID() + "\",\"content\":\"다시 답합니다.\"}"));
        expectResumeDeleted(write(post("/api/answers/{id}/revisions", answer.answerId()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"baseRevisionNo\":1,\"content\":\"고친 답변입니다.\"}"));
        expectResumeDeleted(write(post("/api/answer-revisions/{id}/feedback-requests", answer.revisionId())));
        expectResumeDeleted(write(post("/api/practices/{id}/follow-up-requests", practiceId))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"answerRevisionId\":" + answer.revisionId() + "}"));
        expectResumeDeleted(write(post("/api/questions/{id}/skip", questionId)));
        expectResumeDeleted(write(post("/api/practices/{id}/complete", practiceId)));
        expectResumeDeleted(write(multipart("/api/questions/{id}/voice-answers", questionId)
                .file(new MockMultipartFile("audio", "answer.webm", "audio/webm;codecs=opus", WEBM))
                .param("clientRequestId", UUID.randomUUID().toString())
                .param("durationMs", "5000")));

        // 같은 제출을 다시 보낸 경우는 처음 결과를 돌려준다(새로 만들지 않으므로 막을 이유가 없다).
        mockMvc.perform(write(post("/api/questions/{id}/answers", questionId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clientRequestId\":\"" + answer.clientRequestId() + "\",\"content\":\"답변\"}"))
                .andExpect(status().isOk());
        // 기록은 따로 지울 수 있다.
        mockMvc.perform(write(delete("/api/practices/{id}", practiceId))).andExpect(status().isNoContent());
    }

    @Test
    @DisplayName("이력서를 지우면 그 이력서로 한 연습들의 대기 요청을 버리고, 다른 연습의 요청은 그대로 둔다")
    void discardsPendingRequestsOfLinkedPractices() throws Exception {
        Analyzed resume = analyzedResume();
        long first = startPractice(resume.id(), resume.experienceIds().getFirst());
        long second = startPractice(resume.id(), resume.experienceIds().get(1));
        long unrelated = createExperiencePractice();
        long firstRequest = submitAnswer(currentQuestionId(first)).feedbackRequestId();
        long secondRequest = submitAnswer(currentQuestionId(second)).feedbackRequestId();
        long unrelatedRequest = submitAnswer(currentQuestionId(unrelated)).feedbackRequestId();

        deleteResume(resume.id());

        assertThat(requestColumn(firstRequest, "discard_reason")).isEqualTo("RESUME_DELETED");
        assertThat(requestColumn(secondRequest, "discard_reason")).isEqualTo("RESUME_DELETED");
        assertThat(requestColumn(unrelatedRequest, "status")).isEqualTo("PENDING");
    }

    @Test
    @DisplayName("피드백을 만드는 동안 이력서를 지우면 결과를 버린다")
    void discardsFeedbackWhenResumeDeletedDuringGeneration() throws Exception {
        Analyzed resume = analyzedResume();
        long practiceId = startPractice(resume.id(), resume.experienceIds().getFirst());
        Submitted answer = submitAnswer(currentQuestionId(practiceId));
        when(feedbackGenerator.generate(any())).thenAnswer(invocation -> {
            deleteResume(resume.id());
            return feedback();
        });

        processing.processNext();

        assertThat(requestColumn(answer.feedbackRequestId(), "status")).isEqualTo("DISCARDED");
        assertThat(requestColumn(answer.feedbackRequestId(), "discard_reason")).isEqualTo("RESUME_DELETED");
        assertThat(countFeedbacks(answer.revisionId())).isZero();
    }

    @Test
    @DisplayName("꼬리질문을 만드는 동안 이력서를 지우면 결과를 버린다")
    void discardsFollowUpWhenResumeDeletedDuringGeneration() throws Exception {
        Analyzed resume = analyzedResume();
        long practiceId = startPractice(resume.id(), resume.experienceIds().getFirst());
        Submitted answer = submitAnswer(currentQuestionId(practiceId));
        processing.processNext();
        String body = mockMvc.perform(write(post("/api/practices/{id}/follow-up-requests", practiceId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"answerRevisionId\":" + answer.revisionId() + "}"))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        long followUpRequestId = id(body);
        when(followUpGenerator.generate(any())).thenAnswer(invocation -> {
            deleteResume(resume.id());
            return new GeneratedQuestion("측정은 어떻게 하셨나요?", "test");
        });

        processing.processNext();

        assertThat(requestColumn(followUpRequestId, "discard_reason")).isEqualTo("RESUME_DELETED");
        assertThat(countQuestions(practiceId)).isEqualTo(1);
    }

    @Test
    @DisplayName("음성을 글로 옮기는 동안 이력서를 지우면 결과를 버리고 피드백도 요청하지 않는다")
    void discardsTranscriptionWhenResumeDeletedDuringTranscription() throws Exception {
        Analyzed resume = analyzedResume();
        long practiceId = startPractice(resume.id(), resume.experienceIds().getFirst());
        String body = mockMvc.perform(write(multipart("/api/questions/{id}/voice-answers",
                                currentQuestionId(practiceId))
                        .file(new MockMultipartFile("audio", "answer.webm", "audio/webm;codecs=opus", WEBM))
                        .param("clientRequestId", UUID.randomUUID().toString())
                        .param("durationMs", "5000")))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long answerId = id(body);
        long transcribeRequestId = ((Number) JsonPath.read(body, "$.transcriptionRequest.id")).longValue();
        when(speechToTextClient.transcribe(any())).thenAnswer(invocation -> {
            deleteResume(resume.id());
            return new Transcription("주문 조회를 캐시로 줄였습니다.", 1000, null);
        });

        processing.processNext();

        assertThat(requestColumn(transcribeRequestId, "discard_reason")).isEqualTo("RESUME_DELETED");
        assertThat(jdbcClient.sql("select count(*) from answer_revisions where answer_id = :id")
                .param("id", answerId).query(Integer.class).single()).isZero();
        assertThat(jdbcClient.sql("select count(*) from ai_requests where practice_id = :id and kind = 'FEEDBACK'")
                .param("id", practiceId).query(Integer.class).single()).isZero();
    }

    @Test
    @DisplayName("이력서가 남아 있으면 이력서 연습의 피드백을 그대로 반영한다")
    void appliesResultWhileResumeAlive() throws Exception {
        Analyzed resume = analyzedResume();
        long practiceId = startPractice(resume.id(), resume.experienceIds().getFirst());
        Submitted answer = submitAnswer(currentQuestionId(practiceId));

        processing.processNext();

        assertThat(requestColumn(answer.feedbackRequestId(), "status")).isEqualTo("SUCCEEDED");
        assertThat(countFeedbacks(answer.revisionId())).isEqualTo(1);
    }

    private Analyzed analyzedResume() throws Exception {
        long resumeId = createResume();
        assertThat(processing.processNext()).isTrue();
        List<Long> experienceIds = jdbcClient.sql("""
                        select e.id from resume_experiences e
                        join ai_requests s on s.id = e.ai_request_id
                        where e.resume_id = :id and s.status = 'SUCCEEDED'
                        order by e.order_no
                        """)
                .param("id", resumeId).query(Long.class).list();
        assertThat(experienceIds).hasSize(2);
        return new Analyzed(resumeId, experienceIds);
    }

    private long createResume() throws Exception {
        String body = mockMvc.perform(write(post("/api/resumes")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clientRequestId\":\"" + UUID.randomUUID() + "\",\"title\":\"이력서\",\"content\":"
                                + json(RESUME) + "}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return id(body);
    }

    private void deleteResume(long resumeId) throws Exception {
        mockMvc.perform(write(delete("/api/resumes/{id}", resumeId))).andExpect(status().isNoContent());
    }

    private long startPractice(long resumeId, long experienceId) throws Exception {
        return id(start(startBody(resumeId, experienceId))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString());
    }

    private long createExperiencePractice() throws Exception {
        return id(start("{\"startMode\":\"EXPERIENCE\"}")
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString());
    }

    private ResultActions start(String body) throws Exception {
        return mockMvc.perform(write(post("/api/practices")).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static String startBody(long resumeId, long experienceId) {
        return "{\"startMode\":\"RESUME\",\"resumeId\":" + resumeId + ",\"experienceId\":" + experienceId + "}";
    }

    private ResultActions skip(long questionId) throws Exception {
        return mockMvc.perform(write(post("/api/questions/{id}/skip", questionId)));
    }

    private Submitted submitAnswer(long questionId) throws Exception {
        UUID clientRequestId = UUID.randomUUID();
        String body = mockMvc.perform(write(post("/api/questions/{id}/answers", questionId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clientRequestId\":\"" + clientRequestId
                                + "\",\"content\":\"주문 조회 응답 시간을 캐시로 줄였습니다.\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return new Submitted(clientRequestId, id(body),
                ((Number) JsonPath.read(body, "$.currentRevision.id")).longValue(),
                ((Number) JsonPath.read(body, "$.feedbackRequest.id")).longValue());
    }

    private void expectResumeDeleted(RequestBuilder request) throws Exception {
        mockMvc.perform(request)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RESUME_DELETED"));
    }

    private long currentQuestionId(long practiceId) {
        return jdbcClient.sql("select id from questions where practice_id = :id order by order_no desc limit 1")
                .param("id", practiceId).query(Long.class).single();
    }

    private int countQuestions(long practiceId) {
        return jdbcClient.sql("select count(*) from questions where practice_id = :id")
                .param("id", practiceId).query(Integer.class).single();
    }

    private int countFeedbacks(long revisionId) {
        return jdbcClient.sql("select count(*) from feedback where answer_revision_id = :id")
                .param("id", revisionId).query(Integer.class).single();
    }

    private int countPractices() {
        return jdbcClient.sql("select count(*) from practices where user_id = :userId")
                .param("userId", myUserId).query(Integer.class).single();
    }

    private String requestColumn(long requestId, String column) {
        return jdbcClient.sql("select " + column + "::text from ai_requests where id = :id")
                .param("id", requestId).query(String.class).single();
    }

    private <B extends AbstractMockHttpServletRequestBuilder<B>> B write(B builder) {
        return builder.cookie(me).header("Origin", ORIGIN);
    }

    private static GeneratedExperience experience(String name, GeneratedResumeQuestion... questions) {
        return new GeneratedExperience(name, name + " 설명", List.of(questions));
    }

    private static GeneratedResumeQuestion question(String content, String quote) {
        return new GeneratedResumeQuestion(content, quote);
    }

    private static GeneratedFeedback feedback() {
        return new GeneratedFeedback("관찰", "제안", "EVIDENCE", null, "test");
    }

    private static long id(String body) {
        return ((Number) JsonPath.read(body, "$.id")).longValue();
    }

    private static String json(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"";
    }

    private record Analyzed(long id, List<Long> experienceIds) {
    }

    private record Submitted(UUID clientRequestId, long answerId, long revisionId, long feedbackRequestId) {
    }
}
