package io.interviewcodi.backend.practice.dto;

import java.time.OffsetDateTime;

/**
 * @param analysisStatus 가장 최근 분석 요청의 상태
 */
public record ResumeSummaryResponse(
        long id,
        String title,
        OffsetDateTime createdAt,
        String analysisStatus,
        int experienceCount
) {
}
