-- 탈퇴(결정 기록 0011). 탈퇴한 회원 행은 파기할 때까지 deleted_at을 찍어 남겨 둔다.
-- 같은 카카오 계정이 그 사이 다시 가입할 수 있도록, 탈퇴하지 않은 회원끼리만 회원번호가 겹치지 않게 한다.
-- 첫 로그인 동시 가입은 이 부분 유일 인덱스로 계속 막는다(insert ... on conflict (kakao_user_id) where deleted_at is null).
alter table users drop constraint uk_users_kakao_user_id;
create unique index uk_users_kakao_user_id_active on users (kakao_user_id) where deleted_at is null;

-- 탈퇴하면 연습·이력서의 아직 꺼내지 않은 AI 요청을 버린다.
alter table ai_requests
    drop constraint ck_ai_requests_discard_reason,
    add constraint ck_ai_requests_discard_reason check (
        (status = 'DISCARDED') = (discard_reason is not null)
        and (discard_reason is null
            or discard_reason in ('SUPERSEDED', 'PRACTICE_DELETED', 'PRACTICE_COMPLETED', 'QUESTION_CHANGED',
                                  'RESUME_DELETED', 'USER_WITHDRAWN')));
