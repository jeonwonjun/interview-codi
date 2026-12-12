package io.interviewcodi.backend.account.client;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withBadRequest;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.net.URI;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

class KakaoUnlinkClientTest {

    private static final String UNLINK_URI = "https://mock.kakao.test/v1/user/unlink";
    private static final long KAKAO_USER_ID = 4_200_000_001L;

    private MockRestServiceServer kakao;
    private KakaoUnlinkClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        kakao = MockRestServiceServer.bindTo(builder).build();
        client = new KakaoUnlinkClient(builder, "test-admin-key", URI.create(UNLINK_URI));
    }

    @Test
    @DisplayName("어드민 키와 회원번호를 폼으로 보내 연결을 해제한다")
    void unlinksWithAdminKeyAndUserId() {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("target_id_type", "user_id");
        form.add("target_id", String.valueOf(KAKAO_USER_ID));
        kakao.expect(requestTo(UNLINK_URI))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "KakaoAK test-admin-key"))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.content()
                        .contentType("application/x-www-form-urlencoded;charset=UTF-8"))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.content().formData(form))
                .andRespond(withSuccess("{\"id\":4200000001}", MediaType.APPLICATION_JSON));

        client.unlink(KAKAO_USER_ID);

        kakao.verify();
    }

    @Test
    @DisplayName("카카오가 연결 해제를 거절하면 실패로 처리한다")
    void rejectsKakaoError() {
        kakao.expect(requestTo(UNLINK_URI))
                .andRespond(withBadRequest().contentType(MediaType.APPLICATION_JSON)
                        .body("{\"msg\":\"invalid target\",\"code\":-2}"));

        assertThatThrownBy(() -> client.unlink(KAKAO_USER_ID)).isInstanceOf(RestClientException.class);
    }

    @Test
    @DisplayName("카카오에서 이미 연결 해제된 회원번호는 성공으로 처리한다")
    void acceptsAlreadyUnlinkedUser() {
        kakao.expect(requestTo(UNLINK_URI))
                .andRespond(withBadRequest().contentType(MediaType.APPLICATION_JSON)
                        .body("{\"msg\":\"Not exist user id\",\"code\":-101}"));

        client.unlink(KAKAO_USER_ID);

        kakao.verify();
    }

    @Test
    @DisplayName("다른 오류의 세부 정보에 -101이 있어도 탈퇴를 계속하지 않는다")
    void rejectsNestedUnlinkedCode() {
        kakao.expect(requestTo(UNLINK_URI))
                .andRespond(withBadRequest().contentType(MediaType.APPLICATION_JSON)
                        .body("""
                                {"code":-2,"detail":{"code":-101}}
                                """));

        assertThatThrownBy(() -> client.unlink(KAKAO_USER_ID)).isInstanceOf(RestClientException.class);
    }

    @Test
    @DisplayName("응답 회원번호가 요청 대상과 다르면 실패로 처리한다")
    void rejectsUnexpectedResponseId() {
        kakao.expect(requestTo(UNLINK_URI))
                .andRespond(withSuccess("{\"id\":123}", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.unlink(KAKAO_USER_ID))
                .isInstanceOf(RestClientException.class);
    }

    @Test
    @DisplayName("어드민 키가 없으면 외부 연결 해제를 호출하지 않는다")
    void skipsWhenAdminKeyIsMissing() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer noRequest = MockRestServiceServer.bindTo(builder).build();
        KakaoUnlinkClient withoutKey = new KakaoUnlinkClient(builder, " ", URI.create(UNLINK_URI));

        withoutKey.unlink(KAKAO_USER_ID);

        noRequest.verify();
    }
}
