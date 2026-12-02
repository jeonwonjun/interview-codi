-- 이력서 맞춤 연습. 설계: docs/resume-practice-design.md 2절·5-1·5-2.
-- 이력서를 저장하면 분석(RESUME_ANALYSIS)이 경험과 경험별 질문을 만든다. 연습은 경험 하나를 골라 시작한다.
-- 이력서를 삭제해도 하위 행(경험·질문)에는 deleted_at을 찍지 않는다. 하위 조회는 항상 이력서의 삭제 상태를 함께 확인한다.
-- 빈 글 검사는 btrim 대신 정규식(\S)으로 한다. btrim은 공백만 지우고 줄바꿈·탭은 남긴다.

-- 사용자가 저장한 이력서 본문. 수정본은 새 행이다. 원본 PDF는 저장하지 않고 뽑은 글만 둔다.
-- 본문은 원문 그대로 둔다(본인이 불러와 고칠 수 있게). 연락처 가리기는 AI에 보낼 때만 한다.
-- 사용자당 삭제되지 않은 이력서 20개 상한은 저장 때 users 행을 잠가 지킨다(행 수 제약은 CHECK로 걸 수 없다).
create table resumes (
    id                bigint generated always as identity primary key,
    user_id           bigint       not null,
    title             varchar(100) not null,
    content           text         not null,
    -- 브라우저가 저장마다 만든 UUID. 같은 저장을 다시 보내도 이력서를 한 번만 만든다.
    client_request_id uuid         not null,
    created_at        timestamptz  not null default now(),
    updated_at        timestamptz  not null default now(),
    deleted_at        timestamptz,
    constraint fk_resumes_user foreign key (user_id) references users (id),
    constraint uk_resumes_user_client_request unique (user_id, client_request_id),
    constraint ck_resumes_title check (title ~ '\S'),
    constraint ck_resumes_content check (content ~ '\S' and char_length(content) <= 10000)
);

create index ix_resumes_user_created on resumes (user_id, created_at desc) where deleted_at is null;

-- 분석은 연습이 아니라 이력서를 가리킨다. 다른 종류는 지금처럼 연습에 속한다.
alter table ai_requests
    alter column practice_id drop not null,
    add column resume_id bigint,
    add constraint fk_ai_requests_resume foreign key (resume_id) references resumes (id),
    drop constraint ck_ai_requests_kind,
    add constraint ck_ai_requests_kind check (
        kind in ('FEEDBACK', 'FOLLOW_UP_QUESTION', 'TRANSCRIBE', 'RESUME_ANALYSIS')),
    -- 종류마다 입력은 하나다. TRANSCRIBE는 녹음, RESUME_ANALYSIS는 이력서, 나머지는 답변 버전.
    -- RESUME_ANALYSIS만 연습 없이 만든다.
    drop constraint ck_ai_requests_input,
    add constraint ck_ai_requests_input check (
        (kind = 'TRANSCRIBE' and practice_id is not null
            and recording_id is not null and answer_revision_id is null and resume_id is null)
        or (kind in ('FEEDBACK', 'FOLLOW_UP_QUESTION') and practice_id is not null
            and answer_revision_id is not null and recording_id is null and resume_id is null)
        or (kind = 'RESUME_ANALYSIS' and practice_id is null
            and resume_id is not null and answer_revision_id is null and recording_id is null)),
    -- 이력서 삭제 뒤에는 분석 결과와, 그 이력서로 한 연습의 결과를 반영하지 않는다.
    drop constraint ck_ai_requests_discard_reason,
    add constraint ck_ai_requests_discard_reason check (
        (status = 'DISCARDED') = (discard_reason is not null)
        and (discard_reason is null
            or discard_reason in ('SUPERSEDED', 'PRACTICE_DELETED', 'PRACTICE_COMPLETED', 'QUESTION_CHANGED',
                                  'RESUME_DELETED')));

-- 같은 이력서의 처리 중 분석은 하나, 성공도 하나. 실패 뒤에만 다시 분석한다.
create unique index uk_ai_requests_resume_active on ai_requests (resume_id)
    where kind = 'RESUME_ANALYSIS' and status in ('PENDING', 'RUNNING');
