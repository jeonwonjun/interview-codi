package io.interviewcodi.backend.account.worker;

import io.interviewcodi.backend.account.service.DataPurgeService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 하루 한 번 보관 기간이 지난 자료를 파기한다. 서버가 그 시각에 꺼져 있었으면 다음 날 함께 지운다.
 * 여러 서버가 함께 돌아도 대상을 {@code skip locked}로 잠가 고르므로 같은 행을 두 번 지우지 않는다.
 * <p>
 * 테스트에서는 {@code account.purge.enabled=false}로 끄고 {@link DataPurgeService}를 직접 부른다.
 */
@Component
@ConditionalOnProperty(name = "account.purge.enabled", havingValue = "true", matchIfMissing = true)
class DataPurgeJob {

    private static final Logger log = LoggerFactory.getLogger(DataPurgeJob.class);

    private final DataPurgeService dataPurgeService;

    DataPurgeJob(DataPurgeService dataPurgeService) {
        this.dataPurgeService = dataPurgeService;
    }

    @Scheduled(cron = "${account.purge.cron}", zone = "Asia/Seoul")
    void run() {
        try {
            dataPurgeService.purgeExpired();
        } catch (RuntimeException ex) {
            log.error("Data purge failed ({}), retrying at the next run", ex.getClass().getSimpleName());
        }
    }
}
