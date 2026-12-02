package io.interviewcodi.backend.practice.service;

import io.interviewcodi.backend.common.error.BusinessException;
import io.interviewcodi.backend.common.error.ErrorCode;
import io.interviewcodi.backend.practice.domain.AiRequestStatus;
import io.interviewcodi.backend.practice.domain.DiscardReason;
import io.interviewcodi.backend.practice.dto.AiRequestResponse;
import io.interviewcodi.backend.practice.dto.CreateResumeRequest;
import io.interviewcodi.backend.practice.dto.ResumeExperienceResponse;
import io.interviewcodi.backend.practice.dto.ResumeListResponse;
import io.interviewcodi.backend.practice.dto.ResumeResponse;
import io.interviewcodi.backend.practice.dto.ResumeSummaryResponse;
import io.interviewcodi.backend.practice.repository.AiRequestRepository;
import io.interviewcodi.backend.practice.repository.ResumeRepository;
import io.interviewcodi.backend.practice.repository.ResumeRepository.ClientRequestMatch;
import io.interviewcodi.backend.practice.repository.ResumeRepository.ResumeRow;
import io.interviewcodi.backend.user.service.UserAccountService;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 이력서의 저장·조회·삭제. 저장하면 분석 요청을 함께 쌓고, 분석(경험과 질문 만들기)은 워커가 한다.
 * 모든 메서드는 세션에서 꺼낸 사용자 ID를 받아 소유자를 확인한다.
 */
@Service
public class ResumeService {

    static final int MAX_ACTIVE_RESUMES = 20;
    static final int MAX_TITLE_LENGTH = 100;
    static final int MAX_CONTENT_LENGTH = 10_000;

    private final ResumeRepository resumeRepository;
    private final AiRequestRepository aiRequestRepository;
    private final UserAccountService userAccountService;

    ResumeService(ResumeRepository resumeRepository, AiRequestRepository aiRequestRepository,
                  UserAccountService userAccountService) {
        this.resumeRepository = resumeRepository;
        this.aiRequestRepository = aiRequestRepository;
        this.userAccountService = userAccountService;
    }

    /**
     * 이력서와 분석 요청을 한 트랜잭션에 저장한다.
     * <p>
     * 사용자 행을 먼저 잠가 같은 사용자의 저장을 한 줄로 세운다. 그래서 개수 세기와 저장 사이에 다른 저장이 끼어
     * 20개를 넘지 않고, 같은 {@code clientRequestId}의 중복 확인도 그 사이에 바뀌지 않는다.
     */
    @Transactional
    public CreateResult create(long userId, CreateResumeRequest request) {
        if (request.clientRequestId() == null) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
        String title = normalizeTitle(request.title());
        String content = normalizeContent(request.content());
        userAccountService.lockForLimitCheck(userId);

        // 같은 저장을 다시 보낸 경우(응답을 못 받은 재전송 등): 새로 만들지 않고 처음 결과를 돌려준다.
        Optional<ClientRequestMatch> existing = resumeRepository.findByClientRequestId(userId,
                request.clientRequestId());
        if (existing.isPresent()) {
            if (existing.get().deleted()) {
                throw new BusinessException(ErrorCode.RESUME_NOT_FOUND);
            }
            return new CreateResult(read(userId, existing.get().id()), false);
        }

        if (resumeRepository.countActive(userId) >= MAX_ACTIVE_RESUMES) {
            throw new BusinessException(ErrorCode.RESUME_LIMIT_EXCEEDED);
        }
        long resumeId = resumeRepository.insert(userId, title, content, request.clientRequestId());
        aiRequestRepository.insertResumeAnalysisPending(resumeId);
        return new CreateResult(read(userId, resumeId), true);
    }

    @Transactional(readOnly = true)
    public ResumeListResponse list(long userId) {
        List<ResumeSummaryResponse> items = resumeRepository.findSummaries(userId).stream()
                .map(row -> new ResumeSummaryResponse(row.id(), row.title(), row.createdAt(),
                        row.analysisStatus() == null ? null : row.analysisStatus().name(), row.experienceCount()))
                .toList();
        return new ResumeListResponse(items);
    }

