package io.interviewcodi.backend.practice.domain;

import java.util.Optional;

/**
 * AI가 돌려준 인용문을 이력서 원문에서 찾는다. 찾으면 AI가 옮긴 문자열이 아니라 원문의 그 부분을 돌려준다.
 * <p>
 * 공백·줄바꿈의 차이만 허용한다. PDF에서 뽑은 글은 줄바꿈이 제멋대로이고, AI는 줄바꿈을 공백으로 옮기곤 해서다.
 * 글자·숫자·기호가 하나라도 다르면 찾지 못한 것으로 본다. 그래서 저장된 인용문은 언제나 원문에 있다.
 */
public final class QuoteLocator {

    /** 이보다 짧은 인용문은 근거로 보지 않는다. "Redis"처럼 짧은 낱말은 원문 어디에나 맞아떨어진다. */
    static final int MIN_QUOTE_LENGTH = 5;
    static final int MAX_QUOTE_LENGTH = 1_000;

    private QuoteLocator() {
    }

    /**
     * @param text  찾을 본문. AI에 보낸 것과 같은 본문(연락처를 가린 본문)이어야 한다
     * @param quote AI가 돌려준 인용문
     * @return 원문에서 찾은 부분. 너무 짧거나 길거나, 가린 자리가 들어 있거나, 찾지 못하면 빈 값
     */
    public static Optional<String> locate(String text, String quote) {
        if (quote == null || quote.contains(ContactMasker.EMAIL_MASK) || quote.contains(ContactMasker.PHONE_MASK)) {
            return Optional.empty();
        }
        String needle = collapse(quote).text();
        int length = needle.codePointCount(0, needle.length());
        if (length < MIN_QUOTE_LENGTH || length > MAX_QUOTE_LENGTH) {
            return Optional.empty();
        }
        Collapsed haystack = collapse(text);
        int at = haystack.text().indexOf(needle);
        if (at < 0) {
            return Optional.empty();
        }
        int start = haystack.originalIndex()[at];
        int end = haystack.originalIndex()[at + needle.length() - 1] + 1;
        return Optional.of(text.substring(start, end));
    }

    /** 공백 묶음을 공백 하나로 바꾸고 앞뒤 공백을 뗀다. 바꾼 글자마다 원문 위치를 기억한다. */
    private static Collapsed collapse(String value) {
        StringBuilder builder = new StringBuilder(value.length());
        int[] originalIndex = new int[value.length()];
        boolean pendingSpace = false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isWhitespace(c) || Character.isSpaceChar(c)) {
                pendingSpace = builder.length() > 0;
                continue;
            }
            if (pendingSpace) {
                originalIndex[builder.length()] = i - 1;
                builder.append(' ');
                pendingSpace = false;
            }
            originalIndex[builder.length()] = i;
            builder.append(c);
        }
        return new Collapsed(builder.toString(), originalIndex);
    }

    private record Collapsed(String text, int[] originalIndex) {
    }
}