create unique index uk_ai_requests_resume_succeeded on ai_requests (resume_id)
    where kind = 'RESUME_ANALYSIS' and status = 'SUCCEEDED';

-- 분석이 찾은 경험(프로젝트) 하나. 분석 요청마다 결과를 따로 두고, 성공한 요청의 결과만 쓴다.
create table resume_experiences (
    id            bigint generated always as identity primary key,
    resume_id     bigint       not null,
    ai_request_id bigint       not null,
    order_no      int          not null,
    name          varchar(100) not null,
    summary       varchar(300),
    created_at    timestamptz  not null default now(),
    deleted_at    timestamptz,
    constraint fk_resume_experiences_resume foreign key (resume_id) references resumes (id),
    constraint fk_resume_experiences_ai_request foreign key (ai_request_id) references ai_requests (id),
    constraint uk_resume_experiences_request_order unique (ai_request_id, order_no),
    -- 연습이 고른 경험이 그 연습의 이력서에 속하는지 외래 키로 확인하기 위한 키.
    constraint uk_resume_experiences_id_resume unique (id, resume_id),
    constraint ck_resume_experiences_order_no check (order_no >= 1),
    constraint ck_resume_experiences_name check (name ~ '\S')
);

-- 경험마다 만든 질문. 인용문은 서버가 이력서 원문에서 찾은 위치의 원문 문장이다(LLM이 돌려준 문자열이 아니다).
create table resume_questions (
    id                   bigint generated always as identity primary key,
    resume_experience_id bigint      not null,
    order_no             int         not null,
    content              text        not null,
    source_quote         text        not null,
    created_at           timestamptz not null default now(),
    deleted_at           timestamptz,
    constraint fk_resume_questions_experience foreign key (resume_experience_id) references resume_experiences (id),
    constraint uk_resume_questions_experience_order unique (resume_experience_id, order_no),
    constraint ck_resume_questions_order_no check (order_no >= 1),
    constraint ck_resume_questions_content check (content ~ '\S' and char_length(content) <= 500),
    constraint ck_resume_questions_source_quote check (source_quote ~ '\S' and char_length(source_quote) <= 1000)
);

-- 이력서 연습은 이력서와 경험을 함께 가리키고, 그 경험은 같은 이력서의 것이어야 한다.
alter table practices
    add column resume_id bigint,
    add column resume_experience_id bigint,
    add constraint fk_practices_resume foreign key (resume_id) references resumes (id),
    add constraint fk_practices_resume_experience
        foreign key (resume_experience_id, resume_id) references resume_experiences (id, resume_id),
    add constraint ck_practices_resume check (
        (start_mode = 'RESUME' and resume_id is not null and resume_experience_id is not null)
        or (start_mode = 'EXPERIENCE' and resume_id is null and resume_experience_id is null));

-- 이력서 삭제 때 연결된 연습들의 대기 요청을 버리려고 찾는다.
create index ix_practices_resume on practices (resume_id) where resume_id is not null;

-- 이력서 질문에서 온 연습 질문. 인용문은 복사해 두어, 이력서를 삭제해도 기존 연습에서 계속 보인다.
-- 넘기기 때 같은 경험의 아직 쓰지 않은 질문을 고르려고 원래 이력서 질문을 가리킨다.
alter table questions
    add column resume_question_id bigint,
    add column source_quote text,
    add constraint fk_questions_resume_question foreign key (resume_question_id) references resume_questions (id),
    add constraint uk_questions_practice_resume_question unique (practice_id, resume_question_id),
    drop constraint ck_questions_source_kind,
    add constraint ck_questions_source_kind check (source_kind in ('EXPERIENCE_PRESET', 'FOLLOW_UP', 'RESUME')),
    add constraint ck_questions_resume check (
        (source_kind = 'RESUME' and resume_question_id is not null and source_quote is not null)
        or (source_kind <> 'RESUME' and resume_question_id is null and source_quote is null));
