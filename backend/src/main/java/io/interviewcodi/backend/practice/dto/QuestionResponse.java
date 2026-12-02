package io.interviewcodi.backend.practice.dto;

import java.util.List;

/**
 * @param sourceQuote 이력서 질문의 근거가 된 이력서 원문 문장. 이력서 질문이 아니면 null
 * @param current  연습의 현재 질문인지(가장 마지막 질문)
 * @param attempts 답변 시도. 시도 번호 순서
 */
public record QuestionResponse(
        long id,
        int orderNo,
        String content,
        String sourceKind,
        String sourceQuote,
        boolean skipped,
        boolean current,
        List<AnswerAttemptResponse> attempts
) {
}
