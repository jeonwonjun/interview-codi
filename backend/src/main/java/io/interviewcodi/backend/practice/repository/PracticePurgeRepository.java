package io.interviewcodi.backend.practice.repository;

import java.time.Duration;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 지운 연습·이력서의 파기(실제 삭제). 다른 쿼리는 모두 논리 삭제만 한다(결정 기록 0011).
 * <p>
 * 파기 대상은 {@code for update skip locked}로 잠가 고른다. 워커가 결과를 반영하느라 잠근 연습·이력서는 건너뛰고 다음
 * 실행에서 지운다. 임대가 아직 끝나지 않은 처리 중 요청이 있는 연습·이력서도 건너뛴다.
 */
@Repository
public class PracticePurgeRepository {

    private final JdbcClient jdbcClient;

    PracticePurgeRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    /** 지운 지 {@code retention}이 지난 연습. */
    public List<Long> lockExpiredPractices(Duration retention, int limit) {
        return jdbcClient.sql("""
                        select p.id
                        from practices p
                        where p.deleted_at < now() - make_interval(secs => :retentionSeconds)
                          and not exists (select 1 from ai_requests r
                                          where r.practice_id = p.id and r.status = 'RUNNING' and r.lease_until > now())
                        order by p.id
                        limit :limit
                        for update of p skip locked
                        """)
                .param("retentionSeconds", retention.toSeconds())
                .param("limit", limit)
                .query(Long.class)
                .list();
    }

    /** 탈퇴한 사용자의 연습. 탈퇴와 같은 순간에 만들어져 삭제 표시가 없는 연습도 포함한다. */
    public List<Long> lockPracticesOf(long userId, int limit) {
        return jdbcClient.sql("""
                        select p.id
                        from practices p
                        where p.user_id = :userId
                          and not exists (select 1 from ai_requests r
                                          where r.practice_id = p.id and r.status = 'RUNNING' and r.lease_until > now())
                        order by p.id
                        limit :limit
                        for update of p skip locked
                        """)
                .param("userId", userId)
                .param("limit", limit)
                .query(Long.class)
                .list();
    }

    public List<String> findRecordingKeys(List<Long> practiceIds) {
        return jdbcClient.sql("""
                        select rc.storage_key
                        from recordings rc
                        join answers a on a.id = rc.answer_id
                        join questions q on q.id = a.question_id
                        where q.practice_id in (:practiceIds)
                        """)
                .param("practiceIds", practiceIds)
                .query(String.class)
                .list();
    }

    /**
     * 연습과 질문·답변·버전·녹음 행·AI 요청·피드백을 지운다. 질문 → 답변 → 버전 → 질문(꼬리질문의 근거)으로 외래 키가
     * 돌기 때문에 한 문장으로 지운다. 외래 키는 문장이 끝날 때 확인한다.
     */
    public int deletePractices(List<Long> practiceIds) {
        return jdbcClient.sql("""
                        with target_questions as (
                            select id from questions where practice_id in (:practiceIds)
                        ), target_answers as (
                            select id from answers where question_id in (select id from target_questions)
                        ), deleted_feedback as (
                            delete from feedback
                            where answer_revision_id in (select id from answer_revisions
                                                         where answer_id in (select id from target_answers))
                        ), deleted_requests as (
                            delete from ai_requests where practice_id in (:practiceIds)
                        ), deleted_recordings as (
                            delete from recordings where answer_id in (select id from target_answers)
                        ), deleted_revisions as (
                            delete from answer_revisions where answer_id in (select id from target_answers)
                        ), deleted_answers as (
                            delete from answers where id in (select id from target_answers)
                        ), deleted_questions as (
                            delete from questions where id in (select id from target_questions)
                        )
                        delete from practices where id in (:practiceIds)
                        """)
                .param("practiceIds", practiceIds)
                .update();
    }

