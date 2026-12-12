package io.interviewcodi.backend.practice.client;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 실제 AI 제공자를 연결하기 전까지 쓰는 개발용 꼬리질문 생성기. 시연용으로 실제 모델의 판단을 흉내 내지 않는다.
 */
@Component
@ConditionalOnProperty(name = "practice.ai.provider", havingValue = "fake", matchIfMissing = true)
class FakeFollowUpQuestionGenerator implements FollowUpQuestionGenerator {

    private final FakeLatency latency;

    FakeFollowUpQuestionGenerator(FakeLatency latency) {
        this.latency = latency;
    }

    @Override
    public GeneratedQuestion generate(FollowUpInput input) {
        latency.simulate();
        if (input.csQuestion() != null) {
            String question = switch (input.previousTurns().size()) {
                case 0 -> "방금 설명한 내용이 실제로 어떻게 동작하는지 예를 들어 주시겠어요?";
                case 1 -> "그 예시에서 조건 하나가 달라지면 결과가 어떻게 달라질까요?";
                default -> "방금 답변에서 가장 중요하게 생각한 전제는 무엇인가요?";
            };
            return new GeneratedQuestion("(개발용 꼬리질문) " + question, FakeFeedbackGenerator.NAME);
        }
        return new GeneratedQuestion(
                "(개발용 꼬리질문) 방금 말씀하신 내용에서 본인이 직접 결정한 부분은 무엇이었나요?",
                FakeFeedbackGenerator.NAME);
    }
}
