package io.interviewcodi.backend.user.service;

import io.interviewcodi.backend.common.error.BusinessException;
import io.interviewcodi.backend.common.error.ErrorCode;
import io.interviewcodi.backend.user.repository.UserRepository;
import java.time.Duration;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 카카오 회원번호로 서비스 내부 사용자를 찾거나 처음이면 생성한다. 탈퇴한 사용자를 표시하고, 보관 기간이 지나면 행을 지운다.
 */
@Service
public class UserAccountService {

    private final UserRepository userRepository;

    UserAccountService(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    /**
     * 같은 카카오 회원번호의 첫 로그인이 동시에 들어와도 내부 사용자는 하나만 생성된다. 탈퇴한 뒤 다시 로그인하면 새 사용자를
     * 만든다(이전 기록은 이어지지 않는다).
     * <p>
     * 먼저 {@code on conflict do nothing}으로 삽입을 시도하고, 이미 있으면 조회한다. 애플리케이션에서 "조회 후 없으면
     * 삽입"하는 방식과 달리 두 요청 사이의 틈에 중복 행이 생기지 않는다. 충돌한 행이 조회 전에 탈퇴했다면 한 번 더 삽입한다.
     *
     * @return 내부 사용자 ID
     */
    public long findOrCreateByKakaoUserId(long kakaoUserId) {
        return userRepository.insertIfAbsent(kakaoUserId)
                .or(() -> userRepository.findActiveIdByKakaoUserId(kakaoUserId))
                .or(() -> userRepository.insertIfAbsent(kakaoUserId))
                .orElseThrow(() -> new IllegalStateException("User conflicted but not found: " + kakaoUserId));
    }

    /**
     * 연습 생성·이력서 저장을 탈퇴와 한 줄로 세운다. 사용자 행을 먼저 잠그고 저장이 끝날 때까지 유지한다.
     * 같은 사용자의 이력서 개수 상한 확인과 저장 사이에도 다른 저장이 끼지 못한다.
     *
     * @throws BusinessException 그 사이 탈퇴한 사용자면 {@code LOGIN_REQUIRED}
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockActiveUser(long userId) {
        if (!userRepository.lockForUpdate(userId)) {
            throw new BusinessException(ErrorCode.LOGIN_REQUIRED);
        }
    }

    /**
     * 탈퇴하는 동안 같은 사용자의 연습 생성·이력서 저장과 다른 탈퇴 요청을 기다리게 한다.
     *
     * @return 이미 탈퇴했으면 {@code false}
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean lockForWithdrawal(long userId) {
        return userRepository.lockForUpdate(userId);
    }

    /** 탈퇴 트랜잭션에서 사용자 행을 잠근 뒤 호출한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public long kakaoUserId(long userId) {
        return userRepository.findKakaoUserId(userId)
                .orElseThrow(() -> new IllegalStateException("Locked user disappeared: " + userId));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void markWithdrawn(long userId) {
        userRepository.softDelete(userId);
    }

    public List<Long> findWithdrawnBefore(Duration retention, long afterId, int limit) {
        return userRepository.findWithdrawnBefore(retention, afterId, limit);
    }

    /**
     * 탈퇴한 사용자 행을 파기한다. 이 사용자의 연습·이력서를 먼저 파기해야 한다.
     *
     * @return 연습·이력서가 남아 지우지 못했으면 {@code false}
     */
    @Transactional
    public boolean deleteWithdrawn(long userId) {
        return userRepository.deleteWithdrawn(userId);
    }
}
