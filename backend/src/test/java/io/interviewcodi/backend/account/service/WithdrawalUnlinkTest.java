package io.interviewcodi.backend.account.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.interviewcodi.backend.account.client.KakaoUnlinkClient;
import io.interviewcodi.backend.common.error.BusinessException;
import io.interviewcodi.backend.common.error.ErrorCode;
import io.interviewcodi.backend.practice.service.PracticeService;
import io.interviewcodi.backend.user.service.UserAccountService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.web.client.RestClientException;

class WithdrawalUnlinkTest {

    @Test
    @DisplayName("카카오 연결 해제 실패 시 탈퇴를 취소하고 재시도 오류를 돌려준다")
    @SuppressWarnings("unchecked")
    void keepsAccountWhenUnlinkFails() {
        UserAccountService users = mock(UserAccountService.class);
        PracticeService practices = mock(PracticeService.class);
        FindByIndexNameSessionRepository<Session> sessions = mock(FindByIndexNameSessionRepository.class);
        KakaoUnlinkClient kakao = mock(KakaoUnlinkClient.class);
        when(users.lockForWithdrawal(7L)).thenReturn(true);
        when(users.kakaoUserId(7L)).thenReturn(42L);
        org.mockito.Mockito.doThrow(new RestClientException("private provider response"))
                .when(kakao).unlink(42L);
        WithdrawalService service = new WithdrawalService(users, practices, sessions, kakao);

        assertThatThrownBy(() -> service.withdraw(7L))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.KAKAO_UNLINK_FAILED);
                    assertThat(ex.getMessage()).doesNotContain("private provider response");
                });

        verify(users).lockForWithdrawal(7L);
        verify(kakao).unlink(42L);
        verify(practices, never()).deleteAllOf(7L);
        verify(users, never()).markWithdrawn(7L);
    }
}
