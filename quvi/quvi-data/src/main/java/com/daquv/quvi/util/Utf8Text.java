package com.daquv.quvi.util;

import java.util.ArrayList;
import java.util.List;

/**
 * UTF-8 <b>바이트</b> 예산 기준 문자열 절단.
 *
 * <p>존재 이유: 이 제품의 컬럼 폭은 dialect 마다 단위가 다르다 — PostgreSQL {@code varchar(n)} 은
 * <i>문자</i> n 개지만 Oracle {@code VARCHAR2(n)} 은 기본이 <i>바이트</i> n 개다(Liquibase 는 추상
 * 타입 {@code VARCHAR(n)} 을 CHAR 한정자 없이 {@code VARCHAR2(n)} 으로 생성한다). 따라서 문자 수로
 * 자르면 다국어 데이터에서 Oracle 배포만 조용히 터진다. 바이트로 자르면 문자 수는 반드시 예산 이하가
 * 되므로 양쪽을 동시에 만족한다.
 *
 * <p>코드포인트 경계를 존중한다 — 서로게이트 쌍이나 멀티바이트 문자를 절대 쪼개지 않는다
 * (2026-04-12 UTF-8 multi-byte 경계 4000-byte 절단 회귀와 같은 계열의 사고 방지).
 */
public final class Utf8Text {

    private Utf8Text() {}

    /** 코드포인트 하나의 UTF-8 인코딩 길이(바이트). */
    public static int charUtf8Bytes(int codePoint) {
        if (codePoint <= 0x7F) return 1;
        if (codePoint <= 0x7FF) return 2;
        if (codePoint <= 0xFFFF) return 3;
        return 4;
    }

    /**
     * {@code text} 의 앞에서부터 UTF-8 기준 {@code maxBytes} 바이트를 넘지 않는 최대 prefix 의
     * <b>끝 인덱스</b>(exclusive). 코드포인트 경계에서만 끊는다.
     */
    public static int prefixEndWithinBytes(String text, int maxBytes) {
        return prefixEndWithinBytes(text, 0, maxBytes);
    }

    /**
     * {@code from} 부터 UTF-8 기준 {@code maxBytes} 바이트를 넘지 않는 최대 구간의 끝 인덱스(exclusive).
     *
     * <p>오프셋을 받는 형태를 따로 두는 이유: 긴 텍스트를 연속 chunk 로 자를 때 호출자가 매 조각마다
     * {@code substring} 으로 꼬리를 복사하면 전체가 O(n²) 가 된다. 인덱스만 넘겨 원본을 한 번만 훑는다.
     */
    public static int prefixEndWithinBytes(String text, int from, int maxBytes) {
        if (text == null || maxBytes <= 0) return from;
        int end = from;
        int bytes = 0;
        while (end < text.length()) {
            int cp = text.codePointAt(end);
            int cpBytes = charUtf8Bytes(cp);
            if (bytes + cpBytes > maxBytes) break;
            bytes += cpBytes;
            end += Character.charCount(cp);
        }
        return end;
    }

    /** UTF-8 로 {@code maxBytes} 바이트를 넘는가 — 자르지 않고 거부하는 쪽이 쓴다. null 은 넘지 않는다. */
    public static boolean exceedsBytes(String text, int maxBytes) {
        return text != null && prefixEndWithinBytes(text, maxBytes) < text.length();
    }

    /**
     * 분할 text store 의 조각 나누기 — 앞에서부터 {@code maxBytes} 바이트를 넘지 않게 자른 조각들을 순서대로 돌려준다.
     * 이어 붙이면 원문이다. null·빈 문자열은 조각이 없다. 계약: {@code maxBytes} 는 4 이상 — 그보다 작으면 코드포인트
     * 하나가 들어가지 않아 끝나지 않는다.
     */
    public static List<String> splitWithinBytes(String text, int maxBytes) {
        if (maxBytes < 4) throw new IllegalArgumentException("maxBytes < 4: " + maxBytes);
        List<String> pieces = new ArrayList<>();
        if (text == null) return pieces;
        int off = 0;
        while (off < text.length()) {
            int end = prefixEndWithinBytes(text, off, maxBytes);
            pieces.add(text.substring(off, end));
            off = end;
        }
        return pieces;
    }

    /**
     * UTF-8 기준 {@code maxBytes} 이하가 되도록 절단. 예산 안에 들어오면 원본을 그대로 돌려준다.
     * 잘라낸 사실을 표시하는 말줄임 기호 따위는 붙이지 않는다 — 이 함수는 <b>저장 폭 보장</b>이
     * 목적이고, 표시용 장식은 호출자 책임이다.
     */
    public static String truncateToBytes(String text, int maxBytes) {
        if (text == null) return null;
        int end = prefixEndWithinBytes(text, maxBytes);
        return end >= text.length() ? text : text.substring(0, end);
    }
}
