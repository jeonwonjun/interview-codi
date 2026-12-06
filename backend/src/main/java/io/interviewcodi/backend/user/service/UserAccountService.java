package io.interviewcodi.backend.user.service;

import io.interviewcodi.backend.common.error.BusinessException;
import io.interviewcodi.backend.common.error.ErrorCode;
import io.interviewcodi.backend.user.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 카카오 회원번호로 서비스 내부 사용자를 찾거나 처음이면 생성한다. 탈퇴한 사용자를 표시한다.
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
     * 사용자별 개수 상한을 세는 동안 같은 사용자의 다른 저장을 기다리게 한다. 호출한 트랜잭션이 끝날 때 풀린다.
     * 개수를 센 뒤 저장하기 사이에 다른 저장이 끼면 상한을 넘을 수 있어서다. 잠금이 바로 풀리지 않도록
     * 저장과 같은 트랜잭션 안에서만 부른다.
     *
     * @throws BusinessException 그 사이 탈퇴한 사용자면 {@code LOGIN_REQUIRED}
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockForLimitCheck(long userId) {
        if (!userRepository.lockForUpdate(userId)) {
            throw new BusinessException(ErrorCode.LOGIN_REQUIRED);
        }
    }

    /**
     * 탈퇴하는 동안 같은 사용자의 상한 확인(이력서 저장 등)과 다른 탈퇴 요청을 기다리게 한다.
     *
     * @return 이미 탈퇴했으면 {@code false}
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean lockForWithdrawal(long userId) {
        return userRepository.lockForUpdate(userId);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void markWithdrawn(long userId) {
        userRepository.softDelete(userId);
    }
}
