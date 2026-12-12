package io.interviewcodi.backend.practice.domain;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

/** 주제별 CS 질문을 무작위로 고르고, 연습에서 이미 사용한 질문은 제외한다. */
public final class CsQuestionSelector {

    private CsQuestionSelector() {
    }

    public static CsQuestionCatalog.Question randomFirst(CsTopic topic) {
        List<CsQuestionCatalog.Question> questions = CsQuestionCatalog.forTopic(topic);
        return questions.get(ThreadLocalRandom.current().nextInt(questions.size()));
    }

    public static Optional<CsQuestionCatalog.Question> randomUnused(CsTopic topic, Collection<String> usedKeys) {
        List<CsQuestionCatalog.Question> unused = CsQuestionCatalog.forTopic(topic).stream()
                .filter(question -> !usedKeys.contains(question.key()))
                .toList();
        if (unused.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(unused.get(ThreadLocalRandom.current().nextInt(unused.size())));
    }
}
