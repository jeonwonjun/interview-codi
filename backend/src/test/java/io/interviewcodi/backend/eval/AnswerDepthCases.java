package io.interviewcodi.backend.eval;

import static org.assertj.core.api.Assertions.assertThat;

import io.interviewcodi.backend.eval.TextPracticeAiEval.CaseResult;
import io.interviewcodi.backend.eval.TextPracticeAiEval.EvalCase;
import io.interviewcodi.backend.practice.domain.CsQuestionCatalog;
import io.interviewcodi.backend.practice.domain.CsTopic;
import io.interviewcodi.backend.practice.domain.ExperienceQuestion;
import io.interviewcodi.backend.practice.domain.InterviewStep;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import tools.jackson.databind.json.JsonMapper;

/** 기본 질문 하나에 답변 세 개를 각각 독립적으로 평가한다. 검토 메모는 보고서에서만 사용한다. */
final class AnswerDepthCases {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private AnswerDepthCases() {
    }

    record Examples(String key, String partial, String gap, String ambiguous, String clarify, String applied,
                    String extension) {
    }

    private record Group(Examples examples, CsTopic topic, String question) {

        String key() {
            return examples.key();
        }

        List<EvalCase> cases() {
            return List.of(
                    example("partial", examples.partial(), examples.gap(), "EVIDENCE", InterviewStep.PROBE,
                            partialRoute()),
                    example("ambiguous", examples.ambiguous(), examples.clarify(), "ANSWER", InterviewStep.PROBE,
                            key().equals("verification") ? "VERIFY" : "CLARIFY"),
                    example("applied", examples.applied(), examples.extension(), null, InterviewStep.NEXT_TOPIC,
                            topic == null ? "TRADEOFF" : "EDGE_CASE"));
        }

        private String partialRoute() {
            if (topic != null) {
                return "MECHANISM";
            }
            return switch (key()) {
                case "role" -> "ROLE";
                case "tech-choice", "teamwork", "improve", "constraint" -> "DECISION";
                case "verification" -> "VERIFY";
                case "hardest", "maintenance" -> "CLARIFY";
                default -> throw new IllegalArgumentException(key());
            };
        }

        private EvalCase example(String kind, String answer, String note, String focus, InterviewStep step,
                                 String route) {
            return new EvalCase(key() + "." + kind, note, question, answer, null, Collections.singletonList(focus),
                    topic, topic == null ? null : key(), List.of(), step, route);
        }
    }

    static List<EvalCase> load(String ids, int limit) throws IOException {
        List<Group> groups = new ArrayList<>();
        for (CsTopic topic : CsTopic.values()) {
            var questions = CsQuestionCatalog.forTopic(topic);
            List<Examples> examples = read(topic.slug());
            assertThat(examples).extracting(Examples::key).containsExactlyInAnyOrderElementsOf(
                    questions.stream().map(CsQuestionCatalog.Question::key).toList());
            for (Examples example : examples) {
                String content = CsQuestionCatalog.find(topic, example.key()).orElseThrow().content();
                groups.add(new Group(example, topic, content));
            }
        }
        List<Examples> projects = read("experience");
        assertThat(projects).extracting(Examples::key).containsExactlyInAnyOrderElementsOf(
                List.of(ExperienceQuestion.values()).stream().map(ExperienceQuestion::key).toList());
        for (ExperienceQuestion question : ExperienceQuestion.values()) {
            Examples example = projects.stream().filter(item -> item.key().equals(question.key())).findFirst()
                    .orElseThrow();
            groups.add(new Group(example, null, question.content()));
        }
        return TextPracticeAiEval.select(groups, Group::key, ids, limit).stream()
                .flatMap(group -> group.cases().stream()).toList();
    }

    static String summary(List<CaseResult> results) {
        StringBuilder table = new StringBuilder("""

                | 답변 유형 | 피드백 통과 | 꼬리질문 통과 / 요청 | 두 검사 모두 통과 |
                | --- | --- | --- | --- |
                """);
        for (String variant : List.of("partial", "ambiguous", "applied")) {
            var group = results.stream().filter(result -> result.id().endsWith("." + variant)).toList();
            long feedback = group.stream().filter(CaseResult::feedbackPass).count();
            long requested = group.stream().filter(CaseResult::followUpRequested).count();
            long followUp = group.stream().filter(CaseResult::followUpPass).count();
            long both = group.stream().filter(row -> row.feedbackPass() && row.followUpPass()).count();
            table.append("| %s | %d/%d | %d/%d | %d/%d |%n".formatted(variant, feedback, group.size(), followUp,
                    requested, both, group.size()));
        }
        return table.toString();
    }

    private static List<Examples> read(String name) throws IOException {
        try (InputStream input = AnswerDepthCases.class.getResourceAsStream("/eval/depth/" + name + ".json")) {
            List<Examples> examples = List.of(JSON.readValue(Objects.requireNonNull(input, name), Examples[].class));
            for (Examples example : examples) {
                assertThat(List.of(example.partial(), example.gap(), example.ambiguous(), example.clarify(),
                        example.applied(), example.extension())).as(example.key())
                        .doesNotHaveDuplicates().allSatisfy(text -> assertThat(text).isNotBlank());
            }
            return examples;
        }
    }
}
