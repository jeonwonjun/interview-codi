package io.interviewcodi.backend.practice.client;

import io.interviewcodi.backend.practice.client.FollowUpQuestionGenerator.Turn;
import java.util.List;
import java.util.Locale;

/** 앞뒤 설명의 차이를 물으려면 양쪽 답변에서 서로 다른 구절을 실제로 찾을 수 있어야 한다. */
final class AnswerEvidence {

    private AnswerEvidence() {
    }

    static boolean inAnswer(String answer, String phrase) {
        return phrase != null && !phrase.isBlank() && phrase.codePointCount(0, phrase.length()) <= 80
                && answer.contains(phrase) && !normalize(phrase).isEmpty();
    }

    static boolean supportsChange(List<Turn> previous, String priorEvidence, String answer, String evidence) {
        return inAnswer(answer, evidence)
                && previous.stream().anyMatch(turn -> inAnswer(turn.answer(), priorEvidence)
                        && !normalize(turn.answer()).equals(normalize(answer)))
                && !normalize(priorEvidence).equals(normalize(evidence));
    }

    private static String normalize(String text) {
        return text.toLowerCase(Locale.ROOT).replaceAll("(?U)\\s+", "").replaceAll("[?!.？！。]+$", "");
    }
}
