package io.interviewcodi.backend.practice.service;

import io.interviewcodi.backend.practice.client.ResumeAnalyzer.GeneratedAnalysis;
import io.interviewcodi.backend.practice.client.ResumeAnalyzer.GeneratedExperience;
import io.interviewcodi.backend.practice.client.ResumeAnalyzer.GeneratedResumeQuestion;
import io.interviewcodi.backend.practice.domain.GroundedExperience;
import io.interviewcodi.backend.practice.domain.GroundedExperience.GroundedQuestion;
import io.interviewcodi.backend.practice.domain.QuoteLocator;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * 분석 결과에서 원문에 근거한 것만 남긴다.
 * <ul>
 * <li>인용문을 원문에서 찾지 못한 질문, 비었거나 500자를 넘는 질문은 버린다.</li>
 * <li>같은 경험에서 공백·영문 대소문자·문장 끝 부호만 다른 질문은 근거가 확인된 첫 질문만 남긴다.</li>
 * <li>질문이 하나도 남지 않은 경험, 이름이 빈 경험은 버린다.</li>
 * <li>경험은 5개, 경험마다 질문은 3개까지. 이름·설명이 길면 자른다(화면 표시용이라 잘라도 근거가 바뀌지 않는다).</li>
 * </ul>
 * 생성 품질 평가(resumeEval)도 서비스와 같은 기준으로 세려고 이 클래스를 쓴다.
 */
public final class ResumeAnalysisGrounding {

    static final int MAX_EXPERIENCES = 5;
    public static final int MAX_QUESTIONS_PER_EXPERIENCE = 3;
    private static final int MAX_NAME_LENGTH = 100;
    private static final int MAX_SUMMARY_LENGTH = 300;
    private static final int MAX_QUESTION_LENGTH = 500;

    private ResumeAnalysisGrounding() {
    }

    /** @param maskedContent AI에 보낸 본문 */
    public static List<GroundedExperience> ground(String maskedContent, GeneratedAnalysis analysis) {
        List<GroundedExperience> grounded = new ArrayList<>();
        for (GeneratedExperience experience : analysis.experiences()) {
            if (grounded.size() == MAX_EXPERIENCES) {
                break;
            }
            String name = truncate(strip(experience.name()), MAX_NAME_LENGTH);
            List<GroundedQuestion> questions = groundQuestions(maskedContent, experience.questions());
            if (name.isEmpty() || questions.isEmpty()) {
                continue;
            }
            String summary = truncate(strip(experience.summary()), MAX_SUMMARY_LENGTH);
            grounded.add(new GroundedExperience(name, summary.isEmpty() ? null : summary, questions));
        }
        return grounded;
    }

    /** AI가 질문을 하나라도 냈는지. 냈는데 모두 버려졌다면 다시 시도할 만하다. */
    static boolean hasAnyQuestion(GeneratedAnalysis analysis) {
        return analysis.experiences().stream().anyMatch(experience -> !experience.questions().isEmpty());
    }

    private static List<GroundedQuestion> groundQuestions(String maskedContent,
                                                          List<GeneratedResumeQuestion> generated) {
        List<GroundedQuestion> questions = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (GeneratedResumeQuestion question : generated) {
            if (questions.size() == MAX_QUESTIONS_PER_EXPERIENCE) {
                break;
            }
            String content = strip(question.content());
            int length = content.codePointCount(0, content.length());
            if (length < 1 || length > MAX_QUESTION_LENGTH) {
                continue;
            }
            Optional<String> quote = QuoteLocator.locate(maskedContent, question.quote());
            if (quote.isEmpty()) {
                continue;
            }
            String key = content.toLowerCase(Locale.ROOT).replaceAll("(?U)\\s+", "").replaceAll("[?!.？！。]+$", "");
            if (!key.isEmpty() && seen.add(key)) {
                questions.add(new GroundedQuestion(content, quote.get()));
            }
        }
        return questions;
    }

    private static String strip(String value) {
        return value == null ? "" : value.strip();
    }

    private static String truncate(String value, int maxCodePoints) {
        if (value.codePointCount(0, value.length()) <= maxCodePoints) {
            return value;
        }
        return value.substring(0, value.offsetByCodePoints(0, maxCodePoints)).strip();
    }
}
