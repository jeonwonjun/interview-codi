-- CS 기본 면접 연습. 주제와 질문 출처를 기존 연습 기록에 저장한다.
alter table practices
    add column cs_topic varchar(30),
    drop constraint ck_practices_start_mode,
    add constraint ck_practices_start_mode check (start_mode in ('EXPERIENCE', 'RESUME', 'CS')),
    drop constraint ck_practices_resume,
    add constraint ck_practices_resume check (
        (start_mode = 'RESUME' and resume_id is not null and resume_experience_id is not null)
        or (start_mode in ('EXPERIENCE', 'CS') and resume_id is null and resume_experience_id is null)),
    add constraint ck_practices_cs_topic check (
        (start_mode = 'CS' and cs_topic is not null
            and cs_topic in ('DATABASE', 'NETWORK', 'OS', 'DATA_STRUCTURE',
                             'COMPUTER_ARCHITECTURE', 'SOFTWARE_ENGINEERING', 'ALGORITHM'))
        or (start_mode <> 'CS' and cs_topic is null));

alter table questions
    drop constraint ck_questions_source_kind,
    add constraint ck_questions_source_kind
        check (source_kind in ('EXPERIENCE_PRESET', 'CS_PRESET', 'FOLLOW_UP', 'RESUME')),
    drop constraint ck_questions_preset,
    add constraint ck_questions_preset
        check ((source_kind in ('EXPERIENCE_PRESET', 'CS_PRESET')) = (preset_key is not null));
