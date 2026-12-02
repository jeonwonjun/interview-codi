package io.interviewcodi.backend.practice.client;

import java.util.List;

/**
 * 이력서에서 연습할 경험과 경험별 질문을 찾는 외부 생성기. 워커가 트랜잭션 밖에서 호출하므로, 구현은 DB를 만지지 않고
 * 입력만 보고 결과를 돌려준다.
 * <p>
 * 돌려준 인용문은 믿지 않는다. 워커가 이력서 원문과 대조해 찾지 못한 인용문의 질문은 버린다.
 */
public interface ResumeAnalyzer {

    /**
     * @throws AiGenerationException 생성에 실패했을 때. 일시적인 실패면 워커가 다시 시도한다.
     */
    GeneratedAnalysis analyze(ResumeAnalysisInput input);

    /**
     * @param maskedContent 이메일·전화번호를 가린 이력서 본문
     */
    record ResumeAnalysisInput(String maskedContent) {
    }

    /**
     * @param experiences 찾은 경험. 이력서에 프로젝트 경험이 없으면 비어 있다
     * @param generator   생성기·모델 이름(품질 비교용)
     */
    record GeneratedAnalysis(List<GeneratedExperience> experiences, String generator) {
    }

    record GeneratedExperience(String name, String summary, List<GeneratedResumeQuestion> questions) {
    }

    /**
     * @param quote 질문의 근거로 삼은 이력서 문장. 원문을 그대로 옮겨야 한다
     */
    record GeneratedResumeQuestion(String content, String quote) {
    }
}
