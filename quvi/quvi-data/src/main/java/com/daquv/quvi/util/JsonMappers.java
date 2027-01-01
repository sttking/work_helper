package com.daquv.quvi.util;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

/**
 * ObjectMapper 인스턴스를 중앙 관리하는 유틸리티.
 *
 * 모든 인스턴스는 thread-safe하게 공유됩니다.
 * read 연산(readValue, readTree, writeValueAsString)은 동시 호출 안전합니다.
 *
 * 주의: 반환된 ObjectMapper를 절대 재설정(configure, registerModule 등)하지 마세요.
 * 특수 설정이 필요하면 이 클래스에 새 상수를 추가하세요.
 */
public final class JsonMappers {

    /**
     * 기본 ObjectMapper. 프로젝트 내부 JSON 처리에 사용.
     * Spring의 auto-configured ObjectMapper(time-zone, date-format)와는 별개입니다.
     */
    public static final ObjectMapper DEFAULT = new ObjectMapper()
            // Oracle NUMBER 가 scale<0 BigDecimal 로 오면 기본 toString 은 1.141767005E+10 이다 — 도구 결과·
            // 프롬프트·wire 를 읽는 LLM 과 사람에게 자릿수 그대로 낸다. Spring mapper 도 yml 에서 같은 설정.
            .enable(JsonGenerator.Feature.WRITE_BIGDECIMAL_AS_PLAIN);

    /**
     * 날짜를 ISO 문자열로 직렬화하는 ObjectMapper.
     * 날짜를 사람이 읽는 형태로 전달해야 할 때 사용.
     */
    public static final ObjectMapper DATE_AS_STRING = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            // DEFAULT 와 같은 이유 — MCP Event 의 행(BigQuery 630 이 6.3E+2 로)도 이 mapper 로 나간다.
            .enable(JsonGenerator.Feature.WRITE_BIGDECIMAL_AS_PLAIN);

    /**
     * 맵 키를 정렬하여 직렬화하는 ObjectMapper — 결정론적 직렬화용(지문·해시).
     */
    public static final ObjectMapper SORTED = new ObjectMapper()
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);

    /**
     * YAML reader/writer. SeedManifest 의 manifest 파싱 등 YAML 입출력에 사용.
     */
    public static final YAMLMapper YAML = new YAMLMapper();

    private JsonMappers() {
    }
}
