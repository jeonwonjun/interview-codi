package io.interviewcodi.backend.practice.client;

import io.interviewcodi.backend.practice.domain.ContactMasker;
import java.util.Arrays;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 실제 AI 제공자를 연결하기 전까지 쓰는 개발용 분석기. 내용을 이해하지 않고, 이력서에서 가린 자리가 없는 긴 줄을
 * 앞에서부터 골라 인용문으로 쓴다. 그래서 인용문은 항상 원문에 있다. 이 결과로 분석 품질을 확인했다고 보지 않는다.
 */
@Component
@ConditionalOnProperty(name = "practice.ai.provider", havingValue = "fake", matchIfMissing = true)
class FakeResumeAnalyzer implements ResumeAnalyzer {

    static final String NAME = "fake-v1";
    private static final int QUESTIONS_PER_EXPERIENCE = 3;
    private static final int MIN_QUOTE_LENGTH = 10;

    private final FakeLatency latency;

    FakeResumeAnalyzer(FakeLatency latency) {
        this.latency = latency;
    }

    @Override
    public GeneratedAnalysis analyze(ResumeAnalysisInput input) {
        latency.simulate();
        List<String> lines = Arrays.stream(input.maskedContent().split("\n"))
                .map(String::strip)
                .filter(line -> line.length() >= MIN_QUOTE_LENGTH)
                .filter(line -> !line.contains(ContactMasker.EMAIL_MASK) && !line.contains(ContactMasker.PHONE_MASK))
                .limit(QUESTIONS_PER_EXPERIENCE)
                .toList();
        if (lines.isEmpty()) {
            return new GeneratedAnalysis(List.of(), NAME);
        }
        List<GeneratedResumeQuestion> questions = lines.stream()
                .map(line -> new GeneratedResumeQuestion(
                        "(개발용 질문) 이 내용에서 직접 맡은 일과 그렇게 한 이유를 설명해 주세요.", line))
                .toList();
        return new GeneratedAnalysis(
                List.of(new GeneratedExperience("(개발용) 이력서의 첫 경험", "실제 AI가 연결되면 경험을 나눠 드릴게요.",
                        questions)),
                NAME);
    }
}
