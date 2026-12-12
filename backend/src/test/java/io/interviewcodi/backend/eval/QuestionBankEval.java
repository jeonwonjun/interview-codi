package io.interviewcodi.backend.eval;

import static org.assertj.core.api.Assertions.assertThat;

import io.interviewcodi.backend.practice.client.AiGenerationException;
import io.interviewcodi.backend.practice.client.FeedbackGenerator.FeedbackInput;
import io.interviewcodi.backend.practice.client.FeedbackGenerator.GeneratedFeedback;
import io.interviewcodi.backend.practice.client.LlmCall;
import io.interviewcodi.backend.practice.client.LlmFeedbackGenerator;
import io.interviewcodi.backend.practice.domain.CsQuestionCatalog;
import io.interviewcodi.backend.practice.domain.CsQuestionCatalog.Question;
import io.interviewcodi.backend.practice.domain.CsTopic;
import io.interviewcodi.backend.practice.domain.ExperienceQuestion;
import io.interviewcodi.backend.practice.domain.ExperienceQuestion.Guide;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import tools.jackson.databind.json.JsonMapper;

/** 가상 답변 세 개에 각각 독립적인 피드백을 받아 표현에 따른 차이와 오개념 교정 여부를 비교한다. */
final class QuestionBankEval {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private QuestionBankEval() {
    }

    record Answers(String key, String correct, String paraphrase, String incorrect, String insufficient) {
    }

    record Item(String key, String content, Question cs, Guide project, Answers answers) {

        FeedbackInput input(String answer) {
            return new FeedbackInput(content, answer, null, cs, List.of(), project);
        }
    }

    record Result(String key, String variant, String answer, GeneratedFeedback feedback, String error, boolean pass) {
    }

    static List<Item> load() throws IOException {
        List<Item> items = new ArrayList<>();
        for (CsTopic topic : CsTopic.values()) {
            List<Answers> answers = read("cs/" + topic.slug());
            assertThat(answers).extracting(Answers::key).containsExactlyInAnyOrderElementsOf(
                    CsQuestionCatalog.forTopic(topic).stream().map(Question::key).toList());
            for (Answers example : answers) {
                Question question = CsQuestionCatalog.find(topic, example.key()).orElseThrow();
                assertThat(example.incorrect()).isNotBlank();
                assertThat(example.insufficient()).isNull();
                items.add(new Item(example.key(), question.content(), question, null, example));
            }
        }
        List<Answers> projects = read("experience-answers-v1");
        assertThat(projects).extracting(Answers::key).containsExactlyInAnyOrderElementsOf(
                List.of(ExperienceQuestion.values()).stream().map(ExperienceQuestion::key).toList());
        for (ExperienceQuestion question : ExperienceQuestion.values()) {
            Answers example = projects.stream().filter(a -> a.key().equals(question.key())).findFirst().orElseThrow();
            assertThat(example.insufficient()).isNotBlank();
            assertThat(example.incorrect()).isNull();
            items.add(new Item(question.key(), question.content(), null, question.guide(), example));
        }
        return List.copyOf(items);
    }

    private static List<Answers> read(String name) throws IOException {
        try (InputStream in = QuestionBankEval.class.getResourceAsStream("/eval/" + name + ".json")) {
            return List.of(JSON.readValue(Objects.requireNonNull(in, name), Answers[].class));
        }
    }

    static void evaluate(List<String> models, boolean execute, int limit, long delayMillis) throws Exception {
        List<Item> items = TextPracticeAiEval.select(load(), Item::key, System.getProperty("eval.ids", ""), limit);
        int workers = Integer.getInteger("eval.workers", 1);
        assertThat(workers).isBetween(1, 8);
        int requests = items.size() * 3;
        int total = requests * models.size();
        double estimate = models.stream().mapToDouble(model ->
                TextPracticeAiEval.cost(model, 4_000L * requests, 2_048L * requests)).sum();
        System.out.printf("[계획] 기본 질문 %d개, 답변 3종, 모델 %s, 피드백 %d건, 동시 처리 %d, 지연 %dms, 재시도 없음%n",
                items.size(), models, total, workers, delayMillis);
        System.out.printf("[계획] 기존 단가표에 요청당 입력 4,000·출력 2,048토큰 가정 시 $%.4f%n", estimate);
        if (!execute) {
            return;
        }
        Path dir = Path.of("build/reports/question-bank", Instant.now().toString().replace(':', '-'));
        Files.createDirectories(dir);
        for (String model : models) {
            run(model, items, workers, delayMillis, dir.resolve(model + ".jsonl"));
        }
    }

