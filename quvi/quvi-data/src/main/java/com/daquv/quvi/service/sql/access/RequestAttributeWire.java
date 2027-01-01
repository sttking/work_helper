package com.daquv.quvi.service.sql.access;

import com.daquv.quvi.util.JsonMappers;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;


import lombok.extern.slf4j.Slf4j;

/**
 * Request Attribute 이 호출자에서 quvi-data 로 건너오는 모양 — 신원 헤더 바로 옆자리다.
 *
 * <p><b>왜 헤더이고 왜 base64 인가.</b> 전 seam 이 GET/POST 뿐이라 조회 경로에는 본문이 없고, 신원이
 * 이미 헤더({@code X-Quvi-User-Id})로 오므로 "신원과 같은 자리" 가 헤더다. 헤더 값은 ISO-8859-1 로
 * 읽히는 바이트 열이라 부서명 같은 한글 값이 그대로 실리면 깨진다 — UTF-8 JSON 을 base64url 로 접어
 * 보내면 그 문제가 없고, 값에 쉼표·따옴표가 섞여도 파싱이 갈리지 않는다.
 *
 * <p><b>읽기는 관대하고 조용하다.</b> 못 읽는 값은 빈 속성으로 접는다 — 여기서 예외를 던지면 속성과
 * 무관한 모든 요청이 헤더 하나 때문에 죽는다. 값이 비면 placeholder 가 남고 그 처분은 filler 게이트가
 * 정한다(fail-closed). 즉 <b>망가진 헤더는 권한을 열지 않는다.</b>
 */
@Slf4j
public final class RequestAttributeWire {

    /** 신원 헤더({@code X-Quvi-User-Id}) 와 같은 자리에 실린다. */
    public static final String HEADER = "X-Quvi-User-Attributes";

    /** 헤더 한도(보통 8KB)를 혼자 다 쓰지 않게 하는 상한. 넘으면 실리지 않은 것으로 친다. */
    public static final int MAX_ENCODED_LENGTH = 4096;


    private RequestAttributeWire() {}

    /** 값이 비거나 읽을 수 없으면 {@link RequestAttributes#empty()}. 예외를 던지지 않는다. */
    public static RequestAttributes decode(String headerValue) {
        return RequestAttributes.of(decodeRaw(headerValue));
    }

    /**
     * 실려 온 이름-값을 <b>이름을 고치기 전</b> 모양으로. 이름 매핑이 이것과
     * {@link RequestAttributes#of} 사이에 낀다 — 정규화된 뒤에는 원래 표기를 못 되돌린다.
     *
     * @return 못 읽으면 빈 map (예외를 던지지 않는다)
     */
    public static Map<String, Object> decodeRaw(String headerValue) {
        if (headerValue == null || headerValue.isBlank()) {
            return Map.of();
        }
        if (headerValue.length() > MAX_ENCODED_LENGTH) {
            log.warn("Request Attribute 헤더가 상한({}자)을 넘어 무시한다 - 길이: {}",
                    MAX_ENCODED_LENGTH, headerValue.length());
            return Map.of();
        }
        try {
            byte[] json = Base64.getUrlDecoder().decode(headerValue.strip());
            @SuppressWarnings("unchecked")
            Map<String, Object> raw = JsonMappers.DEFAULT.readValue(
                    new String(json, StandardCharsets.UTF_8), Map.class);
            return raw != null ? raw : Map.of();
        } catch (Exception e) {
            // 값은 로그에 남기지 않는다 — 권한값이다.
            log.warn("Request Attribute 헤더를 읽을 수 없어 무시한다: {}", e.getClass().getSimpleName());
            return Map.of();
        }
    }

    /** 호출자 쪽 — 실을 것이 없으면 {@code null}(헤더를 붙이지 않는다). */
    public static String encode(Map<String, ?> attributes) {
        if (attributes == null || attributes.isEmpty()) {
            return null;
        }
        try {
            byte[] json = JsonMappers.DEFAULT.writeValueAsBytes(attributes);
            String encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(json);
            if (encoded.length() > MAX_ENCODED_LENGTH) {
                log.warn("실을 Request Attribute 이 상한({}자)을 넘어 싣지 않는다", MAX_ENCODED_LENGTH);
                return null;
            }
            return encoded;
        } catch (Exception e) {
            log.warn("Request Attribute 을 실을 수 없다: {}", e.getClass().getSimpleName());
            return null;
        }
    }
}
