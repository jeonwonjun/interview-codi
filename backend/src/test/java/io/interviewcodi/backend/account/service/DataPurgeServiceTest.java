package io.interviewcodi.backend.account.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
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
import io.interviewcodi.backend.practice.service.AiRequestProcessingService;
import io.interviewcodi.backend.practice.storage.RecordingStorage;
import io.interviewcodi.backend.user.service.UserAccountService;
import jakarta.servlet.http.Cookie;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.session.SessionRepository;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

/**
 * 지운 자료의 파기. 자료는 API로 만들고 지운 뒤, 삭제 시각을 과거로 옮겨 보관 기간(30일)이 지난 상태를 만든다.
 * 워커 스케줄은 꺼 두고 {@link AiRequestProcessingService}를 직접 부른다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class DataPurgeServiceTest {

    private static final String ORIGIN = "http://localhost";
    private static final AtomicLong NEXT_KAKAO_USER_ID = new AtomicLong(14_000_000L);
    private static final byte[] WEBM = {0x1A, 0x45, (byte) 0xDF, (byte) 0xA3, 0x01, 0x02, 0x03, 0x04};
    private static final String RESUME = """
            주문 서비스 백엔드
            - 주문 조회 API 응답 시간을 1200ms에서 300ms로 줄였습니다.
            - 결제 실패 시 재시도 큐를 도입했습니다.

            사내 위키 검색 개선
            - 검색 색인을 매일 새로 만들도록 바꿨습니다.
            """;

    @Autowired
    private DataPurgeService dataPurgeService;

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

    @Value("${practice.recording.local-dir}")
    private Path recordingRoot;

    @MockitoSpyBean
    private RecordingStorage recordingStorage;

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
                new GeneratedExperience("주문 서비스", "주문 조회와 결제", List.of(
                        new GeneratedResumeQuestion("응답 시간은 어떻게 재셨나요?",
                                "주문 조회 API 응답 시간을 1200ms에서 300ms로 줄였습니다."),
                        new GeneratedResumeQuestion("재시도 큐는 왜 도입하셨나요?", "결제 실패 시 재시도 큐를 도입했습니다."))),
                new GeneratedExperience("사내 위키 검색", "검색 색인", List.of(
                        new GeneratedResumeQuestion("색인을 매일 새로 만든 이유는 무엇인가요?",
                                "검색 색인을 매일 새로 만들도록 바꿨습니다.")))),
                "test"));
        when(feedbackGenerator.generate(any()))
                .thenReturn(new GeneratedFeedback("관찰", "제안", "EVIDENCE", null, "test"));
        when(followUpGenerator.generate(any())).thenReturn(new GeneratedQuestion("측정은 어떻게 하셨나요?", "test"));
        when(speechToTextClient.transcribe(any())).thenReturn(new Transcription("캐시로 줄였습니다.", 1000, null));
    }

    @Test
    @DisplayName("지운 지 30일이 지난 연습은 질문·답변·피드백·꼬리질문·녹음 파일까지 파기한다")
    void purgesExpiredPracticeWithEverythingUnderIt() throws Exception {
        long practiceId = createExperiencePractice();
        long revisionId = submitTextAnswer(currentQuestionId(practiceId));
        processing.processNext();
        mockMvc.perform(write(post("/api/practices/{id}/follow-up-requests", practiceId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"answerRevisionId\":" + revisionId + "}"))
                .andExpect(status().isAccepted());
        processing.processNext();
        Path recording = submitVoiceAnswer(currentQuestionId(practiceId));
        processing.processNext();
        processing.processNext();
        assertThat(count("feedback f join answer_revisions r on r.id = f.answer_revision_id "
                + "join answers a on a.id = r.answer_id join questions q on q.id = a.question_id",
                "q.practice_id", practiceId)).as("텍스트·음성 답변 모두 피드백을 받았다").isEqualTo(2);
        assertThat(recording).exists();
        assertThat(count("questions", "practice_id", practiceId))
                .as("꼬리질문이 앞 답변 버전을 가리켜 질문 → 답변 → 버전 → 질문으로 외래 키가 돈다").isEqualTo(2);
        deletePractice(practiceId);
        long recentlyDeleted = createExperiencePractice();
        deletePractice(recentlyDeleted);
        long alive = createExperiencePractice();
        backdate("practices", practiceId, 31);
        backdate("practices", recentlyDeleted, 29);

        dataPurgeService.purgeExpired();

        assertThat(count("practices", "id", practiceId)).isZero();
        assertThat(count("questions", "practice_id", practiceId)).isZero();
        assertThat(count("ai_requests", "practice_id", practiceId)).isZero();
        assertThat(count("answers a join questions q on q.id = a.question_id", "q.practice_id", practiceId)).isZero();
        assertThat(count("recordings", "storage_key", recordingRoot.relativize(recording).toString())).isZero();
        assertThat(recording).doesNotExist();
        assertThat(count("practices", "id", recentlyDeleted)).as("지운 지 30일이 안 됐다").isEqualTo(1);
        assertThat(count("practices", "id", alive)).isEqualTo(1);
    }

    @Test
    @Transactional
    @DisplayName("삭제 시각이 정확히 30일 전이면 보관하고 30일을 넘긴 연습부터 파기한다")
    void purgesOnlyAfterRetention() throws Exception {
        // 한 트랜잭션에서 PostgreSQL의 now()가 같으므로 실행 시간에 영향받지 않는다.
        long practiceId = createExperiencePractice();
        deletePractice(practiceId);
        jdbcClient.sql("update practices set deleted_at = now() - interval '720 hours' where id = :id")
                .param("id", practiceId).update();

        dataPurgeService.purgeExpired();

        assertThat(count("practices", "id", practiceId)).isEqualTo(1);
        jdbcClient.sql("update practices set deleted_at = deleted_at - interval '1 microsecond' where id = :id")
                .param("id", practiceId).update();
        dataPurgeService.purgeExpired();

        assertThat(count("practices", "id", practiceId)).isZero();
    }

    @Test
    @DisplayName("녹음 파일 삭제가 실패하면 연습과 하위 행을 복구하고 다음 실행에서 파일까지 파기한다")
    void retriesFailedRecordingDeletion() throws Exception {
        long practiceId = createExperiencePractice();
        long questionId = currentQuestionId(practiceId);
        Path recording = submitVoiceAnswer(questionId);
        String key = recordingRoot.relativize(recording).toString();
        deletePractice(practiceId);
        backdate("practices", practiceId, 31);
        UncheckedIOException failure = new UncheckedIOException(new IOException("녹음 파일 삭제 실패"));
        doThrow(failure).doCallRealMethod().when(recordingStorage).delete(key);

        assertThatThrownBy(dataPurgeService::purgeExpired).isSameAs(failure);

        assertThat(count("practices", "id", practiceId)).isEqualTo(1);
        assertThat(count("questions", "practice_id", practiceId)).isEqualTo(1);
        assertThat(count("answers", "question_id", questionId)).isEqualTo(1);
        assertThat(count("ai_requests", "practice_id", practiceId)).isEqualTo(1);
        assertThat(count("recordings", "storage_key", key)).isEqualTo(1);
        assertThat(recording).exists();
        mockMvc.perform(get("/api/practices/{id}", practiceId).cookie(me)).andExpect(status().isNotFound());

        dataPurgeService.purgeExpired();

        assertThat(count("practices", "id", practiceId)).isZero();
        assertThat(count("questions", "practice_id", practiceId)).isZero();
        assertThat(count("answers", "question_id", questionId)).isZero();
        assertThat(count("ai_requests", "practice_id", practiceId)).isZero();
        assertThat(count("recordings", "storage_key", key)).isZero();
        assertThat(recording).doesNotExist();
    }

    @Test
    @DisplayName("지운 지 30일이 지난 이력서로 한 연습이 없으면 이력서와 분석 결과를 모두 파기한다")
    void purgesExpiredResumeWithoutPractices() throws Exception {
        long resumeId = analyzedResume();
        deleteResume(resumeId);
        backdate("resumes", resumeId, 31);

        dataPurgeService.purgeExpired();

        assertThat(count("resumes", "id", resumeId)).isZero();
        assertThat(count("resume_experiences", "resume_id", resumeId)).isZero();
        assertThat(count("ai_requests", "resume_id", resumeId)).isZero();
    }

    @Test
    @DisplayName("지운 이력서로 한 연습이 남아 있으면 기록에 보이는 이름만 남기고, 그 연습까지 파기되면 이력서도 파기한다")
    void erasesResumeContentWhilePracticeRemains() throws Exception {
        long resumeId = analyzedResume();
        List<Long> experienceIds = jdbcClient.sql("""
                        select id from resume_experiences where resume_id = :id order by order_no
                        """)
                .param("id", resumeId).query(Long.class).list();
        long practiceId = startResumePractice(resumeId, experienceIds.getFirst());
        deleteResume(resumeId);
        backdate("resumes", resumeId, 31);

        dataPurgeService.purgeExpired();

        assertThat(jdbcClient.sql("select content is null from resumes where id = :id")
                .param("id", resumeId).query(Boolean.class).single()).as("본문을 지웠다").isTrue();
        assertThat(jdbcClient.sql("select id from resume_experiences where resume_id = :id")
                .param("id", resumeId).query(Long.class).list())
                .as("연습이 고른 경험만 남는다").containsExactly(experienceIds.getFirst());
        assertThat(jdbcClient.sql("select summary from resume_experiences where resume_id = :id")
                .param("id", resumeId).query(String.class).list()).containsOnlyNulls();
        assertThat(jdbcClient.sql("""
                        select rq.content from resume_questions rq
                        join resume_experiences e on e.id = rq.resume_experience_id
                        where e.resume_id = :id
                        """)
                .param("id", resumeId).query(String.class).list())
                .as("연습에서 쓴 질문만 남는다").containsExactly("응답 시간은 어떻게 재셨나요?");
        mockMvc.perform(get("/api/practices/{id}", practiceId).cookie(me))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.resume.title").value("백엔드 이력서"))
                .andExpect(jsonPath("$.resume.experienceName").value("주문 서비스"))
                .andExpect(jsonPath("$.resume.deleted").value(true))
                .andExpect(jsonPath("$.questions[0].sourceQuote")
                        .value("주문 조회 API 응답 시간을 1200ms에서 300ms로 줄였습니다."));

        deletePractice(practiceId);
        backdate("practices", practiceId, 31);
        dataPurgeService.purgeExpired();

        assertThat(count("practices", "id", practiceId)).isZero();
        assertThat(count("resumes", "id", resumeId)).isZero();
    }

    @Test
    @DisplayName("탈퇴한 지 30일이 지나면 삭제 표시가 없는 연습까지 모두 파기하고 회원 행도 지운다")
    void purgesWithdrawnUserCompletely() throws Exception {
        long practiceId = createExperiencePractice();
        long resumeId = analyzedResume();
        mockMvc.perform(write(delete("/api/me"))).andExpect(status().isNoContent());
        // 탈퇴와 같은 순간에 만들어져 삭제 표시가 남지 않은 연습(결정 기록 0011의 남는 틈).
        long racedPracticeId = jdbcClient.sql("""
                        insert into practices (user_id, start_mode) values (:userId, 'EXPERIENCE') returning id
                        """)
                .param("userId", myUserId).query(Long.class).single();
        backdate("users", myUserId, 31);
        long recentlyWithdrawn = userAccountService.findOrCreateByKakaoUserId(NEXT_KAKAO_USER_ID.incrementAndGet());
        jdbcClient.sql("update users set deleted_at = now() - interval '29 days' where id = :id")
                .param("id", recentlyWithdrawn).update();

        dataPurgeService.purgeExpired();

        assertThat(count("users", "id", myUserId)).isZero();
        assertThat(count("practices", "id", practiceId)).isZero();
        assertThat(count("practices", "id", racedPracticeId)).isZero();
        assertThat(count("resumes", "id", resumeId)).isZero();
        assertThat(count("users", "id", recentlyWithdrawn)).as("탈퇴한 지 30일이 안 됐다").isEqualTo(1);
    }

    @Test
    @DisplayName("워커가 처리 중인 요청이 있는 연습은 이번에 파기하지 않는다")
    void skipsPracticeWithRunningRequest() throws Exception {
        long practiceId = createExperiencePractice();
        submitTextAnswer(currentQuestionId(practiceId));
        deletePractice(practiceId);
        backdate("practices", practiceId, 31);
        jdbcClient.sql("""
                        update ai_requests
                        set status = 'RUNNING', discard_reason = null, finished_at = null,
                            lease_token = gen_random_uuid(), lease_until = now() + interval '1 minute'
                        where practice_id = :id
                        """)
                .param("id", practiceId).update();

        dataPurgeService.purgeExpired();

        assertThat(count("practices", "id", practiceId)).isEqualTo(1);
    }

    private long createExperiencePractice() throws Exception {
        String body = mockMvc.perform(write(post("/api/practices")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"startMode\":\"EXPERIENCE\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return id(body);
    }

    private long startResumePractice(long resumeId, long experienceId) throws Exception {
        String body = mockMvc.perform(write(post("/api/practices")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"startMode\":\"RESUME\",\"resumeId\":" + resumeId + ",\"experienceId\":"
                                + experienceId + "}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return id(body);
    }

    private long analyzedResume() throws Exception {
        String body = mockMvc.perform(write(post("/api/resumes")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clientRequestId\":\"" + UUID.randomUUID() + "\",\"title\":\"백엔드 이력서\","
                                + "\"content\":" + json(RESUME) + "}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        assertThat(processing.processNext()).isTrue();
        return id(body);
    }

    /** @return 다음 버전 ID */
    private long submitTextAnswer(long questionId) throws Exception {
        String body = mockMvc.perform(write(post("/api/questions/{id}/answers", questionId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clientRequestId\":\"" + UUID.randomUUID()
                                + "\",\"content\":\"주문 조회 응답 시간을 캐시로 줄였습니다.\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(body, "$.currentRevision.id")).longValue();
    }

    /** @return 저장된 녹음 파일 경로 */
    private Path submitVoiceAnswer(long questionId) throws Exception {
        String body = mockMvc.perform(write(multipart("/api/questions/{id}/voice-answers", questionId)
                        .file(new MockMultipartFile("audio", "answer.webm", "audio/webm;codecs=opus", WEBM))
                        .param("clientRequestId", UUID.randomUUID().toString())
                        .param("durationMs", "5000")))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String storageKey = jdbcClient.sql("select storage_key from recordings where answer_id = :id")
                .param("id", id(body)).query(String.class).single();
        Path file = recordingRoot.resolve(storageKey);
        assertThat(Files.isRegularFile(file)).isTrue();
        return file;
    }

    private void deletePractice(long practiceId) throws Exception {
        mockMvc.perform(write(delete("/api/practices/{id}", practiceId))).andExpect(status().isNoContent());
    }

    private void deleteResume(long resumeId) throws Exception {
        mockMvc.perform(write(delete("/api/resumes/{id}", resumeId))).andExpect(status().isNoContent());
    }

    /** 지운 시각을 {@code days}일 전으로 옮긴다. */
    private void backdate(String table, long id, int days) {
        jdbcClient.sql("update " + table + " set deleted_at = now() - make_interval(days => :days) where id = :id")
                .param("days", days).param("id", id).update();
    }

    private long currentQuestionId(long practiceId) {
        return jdbcClient.sql("select id from questions where practice_id = :id order by order_no desc limit 1")
                .param("id", practiceId).query(Long.class).single();
    }

    private int count(String from, String column, Object value) {
        return jdbcClient.sql("select count(*) from " + from + " where " + column + " = :value")
                .param("value", value).query(Integer.class).single();
    }

    private <B extends AbstractMockHttpServletRequestBuilder<B>> B write(B builder) {
        return builder.cookie(me).header("Origin", ORIGIN);
    }

    private static long id(String body) {
        return ((Number) JsonPath.read(body, "$.id")).longValue();
    }

    private static String json(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"";
    }
}
