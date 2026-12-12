package io.interviewcodi.backend.practice.domain;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import tools.jackson.databind.json.JsonMapper;

/** CS 기본 질문과 면접 기준을 같은 키로 읽는다. 이전 연습에 저장된 키를 다른 개념에 재사용하지 않는다. */
public final class CsQuestionCatalog {

    private static final Map<CsTopic, List<Question>> QUESTIONS = load();

    private CsQuestionCatalog() {
    }

    public static List<Question> forTopic(CsTopic topic) {
        return QUESTIONS.get(topic);
    }

    public static Optional<Question> find(CsTopic topic, String key) {
        return forTopic(topic).stream().filter(question -> question.key().equals(key)).findFirst();
    }

    private static Map<CsTopic, List<Question>> load() {
        JsonMapper mapper = JsonMapper.builder().build();
        Map<CsTopic, List<Question>> catalog = new EnumMap<>(CsTopic.class);
        Set<String> keys = new HashSet<>();
        for (CsTopic topic : CsTopic.values()) {
            String file = "/interview/cs/" + topic.slug() + ".json";
            try (InputStream in = CsQuestionCatalog.class.getResourceAsStream(file)) {
                if (in == null) {
                    throw new IllegalStateException("Missing CS question file: " + file);
                }
                List<Question> questions = List.of(mapper.readValue(in, Question[].class));
                if (questions.isEmpty()) {
                    throw new IllegalStateException("Empty CS question file: " + file);
                }
                for (Question question : questions) {
                    if (!question.key().startsWith("cs." + topic.slug() + ".") || !keys.add(question.key())) {
                        throw new IllegalStateException("Invalid CS question key: " + question.key());
                    }
                }
                catalog.put(topic, questions);
            } catch (IOException ex) {
                throw new UncheckedIOException(file, ex);
            }
        }
        return Map.copyOf(catalog);
    }

    /** 첫 기준은 기본 질문의 핵심이고 둘째는 심화할 때만 참고한다. */
    public record Question(String key, String content, List<String> checkpoints, String misconception, String probe) {

        public Question {
            checkpoints = List.copyOf(checkpoints);
            if (content.isBlank() || checkpoints.size() != 2 || checkpoints.stream().anyMatch(String::isBlank)
                    || misconception.isBlank() || probe.isBlank()) {
                throw new IllegalArgumentException("Incomplete CS question: " + key);
            }
        }
    }
}
