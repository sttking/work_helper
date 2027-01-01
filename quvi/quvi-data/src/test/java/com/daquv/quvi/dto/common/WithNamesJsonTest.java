package com.daquv.quvi.dto.common;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: boundary — 이름을 붙인 항목도 화면(web_quvi 가 Map 으로 그대로 넘기고 JS 가 읽는다)에는 원래 칸이 같은 자리에
 * 펴져 가고 {@code names} 하나만 더해진다. 감싼 객체가 {@code value} 로 한 겹 들어가면 Version 화면의 칸이 전부 비어
 * 보인다 — 에러 없이.
 */
class WithNamesJsonTest {

    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();

    @Test
    void wrappedFieldsStayAtTopLevelBesideNames() {
        LayerVersion branch = LayerVersion.builder().universeId(1L).branchName("fix-label")
                .status(LayerVersionStatus.ACTIVE).createdBy("user1").build();

        JsonNode json = MAPPER.valueToTree(new WithNames<>(branch, Map.of("user1", "김도윤")));

        assertThat(json.has("value")).isFalse();
        assertThat(json.get("branchName").asText()).isEqualTo("fix-label");
        assertThat(json.get("createdBy").asText()).isEqualTo("user1");
        assertThat(json.get("names").get("user1").asText()).isEqualTo("김도윤");
    }
}
