package com.daquv.quviagent.support;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

/**
 * ObjectMapper 인스턴스를 중앙 관리한다. 모두 thread-safe 하게 공유되므로 반환된 mapper 를 재설정(configure,
 * registerModule 등)하지 않는다 — 특수 설정이 필요하면 상수를 새로 둔다.
 */
public final class JsonMappers {

    // Oracle NUMBER 가 scale<0 BigDecimal 로 오면 기본 toString 은 1.141767005E+10 이다 — 도구 결과·프롬프트를 읽는
    // 모델과 사람에게 자릿수 그대로 낸다.
    public static final ObjectMapper DEFAULT = new ObjectMapper()
            .enable(JsonGenerator.Feature.WRITE_BIGDECIMAL_AS_PLAIN);

    public static final ObjectMapper DATE_AS_STRING = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .enable(JsonGenerator.Feature.WRITE_BIGDECIMAL_AS_PLAIN);

    /**
     * 더 새 버전이 쓴 것을 읽을 수 있는 JSON — DB 에 저장한 객체와 두 인스턴스가 주고받는 메시지(DL-I23). 모르는 칸은 버리고, 모르는 enum 이름은 그
     * enum 의 {@code @JsonEnumDefaultValue} 로 읽는다.
     */
    public static final ObjectMapper STORED = DATE_AS_STRING.copy()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.READ_UNKNOWN_ENUM_VALUES_USING_DEFAULT_VALUE);

    /** 맵 키를 정렬해 직렬화한다 — 결정론적 직렬화용(지문·해시). */
    public static final ObjectMapper SORTED = new ObjectMapper()
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);

    /**
     * 파일 하나를 base64 로 싣는 본문을 읽는다 — 글 하나가 32 MiB 까지(기본 상한 20,000,000자는 20 MB 파일의 base64 보다 작다). 본문의 크기는 읽는
     * 쪽이 먼저 막는다.
     */
    public static final ObjectMapper FILE_BODIES = new ObjectMapper(JsonFactory.builder()
            .streamReadConstraints(StreamReadConstraints.builder().maxStringLength(32 * 1024 * 1024).build()).build());

    private JsonMappers() {
    }
}
