package com.daquv.quvi.util;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 한글 파일명이 프록시(web_quvi)를 한 번 오가며 RFC2047 단어로 다시 인코딩돼 브라우저가 풀지 못하던 건. 내려받기 헤더는
 * 빌더가 아니라 RFC5987 {@code filename*}(퍼센트 인코딩) 와 ASCII fallback 을 함께 직접 싣는다.
 */
class ContentDispositionsTest {

    @Test
    void aKoreanNameCarriesAPercentEncodedStarFormAndAnAsciiFallback() {
        String header = ContentDispositions.attachment("매출 현황.xlsx");

        assertThat(header).startsWith("attachment; filename=\"")
                .contains("filename*=UTF-8''%EB%A7%A4%EC%B6%9C%20%ED%98%84%ED%99%A9.xlsx")
                .doesNotContain("=?UTF-8?");
        assertThat(header).contains("filename=\"__ __.xlsx\"");
    }

    @Test
    void aQuoteInTheNameCannotBreakOutOfTheQuotedFallback() {
        assertThat(ContentDispositions.attachment("a\"b.csv")).startsWith("attachment; filename=\"ab.csv\";");
    }
}
