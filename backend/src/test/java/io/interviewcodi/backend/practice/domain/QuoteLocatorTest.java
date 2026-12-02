package io.interviewcodi.backend.practice.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class QuoteLocatorTest {

    private static final String TEXT = """
            주문 서비스 백엔드
            - 주문 조회 API 응답 시간을
              1200ms에서 300ms로 줄였습니다.
            연락처: [이메일]
            """;

    @Test
    @DisplayName("공백·줄바꿈만 다른 인용문은 원문의 그 부분을 돌려준다")
    void returnsOriginalSpanIgnoringWhitespace() {
        assertThat(QuoteLocator.locate(TEXT, "  주문 조회 API 응답 시간을 1200ms에서 300ms로 줄였습니다. "))
                .contains("주문 조회 API 응답 시간을\n  1200ms에서 300ms로 줄였습니다.");
    }

    @Test
    @DisplayName("한 줄 안의 일부도 찾는다")
    void findsPartOfLine() {
        assertThat(QuoteLocator.locate(TEXT, "1200ms에서 300ms로")).contains("1200ms에서 300ms로");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "주문 조회 API 응답 시간을 1000ms에서 300ms로 줄였습니다.",
            "주문 조회 API 응답시간을 1200ms에서 300ms로 줄였습니다.",
            "Redis 캐시를 도입했습니다.",
            "주문",
            "연락처: [이메일]",
            ""})
    @DisplayName("글자가 다르거나, 너무 짧거나, 가린 자리를 인용하면 찾지 못한 것으로 본다")
    void rejectsQuotesNotInText(String quote) {
        assertThat(QuoteLocator.locate(TEXT, quote)).isEmpty();
    }

    @Test
    @DisplayName("인용문이 없으면 찾지 못한 것으로 본다")
    void rejectsNullQuote() {
        assertThat(QuoteLocator.locate(TEXT, null)).isEmpty();
    }
}
