package io.interviewcodi.backend.practice.dto;

/**
 * @param resumeId     {@code startMode=RESUME}일 때 고른 이력서
 * @param experienceId {@code startMode=RESUME}일 때 그 이력서에서 고른 경험
 * @param csTopic      {@code startMode=CS}일 때 선택한 CS 주제
 */
public record CreatePracticeRequest(String startMode, Long resumeId, Long experienceId, String csTopic) {

    /** 기존 자료 없는·이력서 연습 호출과의 소스 호환. */
    public CreatePracticeRequest(String startMode, Long resumeId, Long experienceId) {
        this(startMode, resumeId, experienceId, null);
    }
}
