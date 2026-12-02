package io.interviewcodi.backend.practice.domain;

public enum AiRequestKind {
    FEEDBACK,
    FOLLOW_UP_QUESTION,
    /** 녹음을 글로 옮긴다. 답변 버전이 아니라 녹음을 입력으로 가진다. */
    TRANSCRIBE,
    /** 이력서에서 경험과 질문을 찾는다. 연습이 아니라 이력서를 입력으로 가진다. */
    RESUME_ANALYSIS
}
