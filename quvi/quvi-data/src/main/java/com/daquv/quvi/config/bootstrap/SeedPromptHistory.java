package com.daquv.quvi.config.bootstrap;

import com.daquv.quvi.util.Hashes;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.type.TypeReference;

import org.springframework.core.io.ClassPathResource;

import java.io.InputStream;
import java.util.List;
import java.util.Map;

/**
 * 표준 prompt 가 예약어 이전 description 으로 심겼을 때 가졌던 본문들의 지문. 그 이름의 배포 행이 아무도
 * 안 고친 표준값인지, 운영자가 고친 것인지를 가른다 — 앞의 것만 기동이 {@code seed} 이름으로 옮긴다.
 *
 * <p>파일은 git 이력에서 한 번 뽑아 얼려 둔 것이다 — 다시 뽑지도 손으로 고치지도 않는다. {@code seed}
 * 이름의 행은 매 기동 덮어쓰므로 앞으로 늘 일이 없다.
 */
final class SeedPromptHistory {

    static final String RESOURCE = "seed/prompt_history.yaml";

    private final Map<String, Map<String, List<String>>> byName;

    private SeedPromptHistory(Map<String, Map<String, List<String>>> byName) {
        this.byName = byName;
    }

    static SeedPromptHistory load() {
        ClassPathResource resource = new ClassPathResource(RESOURCE);
        if (!resource.exists()) {
            return new SeedPromptHistory(Map.of());
        }
        try (InputStream in = resource.getInputStream()) {
            Map<String, Map<String, Map<String, List<String>>>> root = JsonMappers.YAML.readValue(in,
                    new TypeReference<Map<String, Map<String, Map<String, List<String>>>>>() {});
            Map<String, Map<String, List<String>>> prompts = root == null ? null : root.get("prompts");
            return new SeedPromptHistory(prompts == null ? Map.of() : prompts);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to read " + RESOURCE, e);
        }
    }

    // 파일은 얼려 두었다 — 그 뒤 바뀐 prompt 이름은 옛 이름으로 찾는다
    private static final Map<String, String> FORMER_NAMES = Map.of("schema_linking", "table_selector");

    /** 이 본문이 그 (name, description) 으로 심긴 표준값의 어느 판과 같은가. */
    boolean isStock(String promptName, String description, String content) {
        if (content == null) return false;
        String stored = byName.containsKey(promptName) ? promptName : FORMER_NAMES.getOrDefault(promptName, promptName);
        List<String> known = byName.getOrDefault(stored, Map.of()).get(description);
        return known != null && known.contains(fingerprint(content));
    }

    // 줄바꿈 표기와 끝 공백은 저장 경로(DB·text store 분할)마다 갈릴 수 있어 지문에서 뺀다 — 생성 script 와 같은 규칙.
    static String fingerprint(String content) {
        String normalized = content.replace("\r\n", "\n").replace('\r', '\n').stripTrailing();
        return Hashes.sha256Hex(normalized);
    }
}
