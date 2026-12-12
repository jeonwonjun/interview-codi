package io.interviewcodi.backend.practice.service;

import io.interviewcodi.backend.practice.client.FeedbackGenerator.FeedbackInput;
import io.interviewcodi.backend.practice.client.FeedbackGenerator.GeneratedFeedback;
import io.interviewcodi.backend.practice.client.FollowUpQuestionGenerator.FollowUpInput;
import io.interviewcodi.backend.practice.client.FollowUpQuestionGenerator.GeneratedQuestion;
import io.interviewcodi.backend.practice.client.FollowUpQuestionGenerator.Turn;
import io.interviewcodi.backend.practice.domain.AiRequestKind;
import io.interviewcodi.backend.practice.domain.ContactMasker;
import io.interviewcodi.backend.practice.domain.CsQuestionCatalog;
import io.interviewcodi.backend.practice.domain.CsQuestionCatalog.Question;
import io.interviewcodi.backend.practice.domain.CsTopic;
import io.interviewcodi.backend.practice.domain.DiscardReason;
import io.interviewcodi.backend.practice.domain.ExperienceQuestion;
import io.interviewcodi.backend.practice.domain.GroundedExperience;
import io.interviewcodi.backend.practice.domain.GroundedExperience.GroundedQuestion;
import io.interviewcodi.backend.practice.domain.PracticeStatus;
import io.interviewcodi.backend.practice.repository.AiRequestRepository;
import io.interviewcodi.backend.practice.repository.AiRequestRepository.ClaimedRequest;
import io.interviewcodi.backend.practice.repository.AnswerRepository;
import io.interviewcodi.backend.practice.repository.AnswerRepository.FeedbackSource;
import io.interviewcodi.backend.practice.repository.AnswerRepository.InterviewSource;
import io.interviewcodi.backend.practice.repository.AnswerRepository.RevisionSource;
import io.interviewcodi.backend.practice.repository.FeedbackRepository;
import io.interviewcodi.backend.practice.repository.PracticeRepository;
import io.interviewcodi.backend.practice.repository.PracticeRepository.LockedPractice;
import io.interviewcodi.backend.practice.repository.QuestionRepository;
import io.interviewcodi.backend.practice.repository.QuestionRepository.CurrentQuestion;
import io.interviewcodi.backend.practice.repository.RecordingRepository;
import io.interviewcodi.backend.practice.repository.RecordingRepository.TranscribeSource;
import io.interviewcodi.backend.practice.repository.ResumeRepository;
import io.interviewcodi.backend.practice.repository.ResumeRepository.AnalysisSource;
import java.time.Duration;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * AI 요청 큐의 짧은 트랜잭션들. AI 호출은 여기서 하지 않는다({@link AiRequestProcessingService}가 트랜잭션 밖에서 한다).
 * <p>
 * 결과 반영은 사용자 요청과 같은 순서로 잠근다: 연습 행 → 이력서 행 → 요청 행. 그래서 답변 교정·연습 마치기·삭제와
 * 결과 반영이 서로를 기다릴 수는 있어도 교착하지 않는다. 이력서 분석은 연습이 없어 이력서 행부터 잠근다.
 */
@Service
public class AiRequestQueueService {

    /** 꺼낸 요청의 임대 시간. AI 호출 제한 시간보다 길어야 한다. */
    static final Duration LEASE = Duration.ofSeconds(60);
    static final int MAX_ATTEMPTS = 3;
    private static final int PREVIOUS_ANSWER_LIMIT = 600;
    private static final Duration BASE_RETRY_DELAY = Duration.ofSeconds(5);

    private final AiRequestRepository aiRequestRepository;
    private final PracticeRepository practiceRepository;
    private final AnswerRepository answerRepository;
    private final FeedbackRepository feedbackRepository;
    private final QuestionRepository questionRepository;
    private final RecordingRepository recordingRepository;
    private final ResumeRepository resumeRepository;

