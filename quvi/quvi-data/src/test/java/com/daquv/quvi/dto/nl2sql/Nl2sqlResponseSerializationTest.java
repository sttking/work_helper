package com.daquv.quvi.dto.nl2sql;

import java.util.List;

import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 분해는 direct {@code /nl2sql} 응답의 SQL 항목에 실려 나간다.
 *          NO_EXECUTION 으로 실행·표시를 이어받는 외부 agent 가 호출자로서 소비한다. 값이 있으면 항목 JSON 에
 *          노출, 없으면 key 자체를 생략한다. 누가 {@code @JsonIgnore} 로 되돌리면 외부 호출자가 분해를 못 받는다.
 *
 * Rule: QB-A2, QB-I9
 */
class Nl2sqlResponseSerializationTest {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    @Test
    @DisplayName("queryBreakdown 이 있으면 그 항목 JSON 에 노출된다 (hand-off 소비)")
    void queryBreakdown_present_isSerialized() throws Exception {
        JsonNode breakdown = MAPPER.readTree(
                "{\"filters\":[{\"column\":\"c\",\"op\":\"EQ\",\"literals\":[\"x\"]}]}");
        Nl2sqlResponse response = Nl2sqlResponse.builder()
                .sqls(List.of(Nl2sqlSqlItem.builder().index(0).executableSql("SELECT 1")
                        .queryBreakdown(breakdown).build()))
                .build();

        JsonNode json = MAPPER.readTree(MAPPER.writeValueAsString(response));

        assertThat(json.get("sqls").get(0).get("queryBreakdown").get("filters")).isNotNull();
    }

    @Test
    @DisplayName("queryBreakdown 이 없으면 항목 JSON 에서 key 가 생략된다 (NON_NULL)")
    void queryBreakdown_null_isOmitted() throws Exception {
        Nl2sqlResponse response = Nl2sqlResponse.builder()
                .sqls(List.of(Nl2sqlSqlItem.builder().index(0).executableSql("SELECT 1").build()))
                .build();

        JsonNode json = MAPPER.readTree(MAPPER.writeValueAsString(response));

        assertThat(json.get("sqls").get(0).has("queryBreakdown")).isFalse();
    }
}
