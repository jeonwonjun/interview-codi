package io.interviewcodi.backend.practice.domain;

import java.util.regex.Pattern;

/**
 * 이력서 본문과 답변을 AI에 보내기 전에 이메일·전화번호를 가린다. DB에는 원문을 두고, AI로 가는 길에서만 쓴다.
 * <p>
 * 이름·학교·주소는 정해진 형태가 없어 규칙으로 찾지 않는다. 입력 화면의 안내로 보완한다.
 */
public final class ContactMasker {

    public static final String EMAIL_MASK = "[이메일]";
    public static final String PHONE_MASK = "[전화번호]";

    private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");

    /** 휴대전화. 구분자(하이픈·공백·점)는 없어도 된다. 앞뒤가 숫자면 더 긴 수의 일부로 보고 가리지 않는다. */
    private static final Pattern MOBILE = Pattern.compile(
            "(?<!\\d)(?:\\+82[\\s.-]?|0)1[016789][\\s.-]?\\d{3,4}[\\s.-]?\\d{4}(?!\\d)");

    /**
     * 유선전화(02, 031 등). 수치·날짜와 헷갈리지 않도록 국번과 번호 사이 구분자가 있어야 가린다.
     * 예: 02-123-4567, 031) 123-4567
     */
    private static final Pattern LANDLINE = Pattern.compile(
            "(?<!\\d)(?:\\+82[\\s.-]?|0)(?:2|[3-6][1-5])(?:\\)\\s?|[\\s.-])\\d{3,4}[\\s.-]\\d{4}(?!\\d)");

    private ContactMasker() {
    }

    public static String mask(String text) {
        // 이메일을 먼저 가린다. 아이디가 전화번호 모양(01012345678@...)이어도 주소 전체가 한 번에 가려진다.
        String masked = EMAIL.matcher(text).replaceAll(EMAIL_MASK);
        masked = MOBILE.matcher(masked).replaceAll(PHONE_MASK);
        return LANDLINE.matcher(masked).replaceAll(PHONE_MASK);
    }
}
