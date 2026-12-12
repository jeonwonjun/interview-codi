-- 이전 피드백은 기존처럼 현재 답변에 이어서 질문을 받을 수 있다.
alter table feedback
    add column next_step varchar(20) not null default 'PROBE',
    add constraint ck_feedback_next_step check (next_step in ('PROBE', 'CLARIFY_CHANGE', 'NEXT_TOPIC'));
