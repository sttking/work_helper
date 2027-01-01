package com.daquv.quvi.config.bootstrap;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.agent.common.prompt.AbstractPromptBuilder;
import org.springframework.core.io.ClassPathResource;

import com.daquv.quvi.agent.common.prompt.PromptType;
import com.daquv.quvi.util.JsonMappers;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — seed 프롬프트의 치환 토큰과 seed 규칙의 등록 형태에 대한 정량 보증.
 *
 * <p>여기서 잠그는 실패는 전부 <b>조용하다</b>. 치환되지 않은 토큰은 예외를 내지 않고 `{...}` 문자
 * 그대로 LLM 프롬프트에 실리고, 주입 자리가 없는 규칙은 저장은 되지만 영원히 적용되지 않으며,
 * 켜진 채로 심긴 규칙은 업그레이드만으로 기존 배포의 답을 바꾼다.
 */
class SeedManifestTokenTest {

    /**
     * 프롬프트 본문의 치환 토큰.
     *
     * <p>두 가지를 배제한다: {@code ${id}} 는 프롬프트 안 예시 코드의 JS 템플릿 리터럴이고,
     * {@code {{field_name}}} 은 모델에게 "이런 placeholder 를 쓰라"고 <b>설명하는</b> 텍스트라
     * 치환 대상이 아니다. 둘 다 실제로 seed 프롬프트에 있다.
     */
    private static final Pattern TOKEN = Pattern.compile("(?<![{$])\\{([a-z][a-z0-9_]*)}(?!})");

    private static String read(String classpathLocation) {
        ClassPathResource resource = new ClassPathResource(classpathLocation);
        assertThat(resource.exists())
                .as("seed 리소스가 classpath 에 있어야 한다: %s", classpathLocation)
                .isTrue();
        try (InputStream in = resource.getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException(classpathLocation, e);
        }
    }

    private static <T> T readYaml(String classpathLocation, Class<T> type) {
        try (InputStream in = new ClassPathResource(classpathLocation).getInputStream()) {
            return JsonMappers.YAML.readValue(in, type);
        } catch (Exception e) {
            throw new IllegalStateException(classpathLocation, e);
        }
    }

    /** 비어 있는 매니페스트(항목 0개)도 정상 상태다 — 아래 두 검사는 그때 공전한다. */
    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> entries(String manifest, String key) {
        Map<String, Object> root = readYaml(manifest, Map.class);
        List<Map<String, Object>> list = (List<Map<String, Object>>) root.get(key);
        return list != null ? list : List.of();
    }

    /**
     * seed 프롬프트가 쓰는 모든 토큰은 그 PromptType 의 formatFields 에 있어야 한다.
     *
     * <p>빌더는 formatFields 불일치를 warn 으로만 남기고 진행한다 — 즉 프롬프트에만 있고 코드가
     * 채우지 않는 토큰은 런타임에 아무 신호 없이 통과해 `{...}` 그대로 모델에 실린다.
     */
    @Test
    void everyTokenInSeedPrompts_isFilledByTheBuilder() {
        List<String> violations = new ArrayList<>();
        for (Map<String, Object> entry : entries("seed/prompts.yaml", "prompts")) {
            String name = (String) entry.get("name");
            PromptType type = PromptType.fromPromptName(name);
            if (type == null) {
                continue;
            }
            String content = read("seed/" + entry.get("file"));
            Set<String> used = new LinkedHashSet<>();
            Matcher m = TOKEN.matcher(content);
            while (m.find()) {
                used.add(m.group(1));
            }
            used.removeAll(type.getFormatFields());
            if (!used.isEmpty()) {
                violations.add(name + " / " + entry.get("description") + " → " + used);
            }
        }
        assertThat(violations)
                .as("프롬프트에만 있고 빌더가 채우지 않는 토큰 (그대로 LLM 에 실린다)")
                .isEmpty();
    }

    /**
     * Purpose: invariant — 제품은 소유자 공간에 아무것도 심지 않으므로 그 매니페스트가 존재하지
     * 않는다. 되살아나면 운영자가 자기가 쓰지 않은 지시를 자기 목록에서 보게 된다.
     */
    @Test
    void ownerSpaceHasNoSeedManifest() {
        assertThat(new ClassPathResource("seed/agent_custom_contexts.yaml").exists())
                .as("custom context 는 소유자 공간이라 제품이 심지 않는다")
                .isFalse();
    }

    /**
     * Purpose: invariant — custom context를 실을 자리가 표준 프롬프트에 하나라도 있어야 한다.
     * 자리가 없으면 운영자가 등록한 지시가 "정상 등록됐지만 영원히 적용되지 않는" 상태가 된다.
     */
    @Test
    void someSeedPromptCarriesTheInjectionSite() {
        boolean sitePresent = entries("seed/prompts.yaml", "prompts").stream()
                .anyMatch(e -> read("seed/" + e.get("file"))
                        .contains("{" + AbstractPromptBuilder.CUSTOM_CONTEXT_FIELD + "}"));
        assertThat(sitePresent)
                .as("어떤 표준 프롬프트에도 {custom_context} 자리가 없다 — 등록한 지시가 실릴 곳이 없다")
                .isTrue();
    }
}