    /** 지운 지 {@code retention}이 지났고, 이 이력서로 한 연습이 하나도 남지 않은 이력서. */
    public List<Long> lockExpiredUnusedResumes(Duration retention, int limit) {
        return jdbcClient.sql("""
                        select r.id
                        from resumes r
                        where r.deleted_at < now() - make_interval(secs => :retentionSeconds)
                          and not exists (select 1 from practices p where p.resume_id = r.id)
                          and not exists (select 1 from ai_requests a
                                          where a.resume_id = r.id and a.status = 'RUNNING' and a.lease_until > now())
                        order by r.id
                        limit :limit
                        for update of r skip locked
                        """)
                .param("retentionSeconds", retention.toSeconds())
                .param("limit", limit)
                .query(Long.class)
                .list();
    }

    /** 탈퇴한 사용자의 이력서 중 이 이력서로 한 연습이 남지 않은 것. 연습을 먼저 파기한 뒤 부른다. */
    public List<Long> lockUnusedResumesOf(long userId, int limit) {
        return jdbcClient.sql("""
                        select r.id
                        from resumes r
                        where r.user_id = :userId
                          and not exists (select 1 from practices p where p.resume_id = r.id)
                          and not exists (select 1 from ai_requests a
                                          where a.resume_id = r.id and a.status = 'RUNNING' and a.lease_until > now())
                        order by r.id
                        limit :limit
                        for update of r skip locked
                        """)
                .param("userId", userId)
                .param("limit", limit)
                .query(Long.class)
                .list();
    }

    /** 이력서와 분석 결과(경험·이력서 질문·분석 요청)를 지운다. */
    public int deleteResumes(List<Long> resumeIds) {
        return jdbcClient.sql("""
                        with deleted_questions as (
                            delete from resume_questions
                            where resume_experience_id in (select id from resume_experiences
                                                           where resume_id in (:resumeIds))
                        ), deleted_experiences as (
                            delete from resume_experiences where resume_id in (:resumeIds)
                        ), deleted_requests as (
                            delete from ai_requests where resume_id in (:resumeIds)
                        )
                        delete from resumes where id in (:resumeIds)
                        """)
                .param("resumeIds", resumeIds)
                .update();
    }

    /** 지운 지 {@code retention}이 지났지만 이 이력서로 한 연습이 남아 있고, 본문을 아직 지우지 않은 이력서. */
    public List<Long> lockExpiredUsedResumesWithContent(Duration retention, int limit) {
        return jdbcClient.sql("""
                        select r.id
                        from resumes r
                        where r.deleted_at < now() - make_interval(secs => :retentionSeconds)
                          and r.content is not null
                          and exists (select 1 from practices p where p.resume_id = r.id)
                          and not exists (select 1 from ai_requests a
                                          where a.resume_id = r.id and a.status = 'RUNNING' and a.lease_until > now())
                        order by r.id
                        limit :limit
                        for update of r skip locked
                        """)
                .param("retentionSeconds", retention.toSeconds())
                .param("limit", limit)
                .query(Long.class)
                .list();
    }

    /**
     * 남은 연습 기록이 보여 주는 이력서 제목과 경험 이름만 남긴다. 본문과 경험 요약, 연습에서 쓰지 않은 이력서 질문, 어느
     * 연습도 고르지 않은 경험을 지운다. 연습에서 쓴 이력서 질문은 연습 질문에 복사된 내용과 같아 남긴다.
     */
    public void eraseResumeContents(List<Long> resumeIds) {
        jdbcClient.sql("update resumes set content = null, updated_at = now() where id in (:resumeIds)")
                .param("resumeIds", resumeIds)
                .update();
        jdbcClient.sql("""
                        delete from resume_questions rq
                        using resume_experiences e
                        where e.id = rq.resume_experience_id and e.resume_id in (:resumeIds)
                          and not exists (select 1 from questions q where q.resume_question_id = rq.id)
                        """)
                .param("resumeIds", resumeIds)
                .update();
        jdbcClient.sql("""
                        delete from resume_experiences e
                        where e.resume_id in (:resumeIds)
                          and not exists (select 1 from practices p where p.resume_experience_id = e.id)
                          and not exists (select 1 from resume_questions rq where rq.resume_experience_id = e.id)
                        """)
                .param("resumeIds", resumeIds)
                .update();
        jdbcClient.sql("update resume_experiences set summary = null where resume_id in (:resumeIds)")
                .param("resumeIds", resumeIds)
                .update();
    }
}
