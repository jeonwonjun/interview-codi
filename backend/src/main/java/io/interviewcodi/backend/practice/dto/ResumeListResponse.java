package io.interviewcodi.backend.practice.dto;

import java.util.List;

/** 최신순. 사용자당 20개까지라 페이지를 나누지 않는다. */
public record ResumeListResponse(List<ResumeSummaryResponse> items) {
}
