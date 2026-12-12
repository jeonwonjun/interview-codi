package io.interviewcodi.backend.practice.repository;

import io.interviewcodi.backend.practice.domain.InputMode;
import io.interviewcodi.backend.practice.domain.InterviewStep;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class AnswerRepository {

    private final JdbcClient jdbcClient;

    AnswerRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public Optional<Long> findIdByClientRequestId(long questionId, UUID clientRequestId) {
        return jdbcClient.sql("""
                        select id
                        from answers
                        where question_id = :questionId and client_request_id = :clientRequestId
                        """)
                .param("questionId", questionId)
                .param("clientRequestId", clientRequestId)
                .query(Long.class)
                .optional();
    }

    /** 다음 시도 번호. 호출하는 쪽이 연습 행을 잠그고 있어 같은 번호를 두 번 내지 않는다. */
    public int nextAttemptNo(long questionId) {
        return jdbcClient.sql("""
                        select coalesce(max(attempt_no), 0) + 1
                        from answers
                        where question_id = :questionId
                        """)
                .param("questionId", questionId)
                .query(Integer.class)
                .single();
    }

    public long insertAnswer(long questionId, int attemptNo, UUID clientRequestId, InputMode inputMode) {
        return jdbcClient.sql("""
                        insert into answers (question_id, attempt_no, client_request_id, input_mode)
                        values (:questionId, :attemptNo, :clientRequestId, :inputMode)
                        returning id
                        """)
                .param("questionId", questionId)
                .param("attemptNo", attemptNo)
                .param("clientRequestId", clientRequestId)
                .param("inputMode", inputMode.name())
                .query(Long.class)
                .single();
    }

    public long insertRevision(long answerId, int revisionNo, String content) {
        return jdbcClient.sql("""
                        insert into answer_revisions (answer_id, revision_no, content)
                        values (:answerId, :revisionNo, :content)
                        returning id
                        """)
                .param("answerId", answerId)
                .param("revisionNo", revisionNo)
                .param("content", content)
                .query(Long.class)
                .single();
    }

    /**
     * 답변 시도별 현재 버전(삭제되지 않은 가장 큰 revision_no). 인식이 끝나지 않은 음성 시도는 버전 칸이 비어 있다.
     * 연습의 삭제 확인은 호출하는 쪽이 한다.
     */
    public List<AttemptRow> findAttemptsWithCurrentRevision(long practiceId) {
        return jdbcClient.sql("""
                        select a.id, a.question_id, a.attempt_no, a.input_mode,
                               r.id as revision_id, r.revision_no, r.content
                        from answers a
                        join questions q on q.id = a.question_id
                        left join lateral (
                            select id, revision_no, content from answer_revisions
                            where answer_id = a.id and deleted_at is null
                            order by revision_no desc limit 1) r on true
                        where q.practice_id = :practiceId and q.deleted_at is null and a.deleted_at is null
                        order by a.id
                        """)
                .param("practiceId", practiceId)
                .query(AttemptRow.class)
                .list();
    }

    public Optional<AttemptRow> findAttemptWithCurrentRevision(long answerId) {
        return jdbcClient.sql("""
                        select a.id, a.question_id, a.attempt_no, a.input_mode,
                               r.id as revision_id, r.revision_no, r.content
                        from answers a
                        left join lateral (
                            select id, revision_no, content from answer_revisions
                            where answer_id = a.id and deleted_at is null
                            order by revision_no desc limit 1) r on true
                        where a.id = :answerId and a.deleted_at is null
                        """)
                .param("answerId", answerId)
                .query(AttemptRow.class)
                .optional();
    }

    /** 삭제되지 않았고, 같은 시도에 더 큰 버전이 없으면 현재 버전이다. */
    public boolean isCurrentRevision(long revisionId) {
        return jdbcClient.sql("""
                        select count(*)
                        from answer_revisions r
                        join answers a on a.id = r.answer_id and a.deleted_at is null
                        where r.id = :revisionId and r.deleted_at is null
                          and not exists (
                              select 1 from answer_revisions newer
                              where newer.answer_id = r.answer_id and newer.revision_no > r.revision_no
                                and newer.deleted_at is null)
                        """)
                .param("revisionId", revisionId)
                .query(Integer.class)
                .single() == 1;
    }

    /** 본인의 삭제되지 않은 연습에 속한 버전이면 그 연습 ID. */
    public Optional<Long> findPracticeIdForOwner(long revisionId, long userId) {
        return jdbcClient.sql("""
                        select p.id
                        from answer_revisions r
                        join answers a on a.id = r.answer_id and a.deleted_at is null
                        join questions q on q.id = a.question_id and q.deleted_at is null
                        join practices p on p.id = q.practice_id
                        where r.id = :revisionId and r.deleted_at is null
                          and p.user_id = :userId and p.deleted_at is null
                        """)
                .param("revisionId", revisionId)
                .param("userId", userId)
                .query(Long.class)
                .optional();
    }

    /**
     * 피드백 생성 입력: 질문 문구, 이 버전의 본문, 그리고 재답변이면 직전 시도의 현재 버전 피드백이 제안한 개선점.
     */
    public FeedbackSource findFeedbackSource(long revisionId) {
        return jdbcClient.sql("""
                        select q.content as question, r.content as answer,
                               (select f.suggestion
                                from answers prev
                                join lateral (
                                    select pr.id from answer_revisions pr
                                    where pr.answer_id = prev.id and pr.deleted_at is null
                                    order by pr.revision_no desc limit 1) prev_rev on true
                                join feedback f on f.answer_revision_id = prev_rev.id and f.deleted_at is null
                                where prev.question_id = a.question_id and prev.attempt_no = a.attempt_no - 1
                                  and prev.deleted_at is null) as previous_suggestion
                        from answer_revisions r
                        join answers a on a.id = r.answer_id
                        join questions q on q.id = a.question_id
                        where r.id = :revisionId
                        """)
                .param("revisionId", revisionId)
                .query(FeedbackSource.class)
                .single();
    }

    /** 본인의 삭제되지 않은 연습에 속한 답변 시도면 그 연습 ID. */
    public Optional<Long> findPracticeIdForOwnerByAnswer(long answerId, long userId) {
        return jdbcClient.sql("""
                        select p.id
                        from answers a
                        join questions q on q.id = a.question_id and q.deleted_at is null
                        join practices p on p.id = q.practice_id
                        where a.id = :answerId and a.deleted_at is null
                          and p.user_id = :userId and p.deleted_at is null
                        """)
                .param("answerId", answerId)
                .param("userId", userId)
                .query(Long.class)
                .optional();
    }

    /** 재답변이 제출되면 이전 시도의 최신 교정본도 꼬리질문의 출발점으로 쓸 수 없다. */
    public boolean isLatestAttempt(long revisionId) {
        return jdbcClient.sql("""
                        select exists (
                            select 1 from answer_revisions r
                            join answers a on a.id = r.answer_id and a.deleted_at is null
                            where r.id = :revisionId and r.deleted_at is null
                              and not exists (
                                  select 1 from answers newer
                                  where newer.question_id = a.question_id and newer.attempt_no > a.attempt_no
                                    and newer.deleted_at is null))
                        """)
                .param("revisionId", revisionId)
                .query(Boolean.class)
                .single();
    }

    /** 현재 질문 또는 그 꼬리질문을 시작한 원 질문. 다음 기본 질문을 넘겨받으면 앞선 대화와 분리한다. */
    public InterviewSource findInterviewSource(long revisionId) {
        return jdbcClient.sql("""
                        select p.cs_topic, base.preset_key, base.order_no as start_order, q.order_no as current_order,
                               f.suggestion_focus, coalesce(f.next_step, 'PROBE') as next_step
                        from answer_revisions r
                        join answers a on a.id = r.answer_id and a.deleted_at is null
                        join questions q on q.id = a.question_id and q.deleted_at is null
                        join practices p on p.id = q.practice_id and p.deleted_at is null
                        join lateral (
                            select preset_key, order_no from questions
                            where practice_id = p.id and order_no <= q.order_no
                              and source_kind <> 'FOLLOW_UP' and deleted_at is null
                            order by order_no desc limit 1) base on true
                        left join feedback f on f.answer_revision_id = r.id and f.deleted_at is null
                        where r.id = :revisionId and r.deleted_at is null
                        """)
                .param("revisionId", revisionId)
                .query(InterviewSource.class)
                .single();
    }

    /** 같은 주제의 최근 문답만 읽는다. 이전 시도나 수정 전 본문은 보내지 않는다. */
    public List<PreviousTurn> findPreviousTurns(long practiceId, InterviewSource source) {
        return jdbcClient.sql("""
                        select q.content as question, r.content as answer
                        from questions q
                        join lateral (
                            select id from answers
                            where question_id = q.id and deleted_at is null
                            order by attempt_no desc limit 1) a on true
                        join lateral (
                            select content from answer_revisions
                            where answer_id = a.id and deleted_at is null
                            order by revision_no desc limit 1) r on true
                        where q.practice_id = :practiceId and q.deleted_at is null and q.skipped_at is null
                          and q.order_no >= :first and q.order_no < :current
                        order by q.order_no desc limit 4
                        """)
                .param("practiceId", practiceId)
                .param("first", source.startOrder())
                .param("current", source.currentOrder())
                .query(PreviousTurn.class)
                .list()
                .reversed();
    }

    public record InterviewSource(String csTopic, String presetKey, int startOrder, int currentOrder,
                                  String suggestionFocus, InterviewStep nextStep) {
    }

    public record PreviousTurn(String question, String answer) {
    }

    /** 꼬리질문 생성 입력과 반영 확인에 쓰는 버전의 질문·본문. */
    public RevisionSource findRevisionSource(long revisionId) {
        return jdbcClient.sql("""
                        select q.id as question_id, q.practice_id, q.content as question, r.content as answer
                        from answer_revisions r
                        join answers a on a.id = r.answer_id
                        join questions q on q.id = a.question_id
                        where r.id = :revisionId
                        """)
                .param("revisionId", revisionId)
                .query(RevisionSource.class)
                .single();
    }

    /** 인식이 끝나지 않은 음성 시도는 {@code revisionId}·{@code revisionNo}·{@code content}가 null이다. */
    public record AttemptRow(long id, long questionId, int attemptNo, InputMode inputMode, Long revisionId,
                             Integer revisionNo, String content) {

        public boolean hasRevision() {
            return revisionId != null;
        }
    }

    public record FeedbackSource(String question, String answer, String previousSuggestion) {
    }

    public record RevisionSource(long questionId, long practiceId, String question, String answer) {
    }
}