    AiRequestQueueService(AiRequestRepository aiRequestRepository, PracticeRepository practiceRepository,
                          AnswerRepository answerRepository, FeedbackRepository feedbackRepository,
                          QuestionRepository questionRepository, RecordingRepository recordingRepository,
                          ResumeRepository resumeRepository) {
        this.aiRequestRepository = aiRequestRepository;
        this.practiceRepository = practiceRepository;
        this.answerRepository = answerRepository;
        this.feedbackRepository = feedbackRepository;
        this.questionRepository = questionRepository;
        this.recordingRepository = recordingRepository;
        this.resumeRepository = resumeRepository;
    }

    /**
     * 요청 하나를 꺼낸다. 꺼낼 것이 없으면 빈 값.
     * 임대가 끝나 다시 꺼낸 요청이 이미 최대 횟수를 넘었다면 FAILED로 끝내고, 이번에는 처리하지 않는다.
     */
    @Transactional
    public Optional<Claim> claim() {
        return claim(EnumSet.allOf(AiRequestKind.class));
    }

    /** {@code kinds}에 든 종류만 꺼낸다. */
    @Transactional
    public Optional<Claim> claim(Set<AiRequestKind> kinds) {
        Optional<ClaimedRequest> claimed = aiRequestRepository.claimNext(UUID.randomUUID(), LEASE, kinds);
        if (claimed.isEmpty()) {
            return Optional.empty();
        }
        ClaimedRequest request = claimed.get();
        if (request.attemptCount() > MAX_ATTEMPTS) {
            aiRequestRepository.markFailed(request.id(), "LEASE_EXPIRED");
            return Optional.of(Claim.skipped());
        }
        return Optional.of(Claim.of(request));
    }

    @Transactional
    public Optional<FeedbackInput> loadFeedbackInput(ClaimedRequest request) {
        PracticeForApply practice = lockPractice(request);
        if (discardBeforeGeneration(request, feedbackDiscardReason(practice, request))) {
            return Optional.empty();
        }
        FeedbackSource source = answerRepository.findFeedbackSource(request.answerRevisionId());
        InterviewSource interview = answerRepository.findInterviewSource(request.answerRevisionId());
        return Optional.of(new FeedbackInput(source.question(), ContactMasker.mask(source.answer()),
                source.previousSuggestion(), csQuestion(interview), previousTurns(request.practiceId(), interview),
                ExperienceQuestion.guideForKey(interview.presetKey()).orElse(null)));
    }

    private DiscardReason feedbackDiscardReason(PracticeForApply practice, ClaimedRequest request) {
        if (practice.removedReason() != null) {
            return practice.removedReason();
        }
        return answerRepository.isCurrentRevision(request.answerRevisionId()) ? null : DiscardReason.SUPERSEDED;
    }

    /** 요청을 꺼낸 뒤 자료가 사라졌다면 생성기에 본문을 넘기지 않는다. 외부 호출 전에 잠금을 놓는다. */
    private boolean discardBeforeGeneration(ClaimedRequest request, DiscardReason reason) {
        if (!aiRequestRepository.lockIfStillLeased(request.id(), request.leaseToken())) {
            return true;
        }
        if (reason == null) {
            return false;
        }
        aiRequestRepository.markDiscarded(request.id(), reason);
        return true;
    }

    private static Question csQuestion(InterviewSource interview) {
        if (interview.csTopic() == null) {
            return null;
        }
        return CsQuestionCatalog.find(CsTopic.valueOf(interview.csTopic()), interview.presetKey()).orElseThrow();
    }

