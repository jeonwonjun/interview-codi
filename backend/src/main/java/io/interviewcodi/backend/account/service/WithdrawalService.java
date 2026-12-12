package io.interviewcodi.backend.account.service;

import io.interviewcodi.backend.account.client.KakaoUnlinkClient;
import io.interviewcodi.backend.common.error.BusinessException;
import io.interviewcodi.backend.common.error.ErrorCode;
import io.interviewcodi.backend.practice.service.PracticeService;
import io.interviewcodi.backend.user.service.UserAccountService;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClientException;

/**
 * 탈퇴. 사용자의 연습·이력서와 그에 딸린 질문·답변·녹음·피드백을 모두 논리 삭제하고, 모든 기기의 로그인을 끝낸다.
 * 지운 자료는 보관 기간이 지나면 파기한다(결정 기록 0011).
 * <p>
 * 연습·이력서 도메인과 사용자 도메인을 함께 다루므로 어느 쪽에도 두지 않는다(두 도메인이 서로 의존하지 않게).
 */
@Service
public class WithdrawalService {

    private final UserAccountService userAccountService;
    private final PracticeService practiceService;
    private final FindByIndexNameSessionRepository<? extends Session> sessionRepository;
    private final KakaoUnlinkClient kakaoUnlinkClient;

    WithdrawalService(UserAccountService userAccountService, PracticeService practiceService,
                      FindByIndexNameSessionRepository<? extends Session> sessionRepository,
                      KakaoUnlinkClient kakaoUnlinkClient) {
        this.userAccountService = userAccountService;
        this.practiceService = practiceService;
        this.sessionRepository = sessionRepository;
        this.kakaoUnlinkClient = kakaoUnlinkClient;
    }

    /**
     * 사용자 행을 먼저 잠가 같은 사용자의 연습 생성, 이력서 저장과 다른 탈퇴 요청을 기다리게 한다. 이미 탈퇴했으면 아무것도
     * 하지 않는다. 세션 삭제도 같은 트랜잭션이라, 중간에 실패하면 로그인 상태도 그대로 남는다.
     */
    @Transactional
    public void withdraw(long userId) {
        if (!userAccountService.lockForWithdrawal(userId)) {
            return;
        }
        try {
            kakaoUnlinkClient.unlink(userAccountService.kakaoUserId(userId));
        } catch (RestClientException ex) {
            throw new BusinessException(ErrorCode.KAKAO_UNLINK_FAILED);
        }
        practiceService.deleteAllOf(userId);
        userAccountService.markWithdrawn(userId);
        sessionRepository.findByPrincipalName(String.valueOf(userId)).keySet()
                .forEach(sessionRepository::deleteById);
    }
}
