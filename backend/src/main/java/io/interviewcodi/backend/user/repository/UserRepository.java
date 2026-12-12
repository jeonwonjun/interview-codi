package io.interviewcodi.backend.user.repository;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class UserRepository {

    private final JdbcClient jdbcClient;

    UserRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    /**
     * 탈퇴하지 않은 같은 카카오 회원번호가 없을 때만 삽입한다. 다른 요청이 같은 회원번호를 삽입 중이면 PostgreSQL이 그
     * 트랜잭션의 결과를 기다린 뒤 충돌로 처리한다. 탈퇴한 회원 행은 충돌하지 않아 다시 가입할 수 있다.
     *
     * @return 새로 만든 내부 사용자 ID. 이미 있으면 빈 값
     */
    public Optional<Long> insertIfAbsent(long kakaoUserId) {
        return jdbcClient.sql("""
                        insert into users (kakao_user_id)
                        values (:kakaoUserId)
                        on conflict (kakao_user_id) where deleted_at is null do nothing
                        returning id
                        """)
                .param("kakaoUserId", kakaoUserId)
                .query(Long.class)
                .optional();
    }

    /**
     * 사용자 행을 잠근다. {@code for no key update}는 다른 표가 이 사용자를 외래 키로 가리키며 거는
     * {@code for key share}와 부딪히지 않아, 같은 사용자의 연습 저장 등을 막지 않는다.
     */
    public boolean lockForUpdate(long userId) {
        return jdbcClient.sql("select id from users where id = :userId and deleted_at is null for no key update")
                .param("userId", userId)
                .query(Long.class)
                .optional()
                .isPresent();
    }

    /** 잠근 활성 사용자의 카카오 회원번호를 찾는다. */
    public Optional<Long> findKakaoUserId(long userId) {
        return jdbcClient.sql("select kakao_user_id from users where id = :userId and deleted_at is null")
                .param("userId", userId)
                .query(Long.class)
                .optional();
    }

    /** 탈퇴하지 않은 사용자를 찾는다. */
    public Optional<Long> findActiveIdByKakaoUserId(long kakaoUserId) {
        return jdbcClient.sql("select id from users where kakao_user_id = :kakaoUserId and deleted_at is null")
                .param("kakaoUserId", kakaoUserId)
                .query(Long.class)
                .optional();
    }

    public void softDelete(long userId) {
        jdbcClient.sql("""
                        update users
                        set deleted_at = now(), updated_at = now()
                        where id = :userId and deleted_at is null
                        """)
                .param("userId", userId)
                .update();
    }

    /** 탈퇴한 지 {@code retention}이 지난 사용자. ID가 {@code afterId}보다 큰 것부터 차례로 고른다. */
    public List<Long> findWithdrawnBefore(Duration retention, long afterId, int limit) {
        return jdbcClient.sql("""
                        select id
                        from users
                        where deleted_at < now() - make_interval(secs => :retentionSeconds) and id > :afterId
                        order by id
                        limit :limit
                        """)
                .param("retentionSeconds", retention.toSeconds())
                .param("afterId", afterId)
                .param("limit", limit)
                .query(Long.class)
                .list();
    }

    /**
     * 탈퇴한 사용자 행을 지운다. 연습·이력서가 하나라도 남아 있으면 지우지 않는다.
     *
     * @return 지웠으면 {@code true}
     */
    public boolean deleteWithdrawn(long userId) {
        return jdbcClient.sql("""
                        delete from users u
                        where u.id = :userId and u.deleted_at is not null
                          and not exists (select 1 from practices p where p.user_id = u.id)
                          and not exists (select 1 from resumes r where r.user_id = u.id)
                        """)
                .param("userId", userId)
                .update() == 1;
    }
}