    /**
     * 생성한 피드백을 반영한다. 그 사이 결과가 무의미해졌으면 버리고 사유를 남긴다.
     * <ul>
     * <li>연습이 삭제됨 → PRACTICE_DELETED</li>
     * <li>이력서 연습의 이력서가 삭제됨 → RESUME_DELETED</li>
     * <li>근거 버전이 교정되어 현재 버전이 아님 → SUPERSEDED</li>
     * <li>연습을 마친 것은 막지 않는다. 마치기 전에 접수한 피드백은 기록에 저장한다.</li>
     * </ul>
     *
     * @return 반영 결과. 임대를 잃었으면(다른 워커가 다시 꺼냄) 아무것도 하지 않는다
     */
    @Transactional
    public Outcome applyFeedback(ClaimedRequest request, GeneratedFeedback feedback) {
        PracticeForApply practice = lockPractice(request);
        if (!aiRequestRepository.lockIfStillLeased(request.id(), request.leaseToken())) {
            return Outcome.LEASE_LOST;
        }
        DiscardReason reason = feedbackDiscardReason(practice, request);
        if (reason != null) {
            aiRequestRepository.markDiscarded(request.id(), reason);
            return Outcome.DISCARDED;
        }
        feedbackRepository.insert(request.id(), request.answerRevisionId(), feedback.observation(),
                feedback.suggestion(), feedback.suggestionFocus(), feedback.previousReview(), feedback.generator(),
                feedback.nextStep());
        aiRequestRepository.markSucceeded(request.id());
        return Outcome.SUCCEEDED;
    }

    @Transactional
    public Optional<FollowUpInput> loadFollowUpInput(ClaimedRequest request) {
        PracticeForApply practice = lockPractice(request);
        if (discardBeforeGeneration(request, followUpDiscardReason(practice, request))) {
            return Optional.empty();
        }
        RevisionSource source = answerRepository.findRevisionSource(request.answerRevisionId());
        InterviewSource interview = answerRepository.findInterviewSource(request.answerRevisionId());
        return Optional.of(new FollowUpInput(source.question(), ContactMasker.mask(source.answer()),
                questionRepository.findContents(source.practiceId()), previousTurns(source.practiceId(), interview),
                interview.suggestionFocus(), csQuestion(interview), interview.nextStep(),
                ExperienceQuestion.guideForKey(interview.presetKey()).orElse(null)));
    }

    private List<Turn> previousTurns(long practiceId, InterviewSource interview) {
        if (interview.startOrder() == interview.currentOrder()) {
            return List.of();
        }
        return answerRepository.findPreviousTurns(practiceId, interview).stream()
                .map(turn -> new Turn(turn.question(), previousAnswer(turn.answer())))
                .toList();
    }

    // 잘린 이메일·전화번호가 그대로 남지 않도록 원문 전체에서 먼저 가린다.
    private static String previousAnswer(String answer) {
        String masked = ContactMasker.mask(answer);
        if (masked.codePointCount(0, masked.length()) <= PREVIOUS_ANSWER_LIMIT) {
            return masked;
        }
        return masked.substring(0, masked.offsetByCodePoints(0, PREVIOUS_ANSWER_LIMIT));
    }

    /**
     * 생성한 꼬리질문을 연습의 다음 질문으로 넣는다. 그 사이 결과가 무의미해졌으면 버리고 사유를 남긴다.
     * <ul>
     * <li>연습이 삭제됨 → PRACTICE_DELETED</li>
     * <li>이력서 연습의 이력서가 삭제됨 → RESUME_DELETED</li>
     * <li>연습을 마침 → PRACTICE_COMPLETED (피드백과 달리 마친 연습에 새 질문을 넣지 않는다)</li>
     * <li>근거 버전이 교정되어 현재 버전이 아님 → SUPERSEDED (교정한 내용으로 다시 요청해야 한다)</li>
     * <li>근거 질문이 더 이상 현재 질문이 아님(넘기기·다른 꼬리질문) → QUESTION_CHANGED</li>
     * </ul>
     */
    @Transactional
    public Outcome applyFollowUp(ClaimedRequest request, GeneratedQuestion question) {
        PracticeForApply practice = lockPractice(request);
        if (!aiRequestRepository.lockIfStillLeased(request.id(), request.leaseToken())) {
            return Outcome.LEASE_LOST;
        }
        DiscardReason reason = followUpDiscardReason(practice, request);
        if (reason != null) {
            aiRequestRepository.markDiscarded(request.id(), reason);
            return Outcome.DISCARDED;
        }
        questionRepository.insertFollowUp(request.practiceId(), questionRepository.nextOrderNo(request.practiceId()),
                question.content(), request.answerRevisionId(), request.id());
        aiRequestRepository.markSucceeded(request.id());
        return Outcome.SUCCEEDED;
    }

