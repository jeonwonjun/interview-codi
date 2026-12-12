package io.interviewcodi.backend.practice.service;

import io.interviewcodi.backend.common.error.BusinessException;
import io.interviewcodi.backend.common.error.ErrorCode;
import io.interviewcodi.backend.practice.domain.AiRequestKind;
import io.interviewcodi.backend.practice.domain.CsQuestionCatalog;
import io.interviewcodi.backend.practice.domain.CsQuestionSelector;
import io.interviewcodi.backend.practice.domain.CsTopic;
import io.interviewcodi.backend.practice.domain.DiscardReason;
import io.interviewcodi.backend.practice.domain.ExperienceQuestion;
import io.interviewcodi.backend.practice.domain.PracticeStatus;
import io.interviewcodi.backend.practice.domain.StartMode;
import io.interviewcodi.backend.practice.dto.AiRequestResponse;
import io.interviewcodi.backend.practice.dto.AnswerAttemptResponse;
import io.interviewcodi.backend.practice.dto.CreatePracticeRequest;
import io.interviewcodi.backend.practice.dto.PracticeListResponse;
import io.interviewcodi.backend.practice.dto.PracticeResponse;
import io.interviewcodi.backend.practice.dto.PracticeResumeResponse;
import io.interviewcodi.backend.practice.dto.PracticeSummaryResponse;
import io.interviewcodi.backend.practice.dto.QuestionResponse;
import io.interviewcodi.backend.practice.repository.AiRequestRepository;
import io.interviewcodi.backend.practice.repository.PracticeRepository;
import io.interviewcodi.backend.practice.repository.PracticeRepository.PracticeRow;
import io.interviewcodi.backend.practice.repository.PracticeRepository.PracticeSummaryRow;
import io.interviewcodi.backend.practice.repository.QuestionRepository;
import io.interviewcodi.backend.practice.repository.QuestionRepository.QuestionRow;
import io.interviewcodi.backend.practice.repository.ResumeRepository;
import io.interviewcodi.backend.practice.repository.ResumeRepository.PracticeResumeRow;
import io.interviewcodi.backend.practice.repository.ResumeRepository.ResumeQuestionRow;
import io.interviewcodi.backend.practice.service.PracticeLocker.ProgressLock;
import io.interviewcodi.backend.user.service.UserAccountService;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 연습의 생성·조회·마치기·삭제. 모든 메서드는 세션에서 꺼낸 사용자 ID를 받아 소유자를 확인한다.
 */
@Service
public class PracticeService {

    private final PracticeRepository practiceRepository;
    private final QuestionRepository questionRepository;
    private final AiRequestRepository aiRequestRepository;
    private final ResumeRepository resumeRepository;
    private final PracticeLocker practiceLocker;
    private final AnswerAttemptReader answerAttemptReader;
    private final UserAccountService userAccountService;

    PracticeService(PracticeRepository practiceRepository, QuestionRepository questionRepository,
                    AiRequestRepository aiRequestRepository, ResumeRepository resumeRepository,
                    PracticeLocker practiceLocker, AnswerAttemptReader answerAttemptReader,
                    UserAccountService userAccountService) {
        this.practiceLocker = practiceLocker;
        this.resumeRepository = resumeRepository;
        this.practiceRepository = practiceRepository;
        this.questionRepository = questionRepository;
        this.aiRequestRepository = aiRequestRepository;
        this.answerAttemptReader = answerAttemptReader;
        this.userAccountService = userAccountService;
    }

