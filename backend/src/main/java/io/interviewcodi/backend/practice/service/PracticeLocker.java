package io.interviewcodi.backend.practice.service;

import io.interviewcodi.backend.common.error.BusinessException;
import io.interviewcodi.backend.common.error.ErrorCode;
import io.interviewcodi.backend.practice.domain.CsTopic;
import io.interviewcodi.backend.practice.domain.PracticeStatus;
import io.interviewcodi.backend.practice.repository.PracticeRepository;
import io.interviewcodi.backend.practice.repository.ResumeRepository;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * 진행(답변·교정·피드백 재요청·꼬리질문·넘기기·인식 재요청)을 바꾸는 사용자 요청이 먼저 잡는 잠금.
 * <p>
 * 연습 행을 잠근 뒤, 이력서 연습이면 이력서 행을 공유 잠금으로 잡아 삭제 여부를 확인한다(잠금 순서: practices → resumes
 * → ai_requests). 이력서 삭제는 같은 행을 {@code FOR UPDATE}로 잠그므로, 삭제가 커밋된 뒤에는 진행하지 않는다.
 */
@Component
class PracticeLocker {

    private final PracticeRepository practiceRepository;
    private final ResumeRepository resumeRepository;

    PracticeLocker(PracticeRepository practiceRepository, ResumeRepository resumeRepository) {
        this.practiceRepository = practiceRepository;
        this.resumeRepository = resumeRepository;
    }

    /** 본인의 삭제되지 않은 연습이 아니면 빈 값. */
    Optional<ProgressLock> lockForOwner(long practiceId, long userId) {
        return practiceRepository.lockForOwner(practiceId, userId)
                .map(practice -> new ProgressLock(practice.status(),
                        practice.resumeId() != null && resumeRepository.lockSharedReturningDeleted(practice.resumeId()),
                        practice.resumeExperienceId(), practice.csTopic()));
    }

    /** @param resumeExperienceId 이력서 연습이 아니면 null */
    record ProgressLock(PracticeStatus status, boolean resumeDeleted, Long resumeExperienceId, CsTopic csTopic) {

        /** 마친 연습이면 {@code PRACTICE_COMPLETED}, 이력서를 지웠으면 {@code RESUME_DELETED}. */
        void requireProceedable() {
            if (status != PracticeStatus.IN_PROGRESS) {
                throw new BusinessException(ErrorCode.PRACTICE_COMPLETED);
            }
            if (resumeDeleted) {
                throw new BusinessException(ErrorCode.RESUME_DELETED);
            }
        }
    }
}
