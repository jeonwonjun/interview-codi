package io.interviewcodi.backend.account.controller;

import io.interviewcodi.backend.account.service.WithdrawalService;
import io.interviewcodi.backend.auth.domain.LoginUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 탈퇴. 다른 사이트가 탈퇴시키지 못하도록 OriginCheckFilter가 같은 출처의 요청만 통과시킨다.
 */
@RestController
class WithdrawalController {

    private final WithdrawalService withdrawalService;

    WithdrawalController(WithdrawalService withdrawalService) {
        this.withdrawalService = withdrawalService;
    }

    @DeleteMapping("/api/me")
    ResponseEntity<Void> withdraw(LoginUser loginUser, HttpServletRequest request) {
        withdrawalService.withdraw(loginUser.userId());
        // 서비스가 DB의 세션 행을 지웠지만, 요청 중인 세션 객체가 응답 때 다시 저장되지 않도록 무효화한다.
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        return ResponseEntity.noContent().build();
    }
}
