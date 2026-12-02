package io.interviewcodi.backend.practice.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ContactMaskerTest {

    @ParameterizedTest
    @ValueSource(strings = {"jun.dev+resume@example.co.kr", "01012345678@naver.com"})
    @DisplayName("이메일은 주소 전체를 가린다")
    void masksEmail(String email) {
        assertThat(ContactMasker.mask("연락처: " + email + " 입니다"))
                .isEqualTo("연락처: [이메일] 입니다");
    }

    @ParameterizedTest
    @ValueSource(strings = {"010-1234-5678", "01012345678", "010 1234 5678", "010.1234.5678", "011-123-4567",
            "+82 10-1234-5678", "+821012345678"})
    @DisplayName("휴대전화는 구분자가 없거나 달라도 가린다")
    void masksMobile(String phone) {
        assertThat(ContactMasker.mask("전화 " + phone + "로 연락")).isEqualTo("전화 [전화번호]로 연락");
    }

    @ParameterizedTest
    @ValueSource(strings = {"02-123-4567", "02-1234-5678", "031-123-4567", "02) 123-4567", "064.123.4567"})
    @DisplayName("유선전화는 구분자가 있으면 가린다")
    void masksLandline(String phone) {
        assertThat(ContactMasker.mask("사무실 " + phone)).isEqualTo("사무실 [전화번호]");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "2023.03 ~ 2024.02 주문 서비스 개발",
            "응답 시간을 1200ms에서 300ms로 줄였습니다",
            "하루 3,000건의 주문을 처리했습니다",
            "주문 번호 2024010112345678 형식을 바꿨습니다",
            "Spring Boot 3.2, Java 21",
            "정확도 0.95를 0.98로 높였습니다"})
    @DisplayName("기간·수치·버전은 전화번호로 보지 않는다")
    void keepsNumbersThatAreNotPhones(String text) {
        assertThat(ContactMasker.mask(text)).isEqualTo(text);
    }
}
