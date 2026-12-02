package io.interviewcodi.backend.practice.domain;

import java.util.List;

/**
 * 인용문을 원문과 대조해 남긴 경험. 질문이 하나 이상이고, 질문마다 인용문이 원문에 있다.
 *
 * @param summary 없으면 null
 */
public record GroundedExperience(String name, String summary, List<GroundedQuestion> questions) {

    /** @param quote 원문에서 찾은 부분(AI가 옮긴 문자열이 아니다) */
    public record GroundedQuestion(String content, String quote) {
    }
}
