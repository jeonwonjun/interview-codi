package io.interviewcodi.backend.practice.dto;

import java.util.UUID;

/**
 * @param clientRequestId 브라우저가 저장마다 새로 만든 UUID. 같은 저장을 다시 보내면 같은 값을 쓴다.
 */
public record CreateResumeRequest(UUID clientRequestId, String title, String content) {
}
