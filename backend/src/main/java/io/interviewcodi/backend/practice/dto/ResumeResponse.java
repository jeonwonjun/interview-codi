package io.interviewcodi.backend.practice.dto;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * @param analysis    가장 최근 분석 요청. 분석이 끝나기 전에는 {@code experiences}가 비어 있다.
 * @param experiences 성공한 분석이 찾은 경험. 경험을 찾지 못했으면 분석이 성공해도 비어 있다.
 */
public record ResumeResponse(
        long id,
        String title,
        String content,
        OffsetDateTime createdAt,
        AiRequestResponse analysis,
        List<ResumeExperienceResponse> experiences
) {
}
