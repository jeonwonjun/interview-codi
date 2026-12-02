package io.interviewcodi.backend.practice.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import io.interviewcodi.backend.TestcontainersConfiguration;
import io.interviewcodi.backend.auth.TestLogin;
import io.interviewcodi.backend.user.service.UserAccountService;
import jakarta.servlet.http.Cookie;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.session.SessionRepository;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * PDF에서 글만 뽑는 API. 테스트 PDF는 PDFBox로 직접 만든다(기본 글꼴이 한글을 담지 못해 글은 영어로 쓴다).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class ResumePdfTextApiTest {

    private static final String ORIGIN = "http://localhost";
    private static final AtomicLong NEXT_KAKAO_USER_ID = new AtomicLong(12_000_000L);
    private static final String LINE = "Built a seat reservation API with Spring Boot and MySQL.";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserAccountService userAccountService;

    @Autowired
    private SessionRepository<?> sessionRepository;

    @Autowired
    private JdbcClient jdbcClient;

    private long userId;
    private Cookie me;

    @BeforeEach
    void logIn() {
        userId = userAccountService.findOrCreateByKakaoUserId(NEXT_KAKAO_USER_ID.incrementAndGet());
        me = TestLogin.sessionCookie(sessionRepository, userId);
    }

    @Test
    @DisplayName("페이지 순서대로 글을 뽑아 돌려주고 아무것도 저장하지 않는다")
    void extractsTextInPageOrderWithoutSaving() throws Exception {
        byte[] pdf = pdf(List.of(List.of("Project: Library seat booking", LINE),
                List.of("Second page: wrote integration tests for concurrent bookings.")));

        String body = upload(pdf)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        String text = JsonPath.read(body, "$.text");
        assertThat(text).contains("Project: Library seat booking", LINE);
        assertThat(text.indexOf(LINE)).isLessThan(text.indexOf("Second page"));
        assertThat(jdbcClient.sql("select count(*) from resumes where user_id = ?").param(userId)
                .query(Long.class).single()).isZero();
    }

    @Test
    @DisplayName("10쪽을 넘는 PDF는 받지 않는다")
    void rejectsTooManyPages() throws Exception {
        byte[] pdf = pdf(IntStream.rangeClosed(1, 11).mapToObj(page -> List.of(LINE)).toList());

        expectError(upload(pdf), "PDF_TOO_LARGE");
    }

    @Test
    @DisplayName("5MB를 넘는 파일은 열어 보지 않고 받지 않는다")
    void rejectsTooLargeFile() throws Exception {
        expectError(upload(new byte[5 * 1024 * 1024 + 1]), "PDF_TOO_LARGE");
    }

    @Test
    @DisplayName("열람 암호가 걸린 PDF는 받지 않는다")
    void rejectsEncryptedPdf() throws Exception {
        expectError(upload(encryptedPdf()), "PDF_ENCRYPTED");
    }

    @Test
    @DisplayName("PDF가 아니거나 빈 파일이면 받지 않는다")
    void rejectsNonPdf() throws Exception {
        expectError(upload("not a pdf".getBytes()), "INVALID_PDF");
        expectError(upload(new byte[0]), "INVALID_PDF");
    }

    @Test
    @DisplayName("뽑은 글이 50자 미만이면 스캔 이미지로 보고 받지 않는다")
    void rejectsPdfWithoutText() throws Exception {
        expectError(upload(pdf(List.of(List.of("Scanned resume")))), "PDF_NO_TEXT");
        expectError(upload(pdf(List.of(List.of()))), "PDF_NO_TEXT");
    }

    @Test
    @DisplayName("로그인하지 않으면 글을 뽑지 않는다")
    void requiresLogin() throws Exception {
        mockMvc.perform(post("/api/resumes/pdf-text").header("Origin", ORIGIN)
                        .contentType("application/pdf").content(pdf(List.of(List.of(LINE)))))
                .andExpect(status().isUnauthorized());
    }

    private ResultActions upload(byte[] pdf) throws Exception {
        return mockMvc.perform(post("/api/resumes/pdf-text").cookie(me).header("Origin", ORIGIN)
                .contentType("application/pdf").content(pdf));
    }

    private static void expectError(ResultActions result, String code) throws Exception {
        result.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(code));
    }

    /** 페이지마다 주어진 줄을 쓴 PDF. */
    private static byte[] pdf(List<List<String>> pages) throws IOException {
        try (PDDocument document = new PDDocument()) {
            for (List<String> lines : pages) {
                addPage(document, lines);
            }
            return save(document);
        }
    }

    private static byte[] encryptedPdf() throws IOException {
        try (PDDocument document = new PDDocument()) {
            addPage(document, List.of(LINE, LINE));
            StandardProtectionPolicy policy = new StandardProtectionPolicy("owner", "user", new AccessPermission());
            policy.setEncryptionKeyLength(128);
            document.protect(policy);
            return save(document);
        }
    }

    private static void addPage(PDDocument document, List<String> lines) throws IOException {
        PDPage page = new PDPage();
        document.addPage(page);
        try (PDPageContentStream content = new PDPageContentStream(document, page)) {
            content.beginText();
            content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
            content.newLineAtOffset(50, 700);
            for (String line : lines) {
                content.showText(line);
                content.newLineAtOffset(0, -16);
            }
            content.endText();
        }
    }

    private static byte[] save(PDDocument document) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        document.save(out);
        return out.toByteArray();
    }
}
