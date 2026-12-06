package io.interviewcodi.backend.practice.domain;

public enum DiscardReason {
    /** 근거 버전이 교정되어 더 이상 현재 버전이 아니다. */
    SUPERSEDED,
    PRACTICE_DELETED,
    /** 연습을 마쳐서 새 질문을 추가하지 않는다. 피드백에는 쓰지 않는다. */
    PRACTICE_COMPLETED,
    /** 근거 질문이 더 이상 현재 질문이 아니다. */
    QUESTION_CHANGED,
    /** 근거 이력서를 지웠다. 분석 결과와, 그 이력서로 한 연습의 결과를 반영하지 않는다. */
    RESUME_DELETED,
    /** 사용자가 탈퇴했다. 연습과 이력서를 모두 지웠다. */
    USER_WITHDRAWN
}
