package io.interviewcodi.backend.practice.repository;

import io.interviewcodi.backend.practice.domain.AiRequestStatus;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 이력서와 분석 결과(경험). 경험은 성공한 분석 요청의 것만 읽는다. 이력서를 지우면 하위 행은 그대로 두고 이력서의
 * 삭제 상태로 함께 가린다.
 */
@Repository
public class ResumeRepository {

    private final JdbcClient jdbcClient;

    ResumeRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public long insert(long userId, String title, String content, UUID clientRequestId) {
        return jdbcClient.sql("""
                        insert into resumes (user_id, title, content, client_request_id)
                        values (:userId, :title, :content, :clientRequestId)
                        returning id
                        """)
                .param("userId", userId)
                .param("title", title)
                .param("content", content)
                .param("clientRequestId", clientRequestId)
                .query(Long.class)
                .single();
    }

    /** 삭제된 이력서도 찾는다. 같은 저장을 다시 보냈는데 그사이 지운 경우를 서비스가 구분한다. */
    public Optional<ClientRequestMatch> findByClientRequestId(long userId, UUID clientRequestId) {
        return jdbcClient.sql("""
                        select id, deleted_at is not null as deleted
                        from resumes
                        where user_id = :userId and client_request_id = :clientRequestId
                        """)
                .param("userId", userId)
                .param("clientRequestId", clientRequestId)
                .query(ClientRequestMatch.class)
                .optional();
    }

    public int countActive(long userId) {
        return jdbcClient.sql("select count(*) from resumes where user_id = :userId and deleted_at is null")
                .param("userId", userId)
                .query(Integer.class)
                .single();
    }

    public Optional<ResumeRow> findForOwner(long resumeId, long userId) {
        return jdbcClient.sql("""
                        select id, title, content, created_at
                        from resumes
                        where id = :resumeId and user_id = :userId and deleted_at is null
                        """)
                .param("resumeId", resumeId)
                .param("userId", userId)
                .query(ResumeRow.class)
                .optional();
    }

    /** 최신순. 분석 상태는 가장 최근 분석 요청의 것이다. */
    public List<ResumeSummaryRow> findSummaries(long userId) {
        return jdbcClient.sql("""
                        select r.id, r.title, r.created_at, latest.status as analysis_status,
                               (select count(*)
                                from resume_experiences e
                                join ai_requests s on s.id = e.ai_request_id
                                where e.resume_id = r.id and s.status = 'SUCCEEDED'
                                  and e.deleted_at is null) as experience_count
                        from resumes r
                        left join lateral (
                            select status
                            from ai_requests
                            where resume_id = r.id and kind = 'RESUME_ANALYSIS'
                            order by id desc
                            limit 1) latest on true
                        where r.user_id = :userId and r.deleted_at is null
                        order by r.created_at desc, r.id desc
                        """)
                .param("userId", userId)
                .query(ResumeSummaryRow.class)
                .list();
    }

    public List<ExperienceRow> findExperiences(long resumeId) {
        return jdbcClient.sql("""
                        select e.id, e.order_no, e.name, e.summary
                        from resume_experiences e
                        join ai_requests s on s.id = e.ai_request_id
                        where e.resume_id = :resumeId and s.status = 'SUCCEEDED' and e.deleted_at is null
                        order by e.order_no
                        """)
                .param("resumeId", resumeId)
                .query(ExperienceRow.class)
                .list();
    }

    /**
     * 삭제·분석 결과 반영처럼 이력서 상태를 바꾸는 쓰기가 먼저 잠근다. 이 이력서로 한 연습은 연습을 잠근 뒤
     * 이력서를 잠근다(잠금 순서: practices → resumes → ai_requests).
     */
    public boolean lockForOwner(long resumeId, long userId) {
        return jdbcClient.sql("""
                        select id
                        from resumes
                        where id = :resumeId and user_id = :userId and deleted_at is null
                        for update
                        """)
                .param("resumeId", resumeId)
                .param("userId", userId)
                .query(Long.class)
                .optional()
                .isPresent();
    }

    /**
     * 워커가 분석 결과를 반영하기 전에 이력서를 잠근다. 삭제와 같은 행을 잠가, 삭제가 커밋된 뒤에는 결과를 반영하지
     * 않는다.
     *
     * @return 삭제됐는지
     */
    public boolean lockByIdReturningDeleted(long resumeId) {
        return jdbcClient.sql("select deleted_at is not null from resumes where id = :resumeId for update")
                .param("resumeId", resumeId)
                .query(Boolean.class)
                .single();
    }

    public AnalysisSource findAnalysisSource(long resumeId) {
        return jdbcClient.sql("select content, deleted_at is not null as deleted from resumes where id = :resumeId")
                .param("resumeId", resumeId)
                .query(AnalysisSource.class)
                .single();
    }

    public long insertExperience(long resumeId, long aiRequestId, int orderNo, String name, String summary) {
        return jdbcClient.sql("""
                        insert into resume_experiences (resume_id, ai_request_id, order_no, name, summary)
                        values (:resumeId, :aiRequestId, :orderNo, :name, :summary)
                        returning id
                        """)
                .param("resumeId", resumeId)
                .param("aiRequestId", aiRequestId)
                .param("orderNo", orderNo)
                .param("name", name)
                .param("summary", summary)
                .query(Long.class)
                .single();
    }

    public void insertQuestion(long experienceId, int orderNo, String content, String sourceQuote) {
        jdbcClient.sql("""
                        insert into resume_questions (resume_experience_id, order_no, content, source_quote)
                        values (:experienceId, :orderNo, :content, :sourceQuote)
                        """)
                .param("experienceId", experienceId)
                .param("orderNo", orderNo)
                .param("content", content)
                .param("sourceQuote", sourceQuote)
                .update();
    }

    public void softDelete(long resumeId) {
        jdbcClient.sql("update resumes set deleted_at = now(), updated_at = now() where id = :resumeId")
                .param("resumeId", resumeId)
                .update();
    }

    public record ClientRequestMatch(long id, boolean deleted) {
    }

    public record AnalysisSource(String content, boolean deleted) {
    }

    public record ResumeRow(long id, String title, String content, OffsetDateTime createdAt) {
    }

    public record ResumeSummaryRow(long id, String title, OffsetDateTime createdAt, AiRequestStatus analysisStatus,
                                   int experienceCount) {
    }

    public record ExperienceRow(long id, int orderNo, String name, String summary) {
    }
}
