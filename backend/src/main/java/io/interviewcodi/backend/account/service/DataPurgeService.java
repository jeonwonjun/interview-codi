package io.interviewcodi.backend.account.service;

import io.interviewcodi.backend.practice.service.PracticePurgeService;
import io.interviewcodi.backend.practice.service.PracticePurgeService.PurgeResult;
import io.interviewcodi.backend.user.service.UserAccountService;
import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 지운 지 보관 기간이 지난 자료를 파기한다(결정 기록 0011).
 * <ul>
 *     <li>사용자가 지운 연습·이력서: 지운 지 보관 기간이 지나면 파기한다.</li>
 *     <li>탈퇴한 사용자: 탈퇴한 지 보관 기간이 지나면 연습·이력서를 삭제 표시와 상관없이 모두 파기하고 회원 행도 지운다.</li>
 * </ul>
 * 연습·이력서 도메인과 사용자 도메인을 함께 다루므로 탈퇴처럼 {@code account}에 둔다.
 */
@Service
public class DataPurgeService {

    private static final Logger log = LoggerFactory.getLogger(DataPurgeService.class);
    private static final int USER_BATCH_SIZE = 100;

    private final PracticePurgeService practicePurgeService;
    private final UserAccountService userAccountService;
    private final Duration retention;

    DataPurgeService(PracticePurgeService practicePurgeService, UserAccountService userAccountService,
                     @Value("${account.purge.retention}") Duration retention) {
        this.practicePurgeService = practicePurgeService;
        this.userAccountService = userAccountService;
        this.retention = retention;
    }

    public void purgeExpired() {
        PurgeResult deleted = practicePurgeService.purgeExpired(retention);
        int users = purgeWithdrawnUsers();
        log.info("Purged data deleted more than {} ago: practices={}, resumes={}, erasedResumes={}, users={}",
                retention, deleted.practices(), deleted.resumes(), deleted.erasedResumes(), users);
    }

    /** 처리 중인 AI 요청 때문에 지우지 못한 사용자는 건너뛰고 다음 실행에서 다시 지운다. */
    private int purgeWithdrawnUsers() {
        int purged = 0;
        long afterId = 0;
        List<Long> userIds;
        do {
            userIds = userAccountService.findWithdrawnBefore(retention, afterId, USER_BATCH_SIZE);
            for (long userId : userIds) {
                practicePurgeService.purgeAllOf(userId);
                if (userAccountService.deleteWithdrawn(userId)) {
                    purged++;
                }
                afterId = userId;
            }
        } while (userIds.size() == USER_BATCH_SIZE);
        return purged;
    }
}