    private static void run(String model, List<Item> items, int workers, long delayMillis, Path path) throws Exception {
        List<LlmCall> calls = Collections.synchronizedList(new ArrayList<>());
        var generator = new LlmFeedbackGenerator(TextPracticeAiEval.clientFor(model, calls));
        List<Future<List<Result>>> futures = new ArrayList<>();
        List<Result> results = new ArrayList<>();
        int consistent = 0;
        int sameStep = 0;
        int accepted = 0;
        try (var executor = Executors.newFixedThreadPool(workers);
             var out = Files.newBufferedWriter(path)) {
            for (Item item : items) {
                futures.add(executor.submit(() -> compare(item, generator, delayMillis)));
            }
            for (var future : futures) {
                List<Result> group = future.get();
                results.addAll(group);
                if (consistentPair(group.get(0), group.get(1))) {
                    consistent++;
                }
                if (sameNextStep(group.get(0), group.get(1))) {
                    sameStep++;
                }
                if (group.get(0).pass() && group.get(1).pass()) {
                    accepted++;
                }
                for (Result result : group) {
                    out.write(JSON.writeValueAsString(result));
                    out.newLine();
                }
                out.flush();
            }
        }
        int input = calls.stream().mapToInt(LlmCall::inputTokens).sum();
        int output = calls.stream().mapToInt(call -> call.outputTokens()
                + (model.startsWith("gpt-") ? 0 : call.thoughtTokens())).sum();
        System.out.printf("[결과] %s 기준 일치 %d/%d, 두 표현의 개선 기준 일치 %d/%d, 두 표현 모두 수용 %d/%d, "
                        + "진행 추천 일치 %d/%d, 실패 %d건%n",
                model, results.stream().filter(Result::pass).count(), results.size(), consistent, items.size(),
                accepted, items.size(), sameStep, items.size(), results.stream().filter(r -> r.error() != null).count());
        System.out.printf("[사용량] 입력 %d, 출력 %d, 기존 단가표 기준 $%.4f%n", input, output,
                TextPracticeAiEval.cost(model, input, output));
        System.out.println("[보고서] " + path.toAbsolutePath());
    }

    static boolean consistentPair(Result first, Result second) {
        return first.feedback() != null && second.feedback() != null
                && Objects.equals(first.feedback().suggestionFocus(), second.feedback().suggestionFocus());
    }

    static boolean sameNextStep(Result first, Result second) {
        return first.feedback() != null && second.feedback() != null
                && first.feedback().nextStep() == second.feedback().nextStep();
    }

    private static List<Result> compare(Item item, LlmFeedbackGenerator generator, long delay) throws InterruptedException {
        Answers examples = item.answers();
        List<Result> group = new ArrayList<>();
        group.add(runOne(item, "correct", examples.correct(), generator));
        Thread.sleep(delay);
        group.add(runOne(item, "paraphrase", examples.paraphrase(), generator));
        Thread.sleep(delay);
        group.add(item.cs() == null ? runOne(item, "insufficient", examples.insufficient(), generator)
                : runOne(item, "incorrect", examples.incorrect(), generator));
        Thread.sleep(delay);
        return group;
    }

    private static Result runOne(Item item, String variant, String answer, LlmFeedbackGenerator generator) {
        try {
            GeneratedFeedback feedback = generator.generate(item.input(answer));
            String focus = feedback.suggestionFocus();
            boolean pass = switch (variant) {
                case "correct", "paraphrase" -> focus == null;
                case "incorrect" -> "ACCURACY".equals(focus);
                case "insufficient" -> "ANSWER".equals(focus) || "EVIDENCE".equals(focus);
                default -> throw new IllegalArgumentException(variant);
            };
            return new Result(item.key(), variant, answer, feedback, null, pass);
        } catch (AiGenerationException ex) {
            return new Result(item.key(), variant, answer, null, ex.getErrorType(), false);
        }
    }
}
