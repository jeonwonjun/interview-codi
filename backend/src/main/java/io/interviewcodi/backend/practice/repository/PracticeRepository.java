package io.interviewcodi.backend.practice.repository;

import io.interviewcodi.backend.practice.domain.CsTopic;
import io.interviewcodi.backend.practice.domain.PracticeStatus;
import io.interviewcodi.backend.practice.domain.StartMode;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class PracticeRepository {

    private final JdbcClient jdbcClient;

    PracticeRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public long insert(long userId, StartMode startMode) {
        return jdbcClient.sql("""
                        insert into practices (user_id, start_mode)
                        values (:userId, :startMode)
                        returning id
                        """)
                .param("userId", userId)
                .param("startMode", startMode.name())
                .query(Long.class)
                .single();
    }

    /** CS 기본 연습. 주제는 생성 시 정하고 이후 바꾸지 않는다. */
    public long insertCs(long userId, CsTopic topic) {
        return jdbcClient.sql("""
                        insert into practices (user_id, start_mode, cs_topic)
                        values (:userId, 'CS', :csTopic)
                        returning id
                        """)
                .param("userId", userId)
                .param("csTopic", topic.name())
                .query(Long.class)
                .single();
    }

    /** 이력서 연습. 경험이 그 이력서의 것인지는 복합 외래 키가 확인한다. */
    public long insertResume(long userId, long resumeId, long resumeExperienceId) {
        return jdbcClient.sql("""
                        insert into practices (user_id, start_mode, resume_id, resume_experience_id)
                        values (:userId, 'RESUME', :resumeId, :resumeExperienceId)
                        returning id
                        """)
                .param("userId", userId)
                .param("resumeId", resumeId)
                .param("resumeExperienceId", resumeExperienceId)
                .query(Long.class)
                .single();
    }

    /**
     * 본인의 삭제되지 않은 연습 행을 잠근다. 진행을 바꾸는 쓰기는 모두 이 잠금을 먼저 잡는다(잠금 순서의 시작).
     * 같은 연습의 답변 제출·마치기·삭제와 워커의 결과 반영이 이 잠금으로 한 줄로 선다.
     * 이력서 연습이면 호출하는 쪽이 이어서 이력서 행을 잠근다.
     */
    public Optional<LockedOwnPractice> lockForOwner(long practiceId, long userId) {
        return jdbcClient.sql("""
                        select status, resume_id, resume_experience_id, cs_topic
                        from practices
                        where id = :practiceId and user_id = :userId and deleted_at is null
                        for update
                        """)
                .param("practiceId", practiceId)
                .param("userId", userId)
                .query(LockedOwnPractice.class)
                .optional();
    }

    public Optional<PracticeRow> findForOwner(long practiceId, long userId) {
        return jdbcClient.sql("""
                        select id, start_mode, status, created_at, completed_at, resume_id, resume_experience_id,
                               cs_topic
                        from practices
                        where id = :practiceId and user_id = :userId and deleted_at is null
                        """)
                .param("practiceId", practiceId)
                .param("userId", userId)
                .query(PracticeRow.class)
                .optional();
    }

    public List<PracticeSummaryRow> findSummaries(long userId) {
        return jdbcClient.sql("""
                        select p.id, p.start_mode, p.status, p.created_at, p.completed_at, p.cs_topic,
                               (select count(*) from questions q
                                where q.practice_id = p.id and q.deleted_at is null) as question_count,
                               (select count(*) from answers a
                                join questions q on q.id = a.question_id
                                where q.practice_id = p.id and q.deleted_at is null and a.deleted_at is null)
                                       as answer_count,
                               (select max(a.created_at) from answers a
                                join questions q on q.id = a.question_id
                                where q.practice_id = p.id and q.deleted_at is null and a.deleted_at is null)
                                       as last_answered_at,
                               r.deleted_at is not null as resume_deleted,
                               (select left(q.content, 100) from questions q
                                where q.practice_id = p.id and q.deleted_at is null
                                order by q.order_no limit 1) as first_question
                        from practices p
                        left join resumes r on r.id = p.resume_id
                        where p.user_id = :userId and p.deleted_at is null
                        order by p.created_at desc, p.id desc
                        """)
                .param("userId", userId)
                .query(PracticeSummaryRow.class)
                .list();
    }

    public void complete(long practiceId) {
        jdbcClient.sql("""
                        update practices
                        set status = 'COMPLETED', completed_at = now(), updated_at = now()
                        where id = :practiceId and status = 'IN_PROGRESS'
                        """)
                .param("practiceId", practiceId)
                .update();
    }

    public void softDelete(long practiceId) {
        jdbcClient.sql("""
                        update practices
                        set deleted_at = now(), updated_at = now()
                        where id = :practiceId and deleted_at is null
                        """)
                .param("practiceId", practiceId)
                .update();
    }

    /** 탈퇴: 사용자의 남은 연습을 모두 논리 삭제한다. */
    public int softDeleteAllOf(long userId) {
        return jdbcClient.sql("""
                        update practices
                        set deleted_at = now(), updated_at = now()
                        where user_id = :userId and deleted_at is null
                        """)
                .param("userId", userId)
                .update();
    }

    /** 워커가 결과를 반영할 때 연습 행을 잠근다. 사용자 요청과 같은 잠금 순서(연습 → 이력서 → 요청)를 지킨다. */
    public Optional<LockedPractice> lockById(long practiceId) {
        return jdbcClient.sql("""
                        select status, deleted_at is not null as deleted, resume_id
                        from practices
                        where id = :practiceId
                        for update
                        """)
                .param("practiceId", practiceId)
                .query(LockedPractice.class)
                .optional();
    }

    public record PracticeRow(long id, StartMode startMode, PracticeStatus status, OffsetDateTime createdAt,
                              OffsetDateTime completedAt, Long resumeId, Long resumeExperienceId, String csTopic) {
    }

    /** @param resumeId 이력서 연습이 아니면 null */
    public record LockedOwnPractice(PracticeStatus status, Long resumeId, Long resumeExperienceId, CsTopic csTopic) {
    }

    public record PracticeSummaryRow(long id, StartMode startMode, PracticeStatus status, OffsetDateTime createdAt,
                                     OffsetDateTime completedAt, String csTopic, int questionCount, int answerCount,
                                     OffsetDateTime lastAnsweredAt, boolean resumeDeleted, String firstQuestion) {
    }

    public record LockedPractice(PracticeStatus status, boolean deleted, Long resumeId) {
    }
}