    private DiscardReason followUpDiscardReason(PracticeForApply practice, ClaimedRequest request) {
        if (practice.removedReason() != null) {
            return practice.removedReason();
        }
        if (practice.status() != PracticeStatus.IN_PROGRESS) {
            return DiscardReason.PRACTICE_COMPLETED;
        }
        if (!answerRepository.isCurrentRevision(request.answerRevisionId())
                || !answerRepository.isLatestAttempt(request.answerRevisionId())) {
            return DiscardReason.SUPERSEDED;
        }
        long sourceQuestionId = answerRepository.findRevisionSource(request.answerRevisionId()).questionId();
        CurrentQuestion current = questionRepository.findCurrent(request.practiceId()).orElseThrow();
        if (current.id() != sourceQuestionId || current.skipped()) {
            return DiscardReason.QUESTION_CHANGED;
        }
        return null;
    }

    @Transactional(readOnly = true)
    public TranscribeSource loadTranscribeSource(ClaimedRequest request) {
        return recordingRepository.findTranscribeSource(request.recordingId());
    }

    /**
     * 인식 문구를 음성 시도의 버전 1로 저장하고, 그 버전의 피드백 요청을 같은 트랜잭션에 만든다.
     * 그래서 "인식은 됐는데 피드백 요청이 없는" 상태가 생기지 않는다.
     * <ul>
     * <li>연습이 삭제됨 → PRACTICE_DELETED</li>
     * <li>이력서 연습의 이력서가 삭제됨 → RESUME_DELETED</li>
     * <li>연습을 마친 것·질문을 넘긴 것은 막지 않는다. 텍스트 답변처럼, 제출한 답변은 기록에 남기고 피드백한다.</li>
     * </ul>
     *
     * @param text 앞뒤 공백을 지운, 1자 이상 3,000자 이하의 인식 문구
     */
    @Transactional
    public Outcome applyTranscription(ClaimedRequest request, String text) {
        PracticeForApply practice = lockPractice(request);
        if (!aiRequestRepository.lockIfStillLeased(request.id(), request.leaseToken())) {
            return Outcome.LEASE_LOST;
        }
        DiscardReason removed = practice.removedReason();
        if (removed != null) {
            aiRequestRepository.markDiscarded(request.id(), removed);
            return Outcome.DISCARDED;
        }
        long answerId = recordingRepository.findTranscribeSource(request.recordingId()).answerId();
        long revisionId = answerRepository.insertRevision(answerId, 1, text);
        aiRequestRepository.insertPending(request.practiceId(), AiRequestKind.FEEDBACK, revisionId);
        aiRequestRepository.markSucceeded(request.id());
        return Outcome.SUCCEEDED;
    }

    /**
     * 분석에 보낼 본문. 이력서를 그사이 지웠으면 빈 값(AI를 부르지 않고 바로 버린다).
     */
    @Transactional(readOnly = true)
    public Optional<String> loadResumeContent(ClaimedRequest request) {
        AnalysisSource source = resumeRepository.findAnalysisSource(request.resumeId());
        return source.deleted() ? Optional.empty() : Optional.of(source.content());
    }

    /**
     * 원문과 대조해 남긴 경험과 질문을 저장한다. 경험이 없으면 경험 0개로 성공한다(화면은 "찾지 못했어요").
     * <ul>
     * <li>이력서가 삭제됨 → RESUME_DELETED. 이력서 행을 잠그고 확인하므로, 삭제가 커밋된 뒤에는 반영하지 않는다.</li>
     * </ul>
     */
    @Transactional
    public Outcome applyResumeAnalysis(ClaimedRequest request, List<GroundedExperience> experiences) {
        boolean deleted = resumeRepository.lockByIdReturningDeleted(request.resumeId());
        if (!aiRequestRepository.lockIfStillLeased(request.id(), request.leaseToken())) {
            return Outcome.LEASE_LOST;
        }
        if (deleted) {
            aiRequestRepository.markDiscarded(request.id(), DiscardReason.RESUME_DELETED);
            return Outcome.DISCARDED;
        }
        for (int i = 0; i < experiences.size(); i++) {
            GroundedExperience experience = experiences.get(i);
            long experienceId = resumeRepository.insertExperience(request.resumeId(), request.id(), i + 1,
                    experience.name(), experience.summary());
            List<GroundedQuestion> questions = experience.questions();
            for (int j = 0; j < questions.size(); j++) {
                resumeRepository.insertQuestion(experienceId, j + 1, questions.get(j).content(),
                        questions.get(j).quote());
            }
        }
        aiRequestRepository.markSucceeded(request.id());
        return Outcome.SUCCEEDED;
    }

