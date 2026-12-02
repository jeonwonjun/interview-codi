package io.interviewcodi.backend.practice.controller;

import io.interviewcodi.backend.auth.domain.LoginUser;
import io.interviewcodi.backend.practice.dto.CreateResumeRequest;
import io.interviewcodi.backend.practice.dto.ResumeListResponse;
import io.interviewcodi.backend.practice.dto.ResumeResponse;
import io.interviewcodi.backend.practice.service.ResumeService;
import io.interviewcodi.backend.practice.service.ResumeService.CreateResult;
import java.net.URI;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/resumes")
class ResumeController {

    private final ResumeService resumeService;

    ResumeController(ResumeService resumeService) {
        this.resumeService = resumeService;
    }

    /** 새로 저장하면 201, 같은 {@code clientRequestId}를 다시 보낸 경우 처음 결과와 200. */
    @PostMapping
    ResponseEntity<ResumeResponse> create(LoginUser loginUser, @RequestBody CreateResumeRequest request) {
        CreateResult result = resumeService.create(loginUser.userId(), request);
        if (!result.created()) {
            return ResponseEntity.ok(result.resume());
        }
        return ResponseEntity.created(URI.create("/api/resumes/" + result.resume().id())).body(result.resume());
    }

    @GetMapping
    ResponseEntity<ResumeListResponse> list(LoginUser loginUser) {
        return ResponseEntity.ok(resumeService.list(loginUser.userId()));
    }

    @GetMapping("/{resumeId}")
    ResponseEntity<ResumeResponse> get(LoginUser loginUser, @PathVariable long resumeId) {
        return ResponseEntity.ok(resumeService.get(loginUser.userId(), resumeId));
    }

    /** 실패한 분석을 다시 요청한다. 새로 만들면 201, 처리 중이거나 이미 성공했으면 200. */
    @PostMapping("/{resumeId}/analysis-requests")
    ResponseEntity<ResumeResponse> requestAnalysis(LoginUser loginUser, @PathVariable long resumeId) {
        CreateResult result = resumeService.requestAnalysis(loginUser.userId(), resumeId);
        if (!result.created()) {
            return ResponseEntity.ok(result.resume());
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(result.resume());
    }

    @DeleteMapping("/{resumeId}")
    ResponseEntity<Void> delete(LoginUser loginUser, @PathVariable long resumeId) {
        resumeService.delete(loginUser.userId(), resumeId);
        return ResponseEntity.noContent().build();
    }
}
