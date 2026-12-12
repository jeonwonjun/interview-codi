package io.interviewcodi.backend.account.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * 카카오 연결 해제 API. 어드민 키는 인증 헤더에만 사용하고 로그에 남기지 않는다.
 */
@Component
public class KakaoUnlinkClient {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(5);
    private static final MediaType FORM_UTF8 =
            new MediaType(MediaType.APPLICATION_FORM_URLENCODED, StandardCharsets.UTF_8);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final RestClient restClient;
    private final String adminKey;
    private final URI unlinkUri;

    @Autowired
    KakaoUnlinkClient(@Value("${kakao.unlink-admin-key}") String adminKey,
                      @Value("${kakao.unlink-uri}") URI unlinkUri) {
        this(RestClient.builder().requestFactory(requestFactory()), adminKey, unlinkUri);
    }

    KakaoUnlinkClient(RestClient.Builder builder, String adminKey, URI unlinkUri) {
        this.restClient = builder.build();
        this.adminKey = adminKey;
        this.unlinkUri = unlinkUri;
    }

    /**
     * 개발·테스트는 어드민 키를 생략할 수 있다. 운영 환경은 키를 반드시 주입한다.
     *
     * @throws RestClientException 카카오가 요청을 거절했거나 대상 회원의 연결 해제를 확인할 수 없는 경우
     */
    public void unlink(long kakaoUserId) {
        if (!StringUtils.hasText(adminKey)) {
            return;
        }

        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("target_id_type", "user_id");
        form.add("target_id", String.valueOf(kakaoUserId));

        UnlinkResponse response;
        try {
            response = restClient.post()
                    .uri(unlinkUri)
                    .header(HttpHeaders.AUTHORIZATION, "KakaoAK " + adminKey)
                    .contentType(FORM_UTF8)
                    .body(form)
                    .retrieve()
                    .body(UnlinkResponse.class);
        } catch (RestClientResponseException exception) {
            if (isAlreadyUnlinked(exception)) {
                return;
            }
            throw exception;
        }
        if (response == null || response.id() == null || response.id() != kakaoUserId) {
            throw new RestClientException("Kakao unlink response did not identify the target user");
        }
    }

    /**
     * 카카오 오류 코드 -101은 앱에 연결되지 않은 사용자를 뜻한다. 이미 연결이 끊긴 상태이므로 탈퇴를 계속할 수 있다.
     */
    private static boolean isAlreadyUnlinked(RestClientResponseException exception) {
        if (exception.getStatusCode().value() != 400) {
            return false;
        }
        try {
            var body = JSON.readTree(exception.getResponseBodyAsString());
            return body != null && body.path("code").isInt() && body.path("code").asInt(0) == -101;
        } catch (JacksonException ignored) {
            return false;
        }
    }

    private static JdkClientHttpRequestFactory requestFactory() {
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(READ_TIMEOUT);
        return factory;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record UnlinkResponse(Long id) {
    }
}
