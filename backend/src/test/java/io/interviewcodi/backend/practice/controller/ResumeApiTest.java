package io.interviewcodi.backend.practice.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import io.interviewcodi.backend.TestcontainersConfiguration;
import io.interviewcodi.backend.auth.TestLogin;
import io.interviewcodi.backend.user.service.UserAccountService;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;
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
 * 이력서 저장·목록·조회·삭제를 HTTP API로 확인한다. 분석 요청은 이 단계에서 PENDING으로 쌓이기만 한다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class ResumeApiTest {

    /** MockMvc 요청의 주소(http://localhost). 상태를 바꾸는 요청은 Origin 검사를 통과해야 한다. */
    private static final String ORIGIN = "http://localhost";

    private static final AtomicLong NEXT_KAKAO_USER_ID = new AtomicLong(9_000_000L);

    private static final String CONTENT = """
            주문 서비스 백엔드 개발 (2023.03 ~ 2024.02)
            - 주문 조회 API 응답 시간을 1200ms에서 300ms로 줄였습니다.
            """;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserAccountService userAccountService;

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private SessionRepository<?> sessionRepository;

    private Cookie me;
    private Cookie other;

    @BeforeEach
    void logIn() {
        me = TestLogin.sessionCookie(sessionRepository,
                userAccountService.findOrCreateByKakaoUserId(NEXT_KAKAO_USER_ID.incrementAndGet()));
        other = TestLogin.sessionCookie(sessionRepository,
                userAccountService.findOrCreateByKakaoUserId(NEXT_KAKAO_USER_ID.incrementAndGet()));
    }

    @Test
    @DisplayName("이력서를 저장하면 분석 요청이 함께 쌓이고 경험은 아직 없다")
    void createsResumeWithPendingAnalysis() throws Exception {
        String body = mockMvc.perform(create(UUID.randomUUID(), "백엔드 이력서", CONTENT, me))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", org.hamcrest.Matchers.startsWith("/api/resumes/")))
                .andExpect(jsonPath("$.title").value("백엔드 이력서"))
                .andExpect(jsonPath("$.content").value(CONTENT.strip()))
                .andExpect(jsonPath("$.analysis.status").value("PENDING"))
                .andExpect(jsonPath("$.experiences.length()").value(0))
                .andReturn().getResponse().getContentAsString();

        long resumeId = ((Number) JsonPath.read(body, "$.id")).longValue();
        assertThat(analysisStatuses(resumeId)).containsExactly("PENDING");
    }

    @Test
    @DisplayName("같은 저장을 다시 보내면 새로 만들지 않고 처음 결과를 돌려준다")
    void returnsFirstResultForSameClientRequest() throws Exception {
        UUID clientRequestId = UUID.randomUUID();
        long resumeId = createResume(clientRequestId, me);

        mockMvc.perform(create(clientRequestId, "백엔드 이력서", CONTENT, me))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(resumeId));

        assertThat(countActiveResumes(me)).isEqualTo(1);
        assertThat(analysisStatuses(resumeId)).hasSize(1);
    }

    @Test
    @DisplayName("같은 저장이 동시에 들어와도 이력서는 하나만 만든다")
    void createsOnceForConcurrentSameClientRequest() throws Exception {
        UUID clientRequestId = UUID.randomUUID();

        List<Integer> statuses = sendConcurrently(8, () -> create(clientRequestId, "백엔드 이력서", CONTENT, me));

        assertThat(statuses).containsOnlyOnce(201).containsOnly(201, 200);
        assertThat(countActiveResumes(me)).isEqualTo(1);
    }

    @Test
    @DisplayName("목록은 내 이력서만 최신순으로 분석 상태와 함께 보여 준다")
    void listsOwnResumesNewestFirst() throws Exception {
        long first = createResume(UUID.randomUUID(), me);
        long second = createResume(UUID.randomUUID(), me);
        createResume(UUID.randomUUID(), other);

        mockMvc.perform(get("/api/resumes").cookie(me))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].id").value(second))
                .andExpect(jsonPath("$.items[1].id").value(first))
                .andExpect(jsonPath("$.items[0].analysisStatus").value("PENDING"))
                .andExpect(jsonPath("$.items[0].experienceCount").value(0))
                .andExpect(jsonPath("$.items[0].content").doesNotExist());
    }

    @Test
    @DisplayName("다른 사용자의 이력서는 조회도 삭제도 404다")
    void hidesOtherUsersResume() throws Exception {
        long resumeId = createResume(UUID.randomUUID(), me);

        mockMvc.perform(get("/api/resumes/" + resumeId).cookie(other))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESUME_NOT_FOUND"));
        mockMvc.perform(write(delete("/api/resumes/" + resumeId), other))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/resumes/" + resumeId).cookie(me)).andExpect(status().isOk());
    }

    @Test
    @DisplayName("지운 이력서는 조회·목록에서 빠지고, 대기 중인 분석 요청은 버린다")
    void deletesResumeAndDiscardsPendingAnalysis() throws Exception {
        UUID clientRequestId = UUID.randomUUID();
        long resumeId = createResume(clientRequestId, me);

        mockMvc.perform(write(delete("/api/resumes/" + resumeId), me)).andExpect(status().isNoContent());

        mockMvc.perform(get("/api/resumes/" + resumeId).cookie(me)).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/resumes").cookie(me)).andExpect(jsonPath("$.items.length()").value(0));
        mockMvc.perform(write(delete("/api/resumes/" + resumeId), me)).andExpect(status().isNotFound());
        assertThat(jdbcClient.sql("""
                        select status || ':' || discard_reason from ai_requests where resume_id = :resumeId
                        """)
                .param("resumeId", resumeId)
                .query(String.class)
                .list()).containsExactly("DISCARDED:RESUME_DELETED");
        // 지운 뒤 같은 저장을 다시 보내도 되살리지 않는다.
        mockMvc.perform(create(clientRequestId, "백엔드 이력서", CONTENT, me)).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("이력서는 20개까지 저장하고, 지우면 다시 저장할 수 있다")
    void limitsActiveResumesToTwenty() throws Exception {
        List<Long> ids = IntStream.range(0, 20).mapToObj(i -> createResumeUnchecked(me)).toList();

        mockMvc.perform(create(UUID.randomUUID(), "21번째", CONTENT, me))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RESUME_LIMIT_EXCEEDED"));

        mockMvc.perform(write(delete("/api/resumes/" + ids.getFirst()), me)).andExpect(status().isNoContent());
        mockMvc.perform(create(UUID.randomUUID(), "21번째", CONTENT, me)).andExpect(status().isCreated());
        assertThat(countActiveResumes(me)).isEqualTo(20);
    }

    @Test
    @DisplayName("상한 직전에 저장이 동시에 몰려도 20개를 넘지 않는다")
    void keepsLimitUnderConcurrentCreates() throws Exception {
        IntStream.range(0, 18).forEach(i -> createResumeUnchecked(me));

        List<Integer> statuses = sendConcurrently(6, () -> create(UUID.randomUUID(), "동시 저장", CONTENT, me));

        assertThat(statuses).filteredOn(status -> status == 201).hasSize(2);
        assertThat(statuses).filteredOn(status -> status == 409).hasSize(4);
        assertThat(countActiveResumes(me)).isEqualTo(20);
    }

    @Test
    @DisplayName("빈 이름, 빈 본문, 1만 자를 넘는 본문, 저장 ID 없는 요청은 저장하지 않는다")
    void rejectsInvalidInput() throws Exception {
        mockMvc.perform(create(UUID.randomUUID(), " ", CONTENT, me))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_RESUME_TITLE"));
        mockMvc.perform(create(UUID.randomUUID(), "이름", " \n\t ", me))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_RESUME_CONTENT"));
        mockMvc.perform(create(UUID.randomUUID(), "이름", "가".repeat(10_001), me))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_RESUME_CONTENT"));
        mockMvc.perform(write(post("/api/resumes"), me).content("{\"title\":\"이름\",\"content\":\"본문\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));

        assertThat(countActiveResumes(me)).isZero();
    }

    @Test
    @DisplayName("1만 자 본문은 앞뒤 공백을 떼고 저장한다")
    void acceptsContentAtLimitAfterStrip() throws Exception {
        String content = "가".repeat(10_000);

        mockMvc.perform(create(UUID.randomUUID(), "이름", "\n  " + content + "  \n", me))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.content").value(content));
    }

    @Test
    @DisplayName("로그인하지 않으면 이력서를 볼 수 없다")
    void requiresLogin() throws Exception {
        mockMvc.perform(get("/api/resumes"))
                .andExpect(status().isUnauthorized());
    }

    private long createResume(UUID clientRequestId, Cookie login) throws Exception {
        String body = mockMvc.perform(create(clientRequestId, "백엔드 이력서", CONTENT, login))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(body, "$.id")).longValue();
    }

    private long createResumeUnchecked(Cookie login) {
        try {
            return createResume(UUID.randomUUID(), login);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private List<Integer> sendConcurrently(int requests, Callable<MockHttpServletRequestBuilder> request) {
        CountDownLatch start = new CountDownLatch(1);
        Callable<Integer> send = () -> {
            MockHttpServletRequestBuilder builder = request.call();
            start.await();
            return mockMvc.perform(builder).andReturn().getResponse().getStatus();
        };
        try (ExecutorService executor = Executors.newFixedThreadPool(requests)) {
            List<Future<Integer>> futures = IntStream.range(0, requests).mapToObj(i -> executor.submit(send)).toList();
            start.countDown();
            return futures.stream().map(ResumeApiTest::await).toList();
        }
    }

    private int countActiveResumes(Cookie login) throws Exception {
        String body = mockMvc.perform(get("/api/resumes").cookie(login)).andReturn().getResponse()
                .getContentAsString();
        return JsonPath.read(body, "$.items.length()");
    }

    private List<String> analysisStatuses(long resumeId) {
        return jdbcClient.sql("select status from ai_requests where resume_id = :resumeId and kind = 'RESUME_ANALYSIS'")
                .param("resumeId", resumeId)
                .query(String.class)
                .list();
    }

    private static MockHttpServletRequestBuilder create(UUID clientRequestId, String title, String content,
                                                        Cookie login) {
        return write(post("/api/resumes"), login).content("{\"clientRequestId\":\"" + clientRequestId
                + "\",\"title\":" + json(title) + ",\"content\":" + json(content) + "}");
    }

    private static MockHttpServletRequestBuilder write(MockHttpServletRequestBuilder builder, Cookie login) {
        return builder.cookie(login).header("Origin", ORIGIN).contentType(MediaType.APPLICATION_JSON);
    }

    private static String json(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\t", "\\t")
                + "\"";
    }

    private static Integer await(Future<Integer> future) {
        try {
            return future.get();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }
}
