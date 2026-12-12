package io.interviewcodi.backend.practice.domain;

public enum QuestionSourceKind {
    /** 자료 없는 연습의 고정 질문. */
    EXPERIENCE_PRESET,
    /** CS 주제에 따라 준비한 고정 질문. */
    CS_PRESET,
    /** 실제 답변 버전에 근거해 AI가 만든 꼬리질문. */
    FOLLOW_UP,
    /** 이력서 분석이 만든 질문. 근거 인용문을 함께 복사해 둔다. */
    RESUME
}
