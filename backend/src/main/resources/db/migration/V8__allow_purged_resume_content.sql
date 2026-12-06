-- 지운 지 보관 기간(30일)이 지난 자료를 파기한다(결정 기록 0011).
-- 지운 이력서로 한 연습이 남아 있으면, 연습 기록에 보이는 이력서 제목과 경험 이름만 남기고 본문은 지운다(null).
-- 본문이 없는 이력서는 지운 이력서뿐이다.
alter table resumes
    alter column content drop not null,
    drop constraint ck_resumes_content,
    add constraint ck_resumes_content check (
        (content is null and deleted_at is not null)
        or (content is not null and content ~ '\S' and char_length(content) <= 10000));
