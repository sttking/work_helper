package com.daquv.quvi.config.bootstrap;

import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — seed 도구 스키마 중 provider 가 거절할 모양 = 0.
 *
 * <p>잠그는 주장: {@code seed/tools.yaml} 의 모든 도구 parameters 는 JSON 으로 읽히고, 모든 property 가
 * {@code type} 을 선언하며, {@code required} 는 실재하는 property 만 가리킨다.
 *
 * <p>함정: 이 셋은 컴파일도 되고 기존 테스트도 다 통과한 뒤 <b>agent 실행 시점에 provider 가 400</b> 으로
 * 거절하는 것으로만 드러난다. Vertex AI 는 functionDeclaration 의 모든 property 에 {@code type} 을
 * 요구하는데({@code "elementType schema didn't specify the schema type field"}) 다른 provider 는
 * {@code enum} 만 있어도 받으므로, 모델을 바꾸면 멀쩡했던 도구가 그때 처음 깨진다. 사람이 리뷰로 잡기에는
 * 스키마가 YAML 안의 문자열이라 눈에 띄지 않는다.
 */
public class SeedToolSchemaTest {

    private final Map<String, String> seeded = SeedManifest.readSeededToolParameters();

    @Test
    void seedManifestIsReadable() {
        assertThat(seeded).as("seed/tools.yaml 의 parameters 로드 확인").isNotEmpty();
    }

    @Test
    void everyPropertyDeclaresType() {
        List<String> offenders = new ArrayList<>();
        seeded.forEach((toolName, json) -> {
            JsonNode schema = parse(toolName, json);
            if (schema != null) {
                collectTypeless(toolName, "", schema, offenders);
            }
        });
        assertThat(offenders)
                .as("type 을 선언하지 않은 property — Vertex AI 가 INVALID_ARGUMENT 로 거절한다")
                .isEmpty();
    }

    @Test
    void everyRequiredNameExistsInProperties() {
        List<String> offenders = new ArrayList<>();
        seeded.forEach((toolName, json) -> {
            JsonNode schema = parse(toolName, json);
            if (schema == null) {
                return;
            }
            JsonNode required = schema.get("required");
            JsonNode properties = schema.get("properties");
            if (required == null || !required.isArray()) {
                return;
            }
            for (JsonNode name : required) {
                if (properties == null || !properties.has(name.asText())) {
                    offenders.add(toolName + ".required[" + name.asText() + "]");
                }
            }
        });
        assertThat(offenders)
                .as("required 가 실재하지 않는 property 를 가리킨다 — agent 가 채울 수 없는 인자를 요구받는다")
                .isEmpty();
    }

    /** parameters 가 JSON 이 아니면 그 자체가 실패다 — 조립이 그 행을 스키마 없이 내보낸다. */
    private JsonNode parse(String toolName, String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return JsonMappers.DEFAULT.readTree(json);
        } catch (Exception e) {
            throw new AssertionError("도구 '" + toolName + "' 의 parameters 가 JSON 이 아니다: " + e.getMessage(), e);
        }
    }

    /** properties / items 를 따라 내려가며 type 없는 자리를 모은다. */
    private void collectTypeless(String toolName, String path, JsonNode schema, List<String> offenders) {
        JsonNode properties = schema.get("properties");
        if (properties != null && properties.isObject()) {
            Iterator<String> names = properties.fieldNames();
            while (names.hasNext()) {
                String name = names.next();
                JsonNode child = properties.get(name);
                if (!child.hasNonNull("type")) {
                    offenders.add(toolName + "." + path + name);
                }
                collectTypeless(toolName, path + name + ".", child, offenders);
            }
        }
        // 배열 원소도 스키마다 — 여기 type 이 없으면 같은 거절을 받는다.
        JsonNode items = schema.get("items");
        if (items != null && items.isObject()) {
            if (!items.hasNonNull("type")) {
                offenders.add(toolName + "." + path + "items");
            }
            collectTypeless(toolName, path + "items.", items, offenders);
        }
    }
}
