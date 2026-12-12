package io.interviewcodi.backend.practice.domain;

import java.util.Locale;

/** CS 기본 면접 연습 주제. */
public enum CsTopic {
    DATABASE,
    NETWORK,
    OS,
    DATA_STRUCTURE,
    COMPUTER_ARCHITECTURE,
    SOFTWARE_ENGINEERING,
    ALGORITHM;

    public String slug() {
        return name().toLowerCase(Locale.ROOT).replace('_', '-');
    }
}
