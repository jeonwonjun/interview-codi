package io.interviewcodi.backend.practice.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import io.interviewcodi.backend.TestcontainersConfiguration;
import io.interviewcodi.backend.auth.TestLogin;
import io.interviewcodi.backend.practice.domain.CsQuestionCatalog;
import io.interviewcodi.backend.practice.domain.CsTopic;
import io.interviewcodi.backend.practice.domain.ExperienceQuestion;
import io.interviewcodi.backend.user.service.UserAccountService;
import jakarta.servlet.http.Cookie;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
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
 * CS와 일반 경험 연습의 주제 전환을 HTTP API와 로컬 PostgreSQL로 확인한다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class CsPracticeApiTest {

    private static final String ORIGIN = "http://localhost";
    private static final AtomicLong NEXT_KAKAO_USER_ID = new AtomicLong(38_000_000L);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private UserAccountService userAccountService;

    @Autowired
    private SessionRepository<?> sessionRepository;

    private Cookie me;

    @BeforeEach
    void logIn() {
        long userId = userAccountService.findOrCreateByKakaoUserId(NEXT_KAKAO_USER_ID.incrementAndGet());
        me = TestLogin.sessionCookie(sessionRepository, userId);
    }

    @Test
    @DisplayName("CS 연습은 주제를 저장해 상세와 목록에 돌려주고 다른 시작 방식에는 주제가 없다")
    void returnsTopicForCsAndNullForExperience() throws Exception {
        long csPracticeId = create(CsTopic.DATABASE);
        long experiencePracticeId = createExperience();

        mockMvc.perform(get("/api/practices/{id}", csPracticeId).cookie(me))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.startMode").value("CS"))
                .andExpect(jsonPath("$.csTopic").value("DATABASE"))
                .andExpect(jsonPath("$.resume").isEmpty())
                .andExpect(jsonPath("$.questions[0].sourceKind").value("CS_PRESET"));
        mockMvc.perform(get("/api/practices").cookie(me))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(experiencePracticeId))
                .andExpect(jsonPath("$.items[0].csTopic").isEmpty())
                .andExpect(jsonPath("$.items[1].id").value(csPracticeId))
                .andExpect(jsonPath("$.items[1].csTopic").value("DATABASE"));
    }

    @Test
    @DisplayName("주제마다 기본 질문을 중복 없이 내고 여덟 번째 질문에서 추가 넘기기를 거절한다")
    void skipsCsQuestionsWithoutDuplicatesUntilExhausted() throws Exception {
        for (CsTopic topic : CsTopic.values()) {
            List<CsQuestionCatalog.Question> candidates = CsQuestionCatalog.forTopic(topic);
            String topicPrefix = "cs." + topic.name().toLowerCase(Locale.ROOT).replace('_', '-') + ".";
            assertThat(candidates).hasSizeGreaterThanOrEqualTo(8);
            assertThat(candidates.stream().map(CsQuestionCatalog.Question::key).toList()).doesNotHaveDuplicates()
                    .allMatch(key -> key.startsWith(topicPrefix) && key.length() <= 50);
            long practiceId = create(topic);
            long current = currentQuestionId(practiceId);
            List<String> presetKeys = new ArrayList<>();
            presetKeys.add(presetKey(current));
            while (presetKeys.size() < candidates.size()) {
                String response = mockMvc.perform(write(post("/api/questions/{id}/skip", current)))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.sourceKind").value("CS_PRESET"))
                        .andReturn().getResponse().getContentAsString();
                current = ((Number) JsonPath.read(response, "$.id")).longValue();
                presetKeys.add(presetKey(current));
            }

            mockMvc.perform(get("/api/practices/{id}", practiceId).cookie(me))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.canProceed").value(true))
                    .andExpect(jsonPath("$.hasNextTopic").value(false));
            mockMvc.perform(write(post("/api/questions/{id}/skip", current)))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("NO_MORE_QUESTIONS"));
            assertThat(presetKeys).containsExactlyInAnyOrderElementsOf(
                    candidates.stream().map(CsQuestionCatalog.Question::key).toList());
        }
    }

    @Test
    @DisplayName("답한 질문에서 다음 주제로 옮겨도 답변이 남고 넘긴 질문으로 표시되지 않는다")
    void keepsAnsweredQuestionWhenChangingTopic() throws Exception {
        long practiceId = create(CsTopic.OS);
        long first = currentQuestionId(practiceId);
        mockMvc.perform(write(post("/api/questions/{id}/answers", first))
                        .content("""
                                {"clientRequestId":"%s","content":"첫 답변입니다."}
                                """.formatted(UUID.randomUUID())))
                .andExpect(status().isCreated());

        mockMvc.perform(write(post("/api/questions/{id}/skip", first)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.sourceKind").value("CS_PRESET"));

        mockMvc.perform(get("/api/practices/{id}", practiceId).cookie(me))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasNextTopic").value(true))
                .andExpect(jsonPath("$.questions[0].skipped").value(false))
                .andExpect(jsonPath("$.questions[0].attempts[0].currentRevision.content").value("첫 답변입니다."))
                .andExpect(jsonPath("$.questions[1].current").value(true));
        mockMvc.perform(write(post("/api/practices/{id}/complete", practiceId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasNextTopic").value(false));
    }

    @Test
    @DisplayName("일반 경험 기본 질문을 소진하면 현재 질문은 유지하되 다음 주제가 없다고 알린다")
    void exhaustsExperienceQuestions() throws Exception {
        long practiceId = createExperience();
        for (int i = 1; i < ExperienceQuestion.values().length; i++) {
            mockMvc.perform(write(post("/api/questions/{id}/skip", currentQuestionId(practiceId))))
                    .andExpect(status().isCreated());
        }

        mockMvc.perform(get("/api/practices/{id}", practiceId).cookie(me))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.canProceed").value(true))
                .andExpect(jsonPath("$.hasNextTopic").value(false))
                .andExpect(jsonPath("$.questions[-1].current").value(true));
        mockMvc.perform(write(post("/api/questions/{id}/skip", currentQuestionId(practiceId))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NO_MORE_QUESTIONS"));
    }

    @Test
    @DisplayName("CS 주제가 없거나 지원하지 않으면 시작하지 않는다")
    void rejectsMissingOrUnsupportedTopic() throws Exception {
        for (String request : List.of(
                "{\"startMode\":\"CS\"}",
                "{\"startMode\":\"CS\",\"csTopic\":\"UNKNOWN\"}",
                "{\"startMode\":\"CS\",\"csTopic\":\"DATABASE\",\"resumeId\":1}")) {
            mockMvc.perform(write(post("/api/practices")).content(request))
                    .andExpect(status().isBadRequest());
        }
    }

    private long create(CsTopic topic) throws Exception {
        String response = mockMvc.perform(write(post("/api/practices"))
                        .content("{\"startMode\":\"CS\",\"csTopic\":\"" + topic.name() + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.csTopic").value(topic.name()))
                .andExpect(jsonPath("$.hasNextTopic").value(true))
                .andExpect(jsonPath("$.questions.length()").value(1))
                .andExpect(jsonPath("$.questions[0].current").value(true))
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(response, "$.id")).longValue();
    }

    private long createExperience() throws Exception {
        String response = mockMvc.perform(write(post("/api/practices")).content("{\"startMode\":\"EXPERIENCE\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.csTopic").isEmpty())
                .andExpect(jsonPath("$.hasNextTopic").value(true))
                .andExpect(jsonPath("$.questions[0].sourceKind").value("EXPERIENCE_PRESET"))
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(response, "$.id")).longValue();
    }

    private long currentQuestionId(long practiceId) {
        return jdbcClient.sql("select id from questions where practice_id = :id order by order_no desc limit 1")
                .param("id", practiceId).query(Long.class).single();
    }

    private String presetKey(long questionId) {
        return jdbcClient.sql("select preset_key from questions where id = :id")
                .param("id", questionId).query(String.class).single();
    }

    private MockHttpServletRequestBuilder write(MockHttpServletRequestBuilder builder) {
        return builder.cookie(me).header("Origin", ORIGIN).contentType(MediaType.APPLICATION_JSON);
    }
}
