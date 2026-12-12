package io.interviewcodi.backend.practice.repository;

import io.interviewcodi.backend.practice.domain.CsQuestionCatalog.Question;
import io.interviewcodi.backend.practice.domain.ExperienceQuestion;
import io.interviewcodi.backend.practice.domain.QuestionSourceKind;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class QuestionRepository {

    private final JdbcClient jdbcClient;

    QuestionRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public long insertPreset(long practiceId, int orderNo, ExperienceQuestion preset) {
        return jdbcClient.sql("""
                        insert into questions (practice_id, order_no, content, source_kind, preset_key)
                        values (:practiceId, :orderNo, :content, 'EXPERIENCE_PRESET', :presetKey)
                        returning id
                        """)
                .param("practiceId", practiceId)
                .param("orderNo", orderNo)
                .param("content", preset.content())
                .param("presetKey", preset.key())
                .query(Long.class)
                .single();
    }

    /** CS 주제의 기본 질문. 키를 저장해 같은 연습에서 중복 출제하지 않는다. */
    public long insertCsPreset(long practiceId, int orderNo, Question preset) {
        return jdbcClient.sql("""
                        insert into questions (practice_id, order_no, content, source_kind, preset_key)
                        values (:practiceId, :orderNo, :content, 'CS_PRESET', :presetKey)
                        returning id
                        """)
                .param("practiceId", practiceId)
                .param("orderNo", orderNo)
                .param("content", preset.content())
                .param("presetKey", preset.key())
                .query(Long.class)
                .single();
    }

    /** 이력서 질문을 연습 질문으로 낸다. 인용문은 복사해 두어 이력서를 지운 뒤에도 기존 연습에서 보인다. */
    public long insertResume(long practiceId, int orderNo, long resumeQuestionId, String content,
                             String sourceQuote) {
        return jdbcClient.sql("""
                        insert into questions (practice_id, order_no, content, source_kind, resume_question_id,
                                               source_quote)
                        values (:practiceId, :orderNo, :content, 'RESUME', :resumeQuestionId, :sourceQuote)
                        returning id
                        """)
                .param("practiceId", practiceId)
                .param("orderNo", orderNo)
                .param("content", content)
                .param("resumeQuestionId", resumeQuestionId)
                .param("sourceQuote", sourceQuote)
                .query(Long.class)
                .single();
    }

    /** 본인의 삭제되지 않은 연습에 속한 질문이면 그 연습 ID. */
    public Optional<Long> findPracticeIdForOwner(long questionId, long userId) {
        return jdbcClient.sql("""
                        select q.practice_id
                        from questions q
                        join practices p on p.id = q.practice_id
                        where q.id = :questionId and q.deleted_at is null
                          and p.user_id = :userId and p.deleted_at is null
                        """)
                .param("questionId", questionId)
                .param("userId", userId)
                .query(Long.class)
                .optional();
    }

    /** 현재 질문 = 삭제되지 않은 가장 큰 order_no. */
    public Optional<CurrentQuestion> findCurrent(long practiceId) {
        return jdbcClient.sql("""
                        select id, skipped_at is not null as skipped
                        from questions
                        where practice_id = :practiceId and deleted_at is null
                        order by order_no desc
                        limit 1
                        """)
                .param("practiceId", practiceId)
                .query(CurrentQuestion.class)
                .optional();
    }

    public List<QuestionRow> findByPractice(long practiceId) {
        return jdbcClient.sql("""
                        select id, order_no, content, source_kind, source_quote, preset_key,
                               skipped_at is not null as skipped
                        from questions
                        where practice_id = :practiceId and deleted_at is null
                        order by order_no
                        """)
                .param("practiceId", practiceId)
                .query(QuestionRow.class)
                .list();
    }

    public int nextOrderNo(long practiceId) {
        return jdbcClient.sql("select coalesce(max(order_no), 0) + 1 from questions where practice_id = :practiceId")
                .param("practiceId", practiceId)
                .query(Integer.class)
                .single();
    }

    public long insertFollowUp(long practiceId, int orderNo, String content, long sourceAnswerRevisionId,
                               long aiRequestId) {
        return jdbcClient.sql("""
                        insert into questions (practice_id, order_no, content, source_kind,
                                               source_answer_revision_id, ai_request_id)
                        values (:practiceId, :orderNo, :content, 'FOLLOW_UP', :sourceAnswerRevisionId, :aiRequestId)
                        returning id
                        """)
                .param("practiceId", practiceId)
                .param("orderNo", orderNo)
                .param("content", content)
                .param("sourceAnswerRevisionId", sourceAnswerRevisionId)
                .param("aiRequestId", aiRequestId)
                .query(Long.class)
                .single();
    }

    public List<String> findRecentExperienceKeys(long userId) {
        return jdbcClient.sql("""
                        select q.preset_key from questions q
                        join practices p on p.id = q.practice_id
                        where p.user_id = :userId and p.start_mode = 'EXPERIENCE' and p.deleted_at is null
                          and q.source_kind = 'EXPERIENCE_PRESET' and q.deleted_at is null
                        group by q.preset_key order by max(q.id) desc
                        """)
                .param("userId", userId)
                .query(String.class)
                .list();
    }

    public List<String> findUsedPresetKeys(long practiceId) {
        return jdbcClient.sql("""
                        select preset_key from questions
                        where practice_id = :practiceId and preset_key is not null and deleted_at is null
                        """)
                .param("practiceId", practiceId)
                .query(String.class)
                .list();
    }

    public List<String> findContents(long practiceId) {
        return jdbcClient.sql("""
                        select content from questions
                        where practice_id = :practiceId and deleted_at is null
                        order by order_no
                        """)
                .param("practiceId", practiceId)
                .query(String.class)
                .list();
    }

    public boolean hasAnswers(long questionId) {
        return jdbcClient.sql("select exists (select 1 from answers where question_id = :questionId and deleted_at is null)")
                .param("questionId", questionId)
                .query(Boolean.class)
                .single();
    }

    public void markSkipped(long questionId) {
        jdbcClient.sql("update questions set skipped_at = now(), updated_at = now() where id = :questionId")
                .param("questionId", questionId)
                .update();
    }

    public record CurrentQuestion(long id, boolean skipped) {
    }

    public record QuestionRow(long id, int orderNo, String content, QuestionSourceKind sourceKind,
                              String sourceQuote, String presetKey, boolean skipped) {
    }
}
