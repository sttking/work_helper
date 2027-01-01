package com.daquv.quvi.config.bootstrap;

import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — GetLog 의 sourceName 은 필수이고, 그 enum 은 application.yml 이 등록한 log source 이름과 같다.
 *
 * <p>GetLog 는 source 목록을 돌려주지 않으므로 agent 가 아는 source 는 이 enum 뿐이다 — 등록과 갈리면 agent 는
 * 있는 source 를 모르거나 없는 source 를 부른다.
 *
 * Rule: OBS-C6
 */
class GetLogSchemaNamesEveryLogSourceTest {

    private static final Path YML = Path.of("src/main/resources/application.yml");

    @Test
    void sourceNameIsRequiredAndItsEnumIsTheRegisteredSources() throws Exception {
        JsonNode schema = JsonMappers.DEFAULT.readTree(SeedManifest.readSeededToolParameters().get("GetLog"));

        List<String> required = new ArrayList<>();
        schema.get("required").forEach(n -> required.add(n.asText()));
        List<String> enumNames = new ArrayList<>();
        schema.at("/properties/sourceName/enum").forEach(n -> enumNames.add(n.asText()));

        assertThat(required).contains("sourceName");
        assertThat(enumNames).containsExactlyInAnyOrderElementsOf(registeredSources());
    }

    @SuppressWarnings("unchecked")
    private static List<String> registeredSources() throws Exception {
        Map<String, Object> root;
        try (Reader r = Files.newBufferedReader(YML, StandardCharsets.UTF_8)) {
            root = new Yaml().load(r);
        }
        Map<String, Object> quvi = (Map<String, Object>) root.get("quvi");
        Map<String, Object> logSources = (Map<String, Object>) quvi.get("log-sources");
        List<Map<String, Object>> sources = (List<Map<String, Object>>) logSources.get("sources");
        return sources.stream().map(s -> (String) s.get("name")).toList();
    }
}
