package io.interviewcodi.backend.practice.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.interviewcodi.backend.TestcontainersConfiguration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

/**
 * 이력서 스키마(V6)의 제약을 확인한다. 각 테스트는 끝나면 되돌리고, 제약 위반은 테스트의 마지막 문장에서만 낸다
 * (위반 뒤에는 같은 트랜잭션에서 다른 문장을 실행할 수 없다).
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class ResumeSchemaTest {

    private static final AtomicLong NEXT_KAKAO_USER_ID = new AtomicLong(8_000_000L);

    @Autowired
    private JdbcClient jdbcClient;

    private long userId;
    private long resumeId;

    @BeforeEach
    void setUp() {
        userId = jdbcClient.sql("insert into users (kakao_user_id) values (:v) returning id")
                .param("v", NEXT_KAKAO_USER_ID.getAndIncrement())
                .query(Long.class)
                .single();
        resumeId = insertResume("서비스 백엔드 개발 경험\n주문 API 응답 시간을 줄였습니다.");
    }

    @Test
    @DisplayName("분석 요청은 연습 없이 이력서를 가리킨다")
    void analysisRequestPointsToResumeWithoutPractice() {
        long requestId = insertAnalysisRequest(resumeId);

        Boolean withoutPractice = jdbcClient.sql("select practice_id is null from ai_requests where id = :id")
                .param("id", requestId)
                .query(Boolean.class)
                .single();
        assertThat(withoutPractice).isTrue();
    }

    @Test
    @DisplayName("같은 저장 요청으로 이력서를 두 번 만들 수 없다")
    void rejectsDuplicateClientRequest() {
        UUID clientRequestId = UUID.randomUUID();
        insertResume("첫 저장", clientRequestId);

        assertThatThrownBy(() -> insertResume("다시 보낸 저장", clientRequestId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uk_resumes_user_client_request");
    }

    @Test
    @DisplayName("1만 자를 넘는 본문은 거부한다")
    void rejectsContentOverLimit() {
        assertThatThrownBy(() -> insertResume("가".repeat(10_001)))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_resumes_content");
    }

    @Test
    @DisplayName("공백뿐인 본문은 거부한다")
    void rejectsBlankContent() {
        assertThatThrownBy(() -> insertResume(" \n\t "))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_resumes_content");
    }

    @Test
    @DisplayName("분석 요청에 연습을 함께 넣으면 거부한다")
    void rejectsAnalysisRequestWithPractice() {
        long practiceId = insertExperiencePractice();

        assertThatThrownBy(() -> jdbcClient.sql("""
                        insert into ai_requests (practice_id, kind, resume_id)
                        values (:practiceId, 'RESUME_ANALYSIS', :resumeId)
                        """)
                .param("practiceId", practiceId)
                .param("resumeId", resumeId)
                .update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_ai_requests_input");
    }

    @Test
    @DisplayName("피드백 요청은 연습 없이 만들 수 없다")
    void rejectsFeedbackRequestWithoutPractice() {
        assertThatThrownBy(() -> jdbcClient.sql("""
                        insert into ai_requests (kind, resume_id)
                        values ('FEEDBACK', :resumeId)
                        """)
                .param("resumeId", resumeId)
                .update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_ai_requests_input");
    }

    @Test
    @DisplayName("같은 이력서의 처리 중 분석 요청은 하나뿐이다")
    void rejectsSecondActiveAnalysisRequest() {
        insertAnalysisRequest(resumeId);

        assertThatThrownBy(() -> insertAnalysisRequest(resumeId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uk_ai_requests_resume_active");
    }

    @Test
    @DisplayName("이력서 삭제를 사유로 분석 요청을 버릴 수 있다")
    void discardsAnalysisRequestForDeletedResume() {
        long requestId = insertAnalysisRequest(resumeId);

        int updated = jdbcClient.sql("""
                        update ai_requests
                        set status = 'DISCARDED', discard_reason = 'RESUME_DELETED', finished_at = now()
                        where id = :id
                        """)
                .param("id", requestId)
                .update();

        assertThat(updated).isEqualTo(1);
    }

    @Test
    @DisplayName("이력서 연습은 이력서와 경험을 함께 가리킨다")
    void resumePracticePointsToResumeAndExperience() {
        long experienceId = insertExperience(resumeId, insertAnalysisRequest(resumeId), 1);

        long practiceId = insertResumePractice(resumeId, experienceId);

        assertThat(practiceId).isPositive();
    }

    @Test
    @DisplayName("경험 없이 이력서 연습을 만들 수 없다")
    void rejectsResumePracticeWithoutExperience() {
        assertThatThrownBy(() -> jdbcClient.sql("""
                        insert into practices (user_id, start_mode, resume_id)
                        values (:userId, 'RESUME', :resumeId)
                        """)
                .param("userId", userId)
                .param("resumeId", resumeId)
                .update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_practices_resume");
    }

    @Test
    @DisplayName("다른 이력서의 경험으로 연습을 만들 수 없다")
    void rejectsExperienceOfAnotherResume() {
        long otherResumeId = insertResume("다른 이력서");
        long otherExperienceId = insertExperience(otherResumeId, insertAnalysisRequest(otherResumeId), 1);

        assertThatThrownBy(() -> insertResumePractice(resumeId, otherExperienceId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("fk_practices_resume_experience");
    }

    @Test
    @DisplayName("이력서 질문에서 온 연습 질문은 인용문을 함께 저장한다")
    void resumeQuestionKeepsQuote() {
        long experienceId = insertExperience(resumeId, insertAnalysisRequest(resumeId), 1);
        long resumeQuestionId = insertResumeQuestion(experienceId, 1);
        long practiceId = insertResumePractice(resumeId, experienceId);

        long questionId = insertPracticeQuestion(practiceId, 1, resumeQuestionId, "주문 API 응답 시간을 줄였습니다.");

        String quote = jdbcClient.sql("select source_quote from questions where id = :id")
                .param("id", questionId)
                .query(String.class)
                .single();
        assertThat(quote).isEqualTo("주문 API 응답 시간을 줄였습니다.");
    }

    @Test
    @DisplayName("인용문 없는 이력서 질문은 거부한다")
    void rejectsResumeQuestionWithoutQuote() {
        long experienceId = insertExperience(resumeId, insertAnalysisRequest(resumeId), 1);
        long resumeQuestionId = insertResumeQuestion(experienceId, 1);
        long practiceId = insertResumePractice(resumeId, experienceId);

        assertThatThrownBy(() -> insertPracticeQuestion(practiceId, 1, resumeQuestionId, null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_questions_resume");
    }

    @Test
    @DisplayName("한 연습에서 같은 이력서 질문을 두 번 낼 수 없다")
    void rejectsSameResumeQuestionTwiceInPractice() {
        long experienceId = insertExperience(resumeId, insertAnalysisRequest(resumeId), 1);
        long resumeQuestionId = insertResumeQuestion(experienceId, 1);
        long practiceId = insertResumePractice(resumeId, experienceId);
        insertPracticeQuestion(practiceId, 1, resumeQuestionId, "주문 API 응답 시간을 줄였습니다.");

        assertThatThrownBy(() -> insertPracticeQuestion(practiceId, 2, resumeQuestionId, "주문 API 응답 시간을 줄였습니다."))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uk_questions_practice_resume_question");
    }

    @Test
    @DisplayName("고정 질문에는 인용문을 넣을 수 없다")
    void rejectsQuoteOnPresetQuestion() {
        long practiceId = insertExperiencePractice();

        assertThatThrownBy(() -> jdbcClient.sql("""
                        insert into questions (practice_id, order_no, content, source_kind, preset_key, source_quote)
                        values (:practiceId, 1, '프로젝트를 소개해 주세요.', 'EXPERIENCE_PRESET', 'INTRO', '인용문')
                        """)
                .param("practiceId", practiceId)
                .update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_questions_resume");
    }

    private long insertResume(String content) {
        return insertResume(content, UUID.randomUUID());
    }

    private long insertResume(String content, UUID clientRequestId) {
        return jdbcClient.sql("""
                        insert into resumes (user_id, title, content, client_request_id)
                        values (:userId, '백엔드 이력서', :content, :clientRequestId)
                        returning id
                        """)
                .param("userId", userId)
                .param("content", content)
                .param("clientRequestId", clientRequestId)
                .query(Long.class)
                .single();
    }

    private long insertAnalysisRequest(long resumeId) {
        return jdbcClient.sql("""
                        insert into ai_requests (kind, resume_id)
                        values ('RESUME_ANALYSIS', :resumeId)
                        returning id
                        """)
                .param("resumeId", resumeId)
                .query(Long.class)
                .single();
    }

    private long insertExperience(long resumeId, long aiRequestId, int orderNo) {
        return jdbcClient.sql("""
                        insert into resume_experiences (resume_id, ai_request_id, order_no, name, summary)
                        values (:resumeId, :aiRequestId, :orderNo, '주문 서비스', '주문 API 성능 개선')
                        returning id
                        """)
                .param("resumeId", resumeId)
                .param("aiRequestId", aiRequestId)
                .param("orderNo", orderNo)
                .query(Long.class)
                .single();
    }

    private long insertResumeQuestion(long experienceId, int orderNo) {
        return jdbcClient.sql("""
                        insert into resume_questions (resume_experience_id, order_no, content, source_quote)
                        values (:experienceId, :orderNo, '응답 시간을 어떻게 재셨나요?', '주문 API 응답 시간을 줄였습니다.')
                        returning id
                        """)
                .param("experienceId", experienceId)
                .param("orderNo", orderNo)
                .query(Long.class)
                .single();
    }

    private long insertExperiencePractice() {
        return jdbcClient.sql("insert into practices (user_id, start_mode) values (:userId, 'EXPERIENCE') returning id")
                .param("userId", userId)
                .query(Long.class)
                .single();
    }

    private long insertResumePractice(long resumeId, long experienceId) {
        return jdbcClient.sql("""
                        insert into practices (user_id, start_mode, resume_id, resume_experience_id)
                        values (:userId, 'RESUME', :resumeId, :experienceId)
                        returning id
                        """)
                .param("userId", userId)
                .param("resumeId", resumeId)
                .param("experienceId", experienceId)
                .query(Long.class)
                .single();
    }

    private long insertPracticeQuestion(long practiceId, int orderNo, long resumeQuestionId, String quote) {
        return jdbcClient.sql("""
                        insert into questions (practice_id, order_no, content, source_kind, resume_question_id, source_quote)
                        values (:practiceId, :orderNo, '응답 시간을 어떻게 재셨나요?', 'RESUME', :resumeQuestionId, :quote)
                        returning id
                        """)
                .param("practiceId", practiceId)
                .param("orderNo", orderNo)
                .param("resumeQuestionId", resumeQuestionId)
                .param("quote", quote)
                .query(Long.class)
                .single();
    }
}