    /** 여러 조회를 하나의 스냅샷에서 읽도록 읽기 트랜잭션으로 묶는다. */
    @Transactional(readOnly = true)
    public ResumeResponse get(long userId, long resumeId) {
        return read(userId, resumeId);
    }

    /**
     * 분석을 다시 요청한다. 가장 최근 분석이 실패했을 때만 새로 만들고, 처리 중이거나 성공했으면 그대로 둔다.
     * 이력서 행을 잠가 같은 재요청이 동시에 와도 하나만 만들고, 부분 유일 인덱스가 마지막으로 막는다.
     */
    @Transactional
    public CreateResult requestAnalysis(long userId, long resumeId) {
        if (!resumeRepository.lockForOwner(resumeId, userId)) {
            throw new BusinessException(ErrorCode.RESUME_NOT_FOUND);
        }
        boolean failed = aiRequestRepository.findLatestResumeAnalysis(resumeId)
                .map(latest -> latest.status() == AiRequestStatus.FAILED)
                .orElse(true);
        if (!failed) {
            return new CreateResult(read(userId, resumeId), false);
        }
        aiRequestRepository.insertResumeAnalysisPending(resumeId);
        return new CreateResult(read(userId, resumeId), true);
    }

    /**
     * 논리적 삭제. 아직 꺼내지 않은 분석 요청과, 이 이력서로 한 연습들의 대기 요청을 버린다. 처리 중인 요청은 워커가
     * 결과를 반영할 때 버린다.
     * <p>
     * 이력서 행을 {@code FOR UPDATE}로 잠가, 분석 결과 반영(같은 잠금)과 이력서 연습의 시작·진행·결과 반영(연습 행 다음
     * 공유 잠금)과 순서를 세운다. 연습 행은 잠그지 않으므로 잠금 순서(practices → resumes → ai_requests)가 뒤집히지 않는다.
     */
    @Transactional
    public void delete(long userId, long resumeId) {
        if (!resumeRepository.lockForOwner(resumeId, userId)) {
            throw new BusinessException(ErrorCode.RESUME_NOT_FOUND);
        }
        resumeRepository.softDelete(resumeId);
        aiRequestRepository.discardPendingResumeAnalysis(resumeId, DiscardReason.RESUME_DELETED);
        aiRequestRepository.discardPendingForResumePractices(resumeId, DiscardReason.RESUME_DELETED);
    }

    private ResumeResponse read(long userId, long resumeId) {
        ResumeRow resume = resumeRepository.findForOwner(resumeId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESUME_NOT_FOUND));
        AiRequestResponse analysis = aiRequestRepository.findLatestResumeAnalysis(resumeId)
                .map(row -> new AiRequestResponse(row.id(), row.status().name()))
                .orElse(null);
        List<ResumeExperienceResponse> experiences = resumeRepository.findExperiences(resumeId).stream()
                .map(row -> new ResumeExperienceResponse(row.id(), row.orderNo(), row.name(), row.summary()))
                .toList();
        return new ResumeResponse(resume.id(), resume.title(), resume.content(), resume.createdAt(), analysis,
                experiences);
    }

    private static String normalizeTitle(String title) {
        String stripped = title == null ? "" : title.strip();
        if (!withinLength(stripped, MAX_TITLE_LENGTH)) {
            throw new BusinessException(ErrorCode.INVALID_RESUME_TITLE);
        }
        return stripped;
    }

    /** 앞뒤 공백을 떼고 줄바꿈을 \n으로 맞춘다. 문단 사이 빈 줄 등 안쪽 모양은 그대로 둔다. */
    private static String normalizeContent(String content) {
        String normalized = content == null ? "" : content.replace("\r\n", "\n").replace('\r', '\n').strip();
        if (!withinLength(normalized, MAX_CONTENT_LENGTH)) {
            throw new BusinessException(ErrorCode.INVALID_RESUME_CONTENT);
        }
        return normalized;
    }

    /** DB의 {@code char_length}와 같게 코드 포인트로 센다. */
    private static boolean withinLength(String value, int max) {
        int length = value.codePointCount(0, value.length());
        return length >= 1 && length <= max;
    }

    public record CreateResult(ResumeResponse resume, boolean created) {
    }
}
