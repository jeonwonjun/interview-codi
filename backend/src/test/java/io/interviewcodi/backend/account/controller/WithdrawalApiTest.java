package io.interviewcodi.backend.account.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import io.interviewcodi.backend.TestcontainersConfiguration;
import io.interviewcodi.backend.auth.TestLogin;
import io.interviewcodi.backend.user.service.UserAccountService;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.session.SessionRepository;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * 탈퇴를 HTTP API로 확인한다. 지운 자료의 파기는 다루지 않는다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class WithdrawalApiTest {

    /** MockMvc 요청의 주소(http://localhost). 상태를 바꾸는 요청은 Origin 검사를 통과해야 한다. */
    private static final String ORIGIN = "http://localhost";

    private static final AtomicLong NEXT_KAKAO_USER_ID = new AtomicLong(13_000_000L);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserAccountService userAccountService;

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private SessionRepository<?> sessionRepository;

    private long kakaoUserId;
    private long myUserId;
    private Cookie me;
    private Cookie other;

    @BeforeEach
    void logIn() {
        kakaoUserId = NEXT_KAKAO_USER_ID.incrementAndGet();
        myUserId = userAccountService.findOrCreateByKakaoUserId(kakaoUserId);
        me = TestLogin.sessionCookie(sessionRepository, myUserId);
        other = TestLogin.sessionCookie(sessionRepository,
                userAccountService.findOrCreateByKakaoUserId(NEXT_KAKAO_USER_ID.incrementAndGet()));
    }

    @Test
    @DisplayName("탈퇴하면 연습과 이력서를 모두 지우고 아직 꺼내지 않은 AI 요청은 버린다")
    void withdrawalDeletesPracticesAndResumes() throws Exception {
        long practiceId = createPractice(me);
        mockMvc.perform(submitAnswer(currentQuestionId(practiceId), me)).andExpect(status().isCreated());
        long resumeId = createResume(me);

        mockMvc.perform(write(delete("/api/me"), me)).andExpect(status().isNoContent());

        assertThat(isDeleted("users", myUserId)).isTrue();
        assertThat(isDeleted("practices", practiceId)).isTrue();
        assertThat(isDeleted("resumes", resumeId)).isTrue();
        assertThat(jdbcClient.sql("""
                        select status || ':' || coalesce(discard_reason, '') from ai_requests
                        where practice_id = :practiceId or resume_id = :resumeId
                        """)
                .param("practiceId", practiceId)
                .param("resumeId", resumeId)
                .query(String.class)
                .list()).hasSize(2).containsOnly("DISCARDED:USER_WITHDRAWN");
    }

    @Test
    @DisplayName("탈퇴하면 다른 기기의 로그인도 끝난다")
    void withdrawalEndsEverySession() throws Exception {
        Cookie myOtherDevice = TestLogin.sessionCookie(sessionRepository, myUserId);

        mockMvc.perform(write(delete("/api/me"), me)).andExpect(status().isNoContent());

        mockMvc.perform(get("/api/me").cookie(me)).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/me").cookie(myOtherDevice)).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/me").cookie(other)).andExpect(status().isOk());
    }

    @Test
    @DisplayName("다른 사용자의 연습과 이력서는 그대로 남는다")
    void withdrawalKeepsOtherUsersData() throws Exception {
        long othersPracticeId = createPractice(other);
        long othersResumeId = createResume(other);

        mockMvc.perform(write(delete("/api/me"), me)).andExpect(status().isNoContent());

        assertThat(isDeleted("practices", othersPracticeId)).isFalse();
        assertThat(isDeleted("resumes", othersResumeId)).isFalse();
        mockMvc.perform(get("/api/practices/{id}", othersPracticeId).cookie(other)).andExpect(status().isOk());
    }

    @Test
    @DisplayName("탈퇴한 카카오 계정으로 다시 가입하면 이전 기록이 보이지 않는다")
    void rejoinedUserStartsEmpty() throws Exception {
        createPractice(me);
        mockMvc.perform(write(delete("/api/me"), me)).andExpect(status().isNoContent());

        long rejoinedUserId = userAccountService.findOrCreateByKakaoUserId(kakaoUserId);
        Cookie rejoined = TestLogin.sessionCookie(sessionRepository, rejoinedUserId);

        assertThat(rejoinedUserId).isNotEqualTo(myUserId);
        String body = mockMvc.perform(get("/api/practices").cookie(rejoined))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<Object>>read(body, "$.items")).isEmpty();
    }

    @Test
    @DisplayName("다른 사이트에서 보낸 탈퇴 요청은 거부한다")
    void rejectsCrossSiteWithdrawal() throws Exception {
        mockMvc.perform(delete("/api/me").cookie(me).header("Origin", "https://evil.example"))
                .andExpect(status().isForbidden());

        assertThat(isDeleted("users", myUserId)).isFalse();
    }

    private long createPractice(Cookie login) throws Exception {
        String body = mockMvc.perform(write(post("/api/practices"), login).content("{\"startMode\":\"EXPERIENCE\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(body, "$.id")).longValue();
    }

    private long createResume(Cookie login) throws Exception {
        String body = mockMvc.perform(write(post("/api/resumes"), login).content("{\"clientRequestId\":\""
                        + UUID.randomUUID() + "\",\"title\":\"백엔드 이력서\",\"content\":\"주문 서비스 백엔드 개발\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(body, "$.id")).longValue();
    }

    private MockHttpServletRequestBuilder submitAnswer(long questionId, Cookie login) {
        return write(post("/api/questions/{id}/answers", questionId), login)
                .content("{\"clientRequestId\":\"" + UUID.randomUUID() + "\",\"content\":\"주문 조회를 캐시로 줄였어요.\"}");
    }

    private long currentQuestionId(long practiceId) {
        return jdbcClient.sql("select id from questions where practice_id = :id order by order_no desc limit 1")
                .param("id", practiceId).query(Long.class).single();
    }

    private boolean isDeleted(String table, long id) {
        return jdbcClient.sql("select deleted_at is not null from " + table + " where id = :id")
                .param("id", id).query(Boolean.class).single();
    }

    private static MockHttpServletRequestBuilder write(MockHttpServletRequestBuilder builder, Cookie login) {
        return builder.cookie(login).header("Origin", ORIGIN).contentType(MediaType.APPLICATION_JSON);
    }
}
