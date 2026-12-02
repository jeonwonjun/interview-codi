package io.interviewcodi.backend.practice.dto;

/**
 * 이력서 연습이 고른 이력서와 경험. 이력서를 지웠어도 이름은 보여 주고, 화면은 {@code deleted}로 기록 보기로 바꾼다.
 */
public record PracticeResumeResponse(
        long id,
        String title,
        String experienceName,
        boolean deleted
) {
}