    /**
     * 연습과 첫 질문을 함께 저장한다. 탈퇴와 같은 순서로 사용자 행을 이력서보다 먼저 잠근다.
     * <ul>
     * <li>{@code EXPERIENCE}: 첫 고정 질문</li>
     * <li>{@code RESUME}: 고른 경험의 1번 이력서 질문. 인용문을 질문에 복사한다.</li>
     * <li>{@code CS}: 고른 주제의 기본 면접 질문 하나</li>
     * </ul>
     */
    @Transactional
    public long create(long userId, CreatePracticeRequest request) {
        userAccountService.lockActiveUser(userId);
        if (StartMode.EXPERIENCE.name().equals(request.startMode())) {
            if (request.csTopic() != null) {
                throw new BusinessException(ErrorCode.INVALID_REQUEST);
            }
            long practiceId = practiceRepository.insert(userId, StartMode.EXPERIENCE);
            List<String> recentKeys = questionRepository.findRecentExperienceKeys(userId);
            questionRepository.insertPreset(practiceId, 1, ExperienceQuestion.first(recentKeys));
            return practiceId;
        }
        if (StartMode.RESUME.name().equals(request.startMode())) {
            if (request.csTopic() != null) {
                throw new BusinessException(ErrorCode.INVALID_REQUEST);
            }
            return createFromResume(userId, request.resumeId(), request.experienceId());
        }
        if (StartMode.CS.name().equals(request.startMode())) {
            if (request.csTopic() == null || request.resumeId() != null || request.experienceId() != null) {
                throw new BusinessException(ErrorCode.INVALID_REQUEST);
            }
            CsTopic topic;
            try {
                topic = CsTopic.valueOf(request.csTopic());
            } catch (IllegalArgumentException exception) {
                throw new BusinessException(ErrorCode.INVALID_REQUEST);
            }
            long practiceId = practiceRepository.insertCs(userId, topic);
            questionRepository.insertCsPreset(practiceId, 1, CsQuestionSelector.randomFirst(topic));
            return practiceId;
        }
        throw new BusinessException(ErrorCode.UNSUPPORTED_START_MODE);
    }

