package com.daquv.quvi.config.bootstrap;

import com.daquv.quvi.util.JsonMappers;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: property — 고를 수 있는 모든 언어에 모든 표준 prompt 의 판이 있고, 판끼리 치환 토큰이 같다. 판이 빠지면 그 언어를
 *          고른 배포는 기동하지 못하고, 토큰이 갈리면 한 언어에서만 `{...}` 가 그대로 모델에 실린다.
 *
 * Rule: CTX-C9, CTX-C10
 */
@DisplayName("표준 prompt 의 언어 판")
class SeedPromptLanguageTest {

    // SeedManifestTokenTest 와 같은 정의 — `${id}`(예시 코드)와 `{{field}}`(설명 속 placeholder)는 치환 대상이 아니다.
    private static final Pattern TOKEN = Pattern.compile("(?<![{$])\\{([a-z][a-z0-9_]*)}(?!})");

    @Test
    @DisplayName("모든 언어에 모든 표준 prompt 의 판이 있고, 한국어 판과 치환 토큰이 같다")
    void everyLanguageHasEveryPromptWithTheSameTokens() {
        List<String> violations = new ArrayList<>();
        for (String language : SeedPromptLanguage.SUPPORTED) {
            SeedPromptLanguage seed = new SeedPromptLanguage(language);
            for (String file : manifestFiles()) {
                String localized = read("seed/" + seed.file(file));
                if (localized == null) {
                    violations.add(language + ": " + seed.file(file) + " 이 없다");
                    continue;
                }
                Map<String, Integer> expected = tokens(read("seed/" + file));
                Map<String, Integer> actual = tokens(localized);
                if (!expected.equals(actual)) {
                    violations.add(language + ": " + file + " 토큰 " + actual + " ≠ 한국어 판 " + expected);
                }
            }
        }
        assertThat(violations).isEmpty();
    }

    @Test
    @DisplayName("한국어는 manifest 자리 그대로, 다른 언어는 prompts/<언어>/ 아래 같은 이름이다")
    void fileLayout() {
        assertThat(new SeedPromptLanguage("ko").file("prompts/sql_agent.system.prompt"))
                .isEqualTo("prompts/sql_agent.system.prompt");
        assertThat(new SeedPromptLanguage(" EN ").file("prompts/sql_agent.system.prompt"))
                .isEqualTo("prompts/en/sql_agent.system.prompt");
        assertThat(new SeedPromptLanguage("").code()).as("빈 값은 기본값").isEqualTo("ko");
    }

    @Test
    @DisplayName("지원하지 않는 언어는 기동을 막는다")
    void unsupportedLanguageFailsFast() {
        assertThatThrownBy(() -> new SeedPromptLanguage("ja"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ja");
    }

    @Test
    @DisplayName("판이 없는 언어로 맞추려 하면 그 파일을 말하며 거부한다")
    void missingLocalizedFileIsNamed() {
        assertThatThrownBy(() -> new SeedPromptLanguage("en").requireAll(List.of("prompts/no_such.prompt")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("prompts/en/no_such.prompt");
    }

    @SuppressWarnings("unchecked")
    private static List<String> manifestFiles() {
        try (InputStream in = new ClassPathResource("seed/prompts.yaml").getInputStream()) {
            Map<String, Object> root = JsonMappers.YAML.readValue(in, Map.class);
            List<Map<String, Object>> prompts = (List<Map<String, Object>>) root.get("prompts");
            return prompts.stream().map(p -> (String) p.get("file")).distinct().toList();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String read(String location) {
        ClassPathResource resource = new ClassPathResource(location);
        if (!resource.exists()) return null;
        try (InputStream in = resource.getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException(location, e);
        }
    }

    private static Map<String, Integer> tokens(String body) {
        Map<String, Integer> out = new TreeMap<>();
        Matcher m = TOKEN.matcher(body);
        while (m.find()) out.merge(m.group(1), 1, Integer::sum);
        return out;
    }
}
