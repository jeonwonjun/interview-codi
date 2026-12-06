package io.interviewcodi.backend.practice.service;

import io.interviewcodi.backend.practice.repository.PracticePurgeRepository;
import io.interviewcodi.backend.practice.storage.RecordingStorage;
import java.time.Duration;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 보관 기간이 지난 연습·이력서의 파기(결정 기록 0011).
 * <p>
 * 한 묶음({@value #BATCH_SIZE}개)씩 따로 트랜잭션으로 지워, 오래 잠그거나 긴 트랜잭션 하나가 실패해 전부 되돌아가지 않게
 * 한다. 녹음 파일은 행을 지운 뒤 커밋 전에 지운다. 파일을 지우다 실패하면 행 삭제도 되돌아가 다음 실행에서 다시
 * 지운다(이미 지운 파일은 건너뛴다). 반대 순서면 커밋 뒤 파일 삭제가 실패할 때 어느 행도 가리키지 않는 파일이 남는다.
 */
@Service
public class PracticePurgeService {

    static final int BATCH_SIZE = 100;

    private final PracticePurgeRepository purgeRepository;
    private final RecordingStorage recordingStorage;
    private final TransactionTemplate transaction;

    PracticePurgeService(PracticePurgeRepository purgeRepository, RecordingStorage recordingStorage,
                         PlatformTransactionManager transactionManager) {
        this.purgeRepository = purgeRepository;
        this.recordingStorage = recordingStorage;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /**
     * 지운 지 {@code retention}이 지난 연습을 파기하고, 이력서는 이 순서로 정리한다.
     * <ol>
     *     <li>그 이력서로 한 연습이 남지 않았으면 분석 결과까지 모두 파기한다.</li>
     *     <li>연습이 남아 있으면 연습 기록에 보이는 제목·경험 이름만 남기고 본문을 지운다. 그 연습이 파기되면 다음
     *     실행에서 1로 지운다.</li>
     * </ol>
     */
    public PurgeResult purgeExpired(Duration retention) {
        int practices = repeat(() -> purgePracticeBatch(purgeRepository.lockExpiredPractices(retention, BATCH_SIZE)));
        int resumes = repeat(() -> purgeResumeBatch(purgeRepository.lockExpiredUnusedResumes(retention, BATCH_SIZE)));
        int erasedResumes = repeat(() -> eraseResumeBatch(
                purgeRepository.lockExpiredUsedResumesWithContent(retention, BATCH_SIZE)));
        return new PurgeResult(practices, resumes, erasedResumes);
    }

    /** 탈퇴한 사용자의 연습·이력서를 삭제 표시와 상관없이 모두 파기한다. */
    public PurgeResult purgeAllOf(long userId) {
        int practices = repeat(() -> purgePracticeBatch(purgeRepository.lockPracticesOf(userId, BATCH_SIZE)));
        int resumes = repeat(() -> purgeResumeBatch(purgeRepository.lockUnusedResumesOf(userId, BATCH_SIZE)));
        return new PurgeResult(practices, resumes, 0);
    }

    /** 대상을 고르는 일부터 한 트랜잭션에서 한 묶음씩, 덜 찬 묶음이 나올 때까지 되풀이한다. */
    private int repeat(Supplier<Integer> batch) {
        int total = 0;
        int purged;
        do {
            purged = transaction.execute(status -> batch.get());
            total += purged;
        } while (purged == BATCH_SIZE);
        return total;
    }

    private int purgePracticeBatch(List<Long> practiceIds) {
        if (practiceIds.isEmpty()) {
            return 0;
        }
        List<String> recordingKeys = purgeRepository.findRecordingKeys(practiceIds);
        purgeRepository.deletePractices(practiceIds);
        recordingKeys.forEach(recordingStorage::delete);
        return practiceIds.size();
    }

    private int purgeResumeBatch(List<Long> resumeIds) {
        if (resumeIds.isEmpty()) {
            return 0;
        }
        purgeRepository.deleteResumes(resumeIds);
        return resumeIds.size();
    }

    private int eraseResumeBatch(List<Long> resumeIds) {
        if (resumeIds.isEmpty()) {
            return 0;
        }
        purgeRepository.eraseResumeContents(resumeIds);
        return resumeIds.size();
    }

    /**
     * @param practices     파기한 연습 수
     * @param resumes       파기한 이력서 수
     * @param erasedResumes 연습 기록 때문에 행은 남기고 본문만 지운 이력서 수
     */
    public record PurgeResult(int practices, int resumes, int erasedResumes) {
    }
}