    /** 다시 시도해도 결과가 같은 실패(빈 인식 결과 등). 재시도 없이 FAILED로 끝낸다. */
    @Transactional
    public Outcome failWithoutRetry(ClaimedRequest request, String errorType) {
        lockOwner(request);
        if (!aiRequestRepository.lockIfStillLeased(request.id(), request.leaseToken())) {
            return Outcome.LEASE_LOST;
        }
        aiRequestRepository.markFailed(request.id(), errorType);
        return Outcome.FAILED;
    }

    /**
     * 생성 실패. {@link #MAX_ATTEMPTS}번째 실패면 FAILED(사용자가 재요청할 수 있음), 아니면 간격을 늘려 다시 시도한다.
     */
    @Transactional
    public Outcome fail(ClaimedRequest request, String errorType) {
        lockOwner(request);
        if (!aiRequestRepository.lockIfStillLeased(request.id(), request.leaseToken())) {
            return Outcome.LEASE_LOST;
        }
        if (request.attemptCount() >= MAX_ATTEMPTS) {
            aiRequestRepository.markFailed(request.id(), errorType);
            return Outcome.FAILED;
        }
        Duration delay = BASE_RETRY_DELAY.multipliedBy(1L << (request.attemptCount() - 1));
        aiRequestRepository.retryLater(request.id(), delay, errorType);
        return Outcome.RETRY_SCHEDULED;
    }

    /**
     * 연습 행을 잠그고, 이력서 연습이면 이력서 행을 공유 잠금으로 잡는다(잠금 순서: practices → resumes → ai_requests).
     * 이력서 삭제는 같은 행을 {@code FOR UPDATE}로 잠그므로, 삭제가 커밋된 뒤에는 결과를 반영하지 않는다.
     */
    private PracticeForApply lockPractice(ClaimedRequest request) {
        LockedPractice practice = practiceRepository.lockById(request.practiceId()).orElseThrow();
        boolean resumeDeleted = practice.resumeId() != null
                && resumeRepository.lockSharedReturningDeleted(practice.resumeId());
        return new PracticeForApply(practice.status(), practice.deleted(), resumeDeleted);
    }

    private record PracticeForApply(PracticeStatus status, boolean deleted, boolean resumeDeleted) {

        /** 결과를 반영할 곳이 사라졌으면 그 사유. 연습 삭제를 먼저 본다. */
        DiscardReason removedReason() {
            if (deleted) {
                return DiscardReason.PRACTICE_DELETED;
            }
            return resumeDeleted ? DiscardReason.RESUME_DELETED : null;
        }
    }

    /** 결과 반영과 같은 순서로, 요청 행보다 먼저 요청의 주인(연습 또는 이력서) 행을 잠근다. */
    private void lockOwner(ClaimedRequest request) {
        if (request.kind() == AiRequestKind.RESUME_ANALYSIS) {
            resumeRepository.lockByIdReturningDeleted(request.resumeId());
            return;
        }
        practiceRepository.lockById(request.practiceId()).orElseThrow();
    }

    /** @param request 처리할 요청. 꺼냈지만 처리하지 않고 끝낸 경우 null */
    public record Claim(ClaimedRequest request) {

        static Claim of(ClaimedRequest request) {
            return new Claim(request);
        }

        static Claim skipped() {
            return new Claim(null);
        }
    }

    public enum Outcome {
        SUCCEEDED,
        DISCARDED,
        RETRY_SCHEDULED,
        FAILED,
        LEASE_LOST
    }
}
