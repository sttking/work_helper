package com.daquv.quvi.service.document;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;

import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Document 의 sourceRef — 어느 문장이 낸 <b>어느 행</b>인가.
 *
 * <p>문장의 이름·본문·행 id 를 싣지 않는다 — 문서 identity 가 그것에 묶이면 문장을 고치거나 version 을 옮길 때마다
 * 그 위의 항목이 문서를 잃는다. 문장은 version 이 바뀌어도 같은 {@code ref} 로 짚는다. 키 컬럼 이름도 싣지 않는다:
 * 키 구성은 문서가 서 있는 동안 바뀌지 않으므로 값의 순서만으로 충분하다.
 *
 * <p><b>값의 타입은 JSON 이 보존한다</b> — 숫자 키를 문자열로 비교하면 어떤 방언은 거부한다.
 *
 * @param queryRef 문장의 ref. JSON 이름은 옛 좌표와 같다 — 이미 선 Document 의 좌표를 그대로 읽는다
 * @param key      JSON 숫자 또는 문자열. null 은 없다 — null 키의 행은 문서가 되지 않는다
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DocumentKey(Long universeId, @JsonProperty("documentQueryId") Long queryRef, List<Object> key) {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    public DocumentKey {
        key = key == null ? List.of() : List.copyOf(key);
    }

    public String toJson() {
        try {
            return MAPPER.writeValueAsString(this);
        } catch (Exception e) {
            throw new IllegalStateException("DocumentKey 직렬화 실패: " + e.getMessage(), e);
        }
    }

    /**
     * {@link #toJson()} 이 쓴 좌표 안에서 이 문장 ref 를 찾는 LIKE 패턴. 5 를 찾으면 55 도 걸리므로 거른 뒤 좌표를 읽어
     * 확인해야 한다. 문장 ref 의 JSON 이름이나 직렬화 모양(공백)을 바꾸면 이미 선 문서가 이 패턴에 걸리지 않는다.
     */
    public static String queryRefPattern(Long queryRef) {
        return "%\"documentQueryId\":" + queryRef + "%";
    }

    /** 계약 — 문서 좌표가 아니면 {@link IllegalArgumentException}. */
    public static DocumentKey parse(String json) {
        if (json == null || json.isBlank()) {
            throw new IllegalArgumentException("Document sourceRef 가 비어 있습니다.");
        }
        DocumentKey ref;
        try {
            ref = MAPPER.readValue(json, DocumentKey.class);
        } catch (Exception e) {
            throw new IllegalArgumentException("Document sourceRef 파싱 실패: " + e.getMessage(), e);
        }
        if (ref.universeId() == null || ref.key().isEmpty()) {
            throw new IllegalArgumentException("Document sourceRef 에 universeId 와 키 값이 필요합니다.");
        }
        for (Object part : ref.key()) {
            if (part == null) {
                throw new IllegalArgumentException("Document Key 값에 null 이 들었습니다.");
            }
        }
        return ref;
    }

    /**
     * JDBC 가 준 키 값을 좌표 값으로 — 수치는 수치로, 문자는 문자열로.
     *
     * @throws IllegalArgumentException 그 밖의 타입(시각·바이너리). 표기가 방언마다 갈려 같은 문서가
     *                                  배포처에 따라 다른 좌표를 받는다
     */
    public static Object coordinateValue(String column, Object raw) {
        if (raw instanceof BigDecimal decimal) {
            BigDecimal stripped = decimal.stripTrailingZeros();
            return stripped.scale() <= 0 ? stripped.toBigInteger() : stripped;
        }
        if (raw instanceof Number || raw instanceof BigInteger) {
            return raw;
        }
        if (raw instanceof String || raw instanceof Character) {
            return String.valueOf(raw);
        }
        throw new IllegalArgumentException("Document Key 로 쓸 수 없는 타입입니다: " + column
                + " (" + raw.getClass().getSimpleName() + ") — Document Key 는 수치나 문자여야 합니다.");
    }

    /** 같은 문서인가 — 숫자는 표기(1 과 1.0)에 무관하게 본다. */
    public String identityKey() {
        return identityKey(queryRef, key);
    }

    public static String identityKey(Long queryRef, List<Object> values) {
        StringBuilder sb = new StringBuilder().append(queryRef);
        for (Object value : values) {
            sb.append('/');
            if (value instanceof Number number) {
                sb.append('n').append(new BigDecimal(number.toString()).stripTrailingZeros().toPlainString());
            } else {
                // 길이를 앞에 둔다 — 값에 구분자가 들어도 다른 키 둘이 같은 문자열이 되지 않는다.
                String text = String.valueOf(value);
                sb.append('s').append(text.length()).append(':').append(text);
            }
        }
        return sb.toString();
    }

    /** SQL 에 끼울 값들 — JSON 이 Integer/Long/Double 로 돌려준 수치를 한 모양으로. */
    public List<Object> literalValues() {
        List<Object> values = new ArrayList<>(key.size());
        for (Object value : key) {
            values.add(value instanceof Number number ? new BigDecimal(number.toString()) : value);
        }
        return values;
    }
}
