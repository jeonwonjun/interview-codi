package io.interviewcodi.backend.practice.dto;

/**
 * @param resumeId     {@code startMode=RESUME}일 때 고른 이력서
 * @param experienceId {@code startMode=RESUME}일 때 그 이력서에서 고른 경험
 */
public record CreatePracticeRequest(String startMode, Long resumeId, Long experienceId) {
}
