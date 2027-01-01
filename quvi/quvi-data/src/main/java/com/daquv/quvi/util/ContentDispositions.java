package com.daquv.quvi.util;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * 내려받기 응답의 {@code Content-Disposition}. quvi-data 의 내려받기 자리는 모두 여기서 만든다.
 */
public final class ContentDispositions {

    private ContentDispositions() {
    }

    /**
     * RFC5987 {@code filename*} 와 ASCII fallback 을 <b>직접</b> 만든다. Spring 의 {@code ContentDisposition} 빌더로 만들면 프록시(web_quvi)
     * 를 한 번 오가는 사이 한글 파일명이 RFC2047 단어로 다시 인코딩돼 브라우저가 풀지 못한다.
     */
    public static String attachment(String filename) {
        // URLEncoder 가 그대로 두는 '*' 는 RFC5987 attr-char 가 아니다 — 남기면 엄격한 parser 가 filename* 를 버린다.
        String star = URLEncoder.encode(filename, StandardCharsets.UTF_8).replace("+", "%20").replace("*", "%2A");
        String ascii = filename.replaceAll("[^\\x20-\\x7E]", "_").replace("\"", "");
        return "attachment; filename=\"" + ascii + "\"; filename*=UTF-8''" + star;
    }
}
