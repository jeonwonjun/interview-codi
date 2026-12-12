package io.interviewcodi.backend.practice.client;

import io.interviewcodi.backend.practice.domain.InterviewStep;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 실제 AI 제공자를 연결하기 전까지 쓰는 개발용 생성기. 답변 내용을 평가하지 않고 정해진 문구를 돌려준다.
 * 이 결과로 질문·피드백의 품질을 확인했다고 보지 않는다.
 * 부하 측정에서는 {@link FakeLatency}로 응답 시간을 흉내 낸다.
 */
@Component
@ConditionalOnProperty(name = "practice.ai.provider", havingValue = "fake", matchIfMissing = true)
class FakeFeedbackGenerator implements FeedbackGenerator {

    static final String NAME = "fake-v1";

    private final FakeLatency latency;

    FakeFeedbackGenerator(FakeLatency latency) {
        this.latency = latency;
    }

    @Override
    public GeneratedFeedback generate(FeedbackInput input) {
        latency.simulate();
        String previousReview = input.previousSuggestion() == null
                ? null
                : "(개발용) 지난번 개선점을 반영했는지 실제 AI가 연결되면 확인해 드릴게요.";
        // 로컬에서 두 번의 꼬리질문 뒤에 주제 전환 화면을 시연한다. 답변 내용을 판정하지 않는다.
        if (input.previousTurns().size() >= 2) {
            return new GeneratedFeedback("(개발용 피드백) 두 번의 꼬리질문에 답했어요.", null, null, previousReview,
                    NAME, InterviewStep.NEXT_TOPIC);
        }
        return new GeneratedFeedback(
                "(개발용 피드백) 답변을 잘 받았어요. 질문에 대한 핵심 답이 앞부분에 있는지 살펴보세요.",
                input.csQuestion() == null ? "본인이 직접 한 일을 한 가지 구체적으로 덧붙여 보세요."
                        : "설명한 개념이 어떻게 동작하는지 간단한 예를 들어 보세요.",
                "EVIDENCE",
                previousReview,
                NAME);
    }
}