    /**
     * 이력서 행을 공유 잠금으로 잡고 삭제되지 않았는지 확인한 뒤 만든다. 이력서 삭제({@code FOR UPDATE})와 한 줄로 서므로,
     * 삭제가 커밋된 뒤에는 그 이력서로 연습을 시작하지 않는다.
     */
    private long createFromResume(long userId, Long resumeId, Long experienceId) {
        if (resumeId == null || experienceId == null) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
        if (!resumeRepository.lockSharedForOwner(resumeId, userId)) {
            throw new BusinessException(ErrorCode.RESUME_NOT_FOUND);
        }
        ResumeQuestionRow first = resumeRepository.findFirstQuestion(resumeId, experienceId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESUME_EXPERIENCE_NOT_FOUND));
        long practiceId = practiceRepository.insertResume(userId, resumeId, experienceId);
        questionRepository.insertResume(practiceId, 1, first.id(), first.content(), first.sourceQuote());
        return practiceId;
    }

    @Transactional(readOnly = true)
    public PracticeListResponse list(long userId) {
        List<PracticeSummaryResponse> items = practiceRepository.findSummaries(userId).stream()
                .map(PracticeService::toSummary)
                .toList();
        return new PracticeListResponse(items);
    }

    private static PracticeSummaryResponse toSummary(PracticeSummaryRow row) {
        String reason = readOnlyReason(row.status(), row.resumeDeleted());
        return new PracticeSummaryResponse(row.id(), row.startMode().name(), row.csTopic(), row.status().name(),
                row.createdAt(), row.completedAt(), row.questionCount(), row.answerCount(), row.lastAnsweredAt(),
                reason == null, reason, row.firstQuestion());
    }

    /** 여러 조회를 하나의 스냅샷에서 읽도록 읽기 트랜잭션으로 묶는다. */
    @Transactional(readOnly = true)
    public PracticeResponse get(long userId, long practiceId) {
        PracticeRow practice = practiceRepository.findForOwner(practiceId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.PRACTICE_NOT_FOUND));
        List<QuestionRow> questions = questionRepository.findByPractice(practiceId);
        Map<Long, List<AnswerAttemptResponse>> attemptsByQuestion = answerAttemptReader.readByQuestion(practiceId);

        long currentQuestionId = questions.getLast().id();
        List<QuestionResponse> questionResponses = questions.stream()
                .map(question -> new QuestionResponse(question.id(), question.orderNo(), question.content(),
                        question.sourceKind().name(), question.sourceQuote(), question.skipped(),
                        question.id() == currentQuestionId,
                        attemptsByQuestion.getOrDefault(question.id(), List.of())))
                .toList();

        PracticeResumeResponse resume = practice.resumeId() == null ? null
                : toResponse(resumeRepository.findPracticeResume(practice.resumeId(), practice.resumeExperienceId()));
        String readOnlyReason = readOnlyReason(practice.status(), resume != null && resume.deleted());
        boolean canProceed = readOnlyReason == null;
        return new PracticeResponse(practice.id(), practice.startMode().name(), practice.csTopic(),
                practice.status().name(), practice.createdAt(), practice.completedAt(), canProceed,
                canProceed && hasNextTopic(practice, questions), readOnlyReason, resume, questionResponses,
                aiRequestRepository.findActiveFollowUp(practiceId)
                        .map(request -> new AiRequestResponse(request.id(), request.status().name()))
                        .orElse(null));
    }

    private static boolean hasNextTopic(PracticeRow practice, List<QuestionRow> questions) {
        List<String> usedKeys = questions.stream().map(QuestionRow::presetKey).filter(Objects::nonNull).toList();
        if (practice.startMode() == StartMode.CS) {
            return CsQuestionCatalog.forTopic(CsTopic.valueOf(practice.csTopic())).stream()
                    .anyMatch(question -> !usedKeys.contains(question.key()));
        }
        // 이력서 연습에서는 같은 경험의 질문을 모두 사용한 뒤에만 일반 경험 질문을 소진할 수 있다.
        return ExperienceQuestion.nextUnused(usedKeys).isPresent();
    }

    /** 마친 연습은 {@code COMPLETED}, 이력서를 지운 연습은 {@code RESUME_DELETED}. 둘 다면 마친 쪽을 먼저 알린다. */
    private static String readOnlyReason(PracticeStatus status, boolean resumeDeleted) {
        if (status != PracticeStatus.IN_PROGRESS) {
            return status.name();
        }
        if (resumeDeleted) {
            return "RESUME_DELETED";
        }
        return null;
    }

    private static PracticeResumeResponse toResponse(PracticeResumeRow row) {
        return new PracticeResumeResponse(row.id(), row.title(), row.experienceName(), row.deleted());
    }

    /**
     * 연습을 마친다. 이미 마쳤으면 완료 시각을 바꾸지 않는다.
     * 꼬리질문 요청은 버리고, 피드백 요청은 그대로 두어 완료 후에도 결과를 저장한다.
     * 이력서를 지운 연습은 기록 보기·삭제만 되므로 마치지 않는다({@code RESUME_DELETED}).
     */
    @Transactional
    public void complete(long userId, long practiceId) {
        ProgressLock lock = practiceLocker.lockForOwner(practiceId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.PRACTICE_NOT_FOUND));
        if (lock.status() == PracticeStatus.COMPLETED) {
            return;
        }
        lock.requireProceedable();
        practiceRepository.complete(practiceId);
        aiRequestRepository.discardPending(practiceId, AiRequestKind.FOLLOW_UP_QUESTION,
                DiscardReason.PRACTICE_COMPLETED);
    }

    /** 논리적 삭제. 아직 꺼내지 않은 AI 요청은 버린다. 처리 중인 요청은 워커가 결과를 반영할 때 버린다. */
    @Transactional
    public void delete(long userId, long practiceId) {
        practiceRepository.lockForOwner(practiceId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.PRACTICE_NOT_FOUND));
        practiceRepository.softDelete(practiceId);
        aiRequestRepository.discardAllPending(practiceId, DiscardReason.PRACTICE_DELETED);
    }

    /**
     * 탈퇴: 사용자의 연습과 이력서를 모두 논리 삭제하고 아직 꺼내지 않은 AI 요청을 버린다. 처리 중인 요청은 워커가 결과를
     * 반영할 때 연습·이력서가 지워진 것을 보고 버린다.
     * <p>
     * 잠금 순서(practices → resumes → ai_requests)를 지킨다. 호출한 쪽이 사용자 행을 먼저 잠근 트랜잭션 안에서 부른다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteAllOf(long userId) {
        practiceRepository.softDeleteAllOf(userId);
        resumeRepository.softDeleteAllOf(userId);
        aiRequestRepository.discardAllPendingOf(userId, DiscardReason.USER_WITHDRAWN);
    }
}
