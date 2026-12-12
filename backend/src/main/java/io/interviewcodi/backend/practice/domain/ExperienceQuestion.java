package io.interviewcodi.backend.practice.domain;

import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * 자료 없는 연습의 고정 질문. 사용자에 대해 아는 것이 없으므로 AI로 만들지 않는다.
 * 새 연습에서는 최근에 본 질문을 뒤로 미룬다. {@code key}는 DB의 {@code preset_key}이므로 바꾸지 않는다.
 */
public enum ExperienceQuestion {

    ROLE("role", "최근 프로젝트에서 본인이 맡은 기능 하나를 설명해 주세요.",
            "구체적인 기능과 본인이 구현한 동작이 드러나면 충분하다. 팀의 결과만 있으면 개인의 기여를 묻는다.",
            "그 기능에서 직접 결정한 처리 방식은 무엇인가요?"),
    HARDEST("hardest", "프로젝트를 하면서 가장 어려웠던 문제와 해결 과정을 말해 주세요.",
            "어떤 문제였고 어떻게 원인을 좁히거나 해결했는지 연결되면 충분하다.",
            "원인을 좁힐 때 결정적인 단서는 무엇이었나요?"),
    TECH_CHOICE("tech-choice", "프로젝트에서 사용한 기술 하나를 고른 이유를 설명해 주세요.",
            "프로젝트의 요구나 제약과 기술의 특성을 연결한다. 대안 검토나 성능 수치는 필수가 아니다.",
            "어떤 조건이 달라지면 다른 선택을 하시겠어요?"),
    TEAMWORK("teamwork", "팀에서 의견이 달랐던 경험이 있다면, 어떻게 정리했는지 말해 주세요.",
            "의견 차이와 합의를 위해 취한 행동이나 판단 기준을 본다. 의견 차이가 없었다면 가상의 갈등을 요구하지 않는다.",
            "서로 다른 의견을 비교할 기준은 어떻게 정하셨나요?"),
    IMPROVE("improve", "다시 만든다면 바꾸고 싶은 부분과 그 이유를 말해 주세요.",
            "바꾸려는 대상과 현재 방식의 한계나 기대 효과가 연결되면 충분하다. 이미 개선했다고 가정하지 않는다.",
            "제안한 변경이 효과가 있는지 어떻게 확인하시겠어요?"),
    VERIFICATION("verification", "만든 기능이 의도대로 동작하는지 어떻게 확인했나요?",
            "구체적인 조건에서 어떤 결과를 확인했는지 본다. 수동 확인도 인정한다.",
            "그 확인 방법으로 놓칠 수 있는 경우는 무엇인가요?"),
    CONSTRAINT("constraint", "프로젝트에서 구현할 기능의 우선순위를 어떻게 정했나요?",
            "어떤 기능을 먼저 했고 왜 그 순서였는지 설명하면 충분하다. 본인이 최종 결정했다고 가정하지 않는다.",
            "우선순위를 바꿔야 한다면 어떤 상황일까요?"),
    MAINTENANCE("maintenance", "프로젝트에서 다른 사람이 코드를 이해하기 쉽게 하려면 어떤 부분부터 바꾸시겠어요?",
            "구체적인 코드의 이해를 어렵게 하는 점과 개선 방법이 연결되면 충분하다.",
            "변경한 코드가 실제로 더 읽기 쉬워졌는지 어떻게 확인하시겠어요?");

    private final String key;
    private final String content;
    private final Guide guide;

    ExperienceQuestion(String key, String content, String criterion, String probe) {
        this.key = key;
        this.content = content;
        this.guide = new Guide(criterion, probe);
    }

    public record Guide(String criterion, String probe) {
    }

    public Guide guide() {
        return guide;
    }

    public static Optional<Guide> guideForKey(String key) {
        return Arrays.stream(values()).filter(question -> question.key.equals(key)).map(ExperienceQuestion::guide)
                .findFirst();
    }

    /** 처음에는 역할부터, 이후에는 아직 안 본 질문부터 낸다. 전부 봤으면 가장 오래전에 본 질문을 고른다. */
    public static ExperienceQuestion first(List<String> recentKeys) {
        return nextUnused(recentKeys).orElseGet(() -> Arrays.stream(values())
                .max(Comparator.comparingInt(question -> recentKeys.indexOf(question.key)))
                .orElseThrow());
    }

    /** 이 연습에서 아직 쓰지 않은 첫 고정 질문. 다 썼으면 빈 값. */
    public static Optional<ExperienceQuestion> nextUnused(Collection<String> usedKeys) {
        return Arrays.stream(values())
                .filter(question -> !usedKeys.contains(question.key))
                .findFirst();
    }

    public String key() {
        return key;
    }

    public String content() {
        return content;
    }
}
