package com.daquv.quvi.config.bootstrap;

import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 제품 표준값 manifest({@code seed/prompts.yaml}·{@code seed/tools.yaml}·{@code seed/response_formats.yaml})의 읽기 전용
 * 목록. 기동 맞추기({@link SeedLoader})와 런타임이 같은 해석을 읽는다.
 */
@Slf4j
public final class SeedManifest {

    static final String PROMPTS_MANIFEST = "seed/prompts.yaml";
    static final String TOOLS_MANIFEST = "seed/tools.yaml";
    static final String RFS_MANIFEST = "seed/response_formats.yaml";

    private SeedManifest() {
    }

    static List<PromptEntry> promptEntries() {
        PromptManifest manifest = manifest(PROMPTS_MANIFEST, PromptManifest.class);
        if (manifest == null || manifest.prompts == null) return List.of();
        return manifest.prompts.stream().filter(e -> e.name != null && !e.name.isBlank()).toList();
    }

    static List<ResponseFormatEntry> responseFormatEntries() {
        ResponseFormatManifest manifest = manifest(RFS_MANIFEST, ResponseFormatManifest.class);
        if (manifest == null || manifest.responseFormats == null) return List.of();
        return manifest.responseFormats.stream().filter(e -> e.name != null && !e.name.isBlank()).toList();
    }

    public static Optional<String> readSeededResponseFormatSchema(String name) {
        return responseFormatEntries().stream()
                .filter(e -> e.name.equals(name))
                .map(e -> e.schema)
                .findFirst();
    }

    /** seed manifest 의 response format 이름 집합 — 제품 소유 판정({@link SeedOwnership})이 읽는다. */
    public static Set<String> readSeededResponseFormatNames() {
        Set<String> names = new LinkedHashSet<>();
        for (ResponseFormatEntry entry : responseFormatEntries()) {
            names.add(entry.name);
        }
        return names;
    }

    /**
     * seed manifest(`seed/tools.yaml`)에 정의된 tool 이름 집합.
     * 기동 정합성 검사({@code NativeToolContractValidator})가 name-contract 대조에 재사용한다 —
     * manifest 경로/파서를 기동 맞추기와 단일 출처로 공유해 drift 를 막는다.
     */
    public static Set<String> readSeededToolNames() {
        Set<String> names = new LinkedHashSet<>();
        for (ToolEntry entry : toolEntries()) {
            names.add(entry.name);
        }
        return names;
    }

    /**
     * seed manifest 의 tool 이름 → parameters JSON 원문.
     * 조립 시점에 배포 행의 빠진 인자를 메꾸는 쪽이 읽는다 — manifest 경로·파서를 여기 하나로 두어
     * 같은 yaml 을 두 번 해석하지 않게 한다.
     */
    public static Map<String, String> readSeededToolParameters() {
        Map<String, String> byName = new LinkedHashMap<>();
        for (ToolEntry entry : toolEntries()) {
            if (entry.parameters != null) {
                byName.put(entry.name, entry.parameters);
            }
        }
        return byName;
    }

    /**
     * seed manifest 의 tool 이름 → description 원문. 배포 행은 매 기동 이 값으로 맞춰지므로, 이 문장을 전제로 삼는 쪽(정방향 MCP 의
     * revision 별 설명 바꾸기)이 기동 때 대조한다.
     */
    public static Map<String, String> readSeededToolDescriptions() {
        Map<String, String> byName = new LinkedHashMap<>();
        for (ToolEntry entry : toolEntries()) {
            if (entry.description != null) {
                byName.put(entry.name, entry.description);
            }
        }
        return byName;
    }

    /**
     * seed manifest 의 tool 이름 → 이름만 실릴 때(Deferred) 그 이름이 묶여 보이는 머리. 선언하지 않은
     * 도구는 키가 없다(머리 없는 줄에 선다). 표시용일 뿐 무엇도 잠그거나 열지 않는다.
     */
    public static Map<String, String> readSeededToolGroups() {
        Map<String, String> byName = new LinkedHashMap<>();
        for (ToolEntry entry : toolEntries()) {
            if (entry.group != null && !entry.group.isBlank()) {
                byName.put(entry.name, entry.group.trim());
            }
        }
        return byName;
    }

    /**
     * seed manifest 의 group 이름 → 그 묶음이 답하는 질문 한 문장({@code groups[].when}). 문장이 없는 group 은
     * 키가 없다(머리만 선다). 표시용이다.
     */
    public static Map<String, String> readSeededToolGroupWhens() {
        ToolManifest manifest = manifest(TOOLS_MANIFEST, ToolManifest.class);
        if (manifest == null || manifest.groups == null) {
            return Map.of();
        }
        Map<String, String> byGroup = new LinkedHashMap<>();
        for (GroupEntry entry : manifest.groups) {
            if (entry.name != null && !entry.name.isBlank() && entry.when != null && !entry.when.isBlank()) {
                byGroup.put(entry.name.trim(), entry.when.trim());
            }
        }
        return byGroup;
    }

    /**
     * seed manifest 의 tool 이름 → 그 도구가 Resident 인 node type 이름들. 선언하지 않은 도구는 키가
     * 없다 — 도구가 많은 node 에서 Deferred 다. 값은 manifest 표기 그대로이고 해석은 호출자가 한다.
     */
    public static Map<String, List<String>> readSeededToolResidency() {
        Map<String, List<String>> byName = new LinkedHashMap<>();
        for (ToolEntry entry : toolEntries()) {
            if (entry.residentIn != null && !entry.residentIn.isEmpty()) {
                byName.put(entry.name, List.copyOf(entry.residentIn));
            }
        }
        return byName;
    }

    /**
     * seed manifest 의 tool 이름 → 그 도구가 서면 함께 서는 도구 이름들({@code standsWith}). 선언하지 않은 도구는 키가
     * 없다. 값은 manifest 표기 그대로다.
     */
    public static Map<String, List<String>> readSeededToolCompanions() {
        Map<String, List<String>> byName = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (ToolEntry entry : toolEntries()) {
            if (entry.standsWith != null && !entry.standsWith.isEmpty()) {
                byName.put(entry.name, List.copyOf(entry.standsWith));
            }
        }
        return byName;
    }

    /**
     * seed manifest 의 tool 이름 → MCP {@code annotations}(readOnlyHint 등). 선언하지 않은 도구는 키가 없다. 이름은 대소문자를
     * 가리지 않는다.
     */
    public static Map<String, Map<String, Boolean>> readSeededToolAnnotations() {
        Map<String, Map<String, Boolean>> byName = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (ToolEntry entry : toolEntries()) {
            if (entry.annotations != null && !entry.annotations.isEmpty()) {
                byName.put(entry.name, Map.copyOf(entry.annotations));
            }
        }
        return byName;
    }

    /**
     * seed manifest 의 tool 이름 → MCP {@code outputSchema} JSON 원문. 선언하지 않은 도구는 키가 없다 — 그 도구의 결과에는
     * {@code structuredContent} 가 실리지 않는다. 이름은 대소문자를 가리지 않는다.
     */
    public static Map<String, String> readSeededToolOutputSchemas() {
        Map<String, String> byName = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (ToolEntry entry : toolEntries()) {
            if (entry.outputSchema != null && !entry.outputSchema.isBlank()) {
                byName.put(entry.name, entry.outputSchema);
            }
        }
        return byName;
    }

    /**
     * 결과가 사람이 정할 카드일 수 있는 도구의 이름 — {@code asksPerson: true}. 이름은 대소문자를 가리지 않는다.
     */
    public static Set<String> readSeededToolsAskingPerson() {
        Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (ToolEntry entry : toolEntries()) {
            if (Boolean.TRUE.equals(entry.asksPerson)) {
                names.add(entry.name);
            }
        }
        return names;
    }

    static List<ToolEntry> toolEntries() {
        ToolManifest manifest = manifest(TOOLS_MANIFEST, ToolManifest.class);
        if (manifest == null || manifest.tools == null) {
            return List.of();
        }
        return manifest.tools.stream()
                .filter(entry -> entry.name != null && !entry.name.isBlank())
                .toList();
    }

    /**
     * seed manifest 의 tool 이름 → 기본 배선에서 그 도구가 붙는 node type 이름들. 선언하지 않은 도구는
     * 키가 없다 — 기본으로 어디에도 안 붙는다. 값은 manifest 표기 그대로이고 해석은 호출자가 한다.
     */
    public static Map<String, List<String>> readSeededToolDefaults() {
        Map<String, List<String>> byName = new LinkedHashMap<>();
        for (ToolEntry entry : toolEntries()) {
            if (entry.defaultIn != null && !entry.defaultIn.isEmpty()) {
                byName.put(entry.name, List.copyOf(entry.defaultIn));
            }
        }
        return byName;
    }

    /**
     * seed manifest 의 tool 이름 → 그 도구를 끌 수 없는 node type 이름들({@code requiredIn}). 선언하지 않은 도구는 키가
     * 없다. 값은 manifest 표기 그대로이고 해석은 호출자가 한다.
     */
    public static Map<String, List<String>> readSeededToolRequirements() {
        Map<String, List<String>> byName = new LinkedHashMap<>();
        for (ToolEntry entry : toolEntries()) {
            if (entry.requiredIn != null && !entry.requiredIn.isEmpty()) {
                byName.put(entry.name, List.copyOf(entry.requiredIn));
            }
        }
        return byName;
    }

    /** 기동이 {@code seed} 이름으로 옮기는 표준 prompt 의 옛 키 — {@code 이름 + "\n" + 옛 description}. */
    static Set<String> readSeededLegacyPromptKeys() {
        Set<String> keys = new HashSet<>();
        for (PromptEntry entry : promptEntries()) {
            String legacy = SeedOwnership.legacyDescriptionOf(entry.description);
            if (legacy != null) keys.add(entry.name + "\n" + legacy);
        }
        return keys;
    }

    /** seed manifest 의 옛 도구 이름 → 지금 이름(대소문자 무시). */
    public static Map<String, String> readSeededFormerNames() {
        Map<String, String> byFormer = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (ToolEntry entry : toolEntries()) {
            if (entry.formerNames == null) continue;
            for (String former : entry.formerNames) {
                if (former != null && !former.isBlank()) byFormer.put(former.trim(), entry.name);
            }
        }
        return byFormer;
    }

    /** seed manifest 의 옛 도구 이름 → 그 도구에서 갈라져 나온 지금 도구들(대소문자 무시) — 개명된 쪽은 formerNames 가 든다. */
    public static Map<String, List<String>> readSeededSplitTools() {
        Map<String, List<String>> byFormer = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (ToolEntry entry : toolEntries()) {
            if (entry.splitFrom == null) continue;
            for (String former : entry.splitFrom) {
                if (former != null && !former.isBlank()) {
                    byFormer.computeIfAbsent(former.trim(), unused -> new ArrayList<>()).add(entry.name);
                }
            }
        }
        return byFormer;
    }

    /** 하나였다가 system·user 둘로 나뉜 표준 prompt 의 이름 → 나누기 전의 description. */
    public static Map<String, String> readSplitPrompts() {
        Map<String, String> byName = new LinkedHashMap<>();
        for (PromptEntry entry : promptEntries()) {
            if (entry.splitFrom != null && !entry.splitFrom.isBlank()) byName.putIfAbsent(entry.name, entry.splitFrom.trim());
        }
        return byName;
    }

    /** seed manifest 의 tool 이름 → 설정 화면의 묶음 머리. 선언하지 않은 도구는 키가 없다. */
    public static Map<String, String> readSeededToolCategories() {
        Map<String, String> byName = new LinkedHashMap<>();
        for (ToolEntry entry : toolEntries()) {
            if (entry.category != null && !entry.category.isBlank()) {
                byName.put(entry.name, entry.category.trim());
            }
        }
        return byName;
    }

    // classpath 는 JVM 수명 동안 바뀌지 않는다 — 한 번만 읽는다. 기동 맞추기가 version 마다 여러 번 묻고, tools.yaml
    // 하나를 해석하는 데 수 ms·수 MB 가 든다. 함정: 돌려준 DTO 는 공유 인스턴스라 호출자가 고치면 안 된다.
    private static final Map<String, Object> MANIFESTS = new ConcurrentHashMap<>();
    private static final Map<String, String> RESOURCES = new ConcurrentHashMap<>();

    private static <T> T manifest(String classpathLocation, Class<T> type) {
        return type.cast(MANIFESTS.computeIfAbsent(classpathLocation, location -> parseManifest(location, type)));
    }

    private static <T> T parseManifest(String classpathLocation, Class<T> type) {
        ClassPathResource resource = new ClassPathResource(classpathLocation);
        if (!resource.exists()) {
            log.warn("SeedManifest: manifest not found on classpath: {}", classpathLocation);
            return null;
        }
        try (InputStream in = resource.getInputStream()) {
            return JsonMappers.YAML.readValue(in, type);
        } catch (Exception e) {
            log.error("SeedManifest: failed to parse manifest {} — {}", classpathLocation, e.toString());
            throw new IllegalStateException("Failed to parse seed manifest: " + classpathLocation, e);
        }
    }

    static String readClasspath(String location) {
        return RESOURCES.computeIfAbsent(location, SeedManifest::loadClasspath);
    }

    private static String loadClasspath(String location) {
        ClassPathResource resource = new ClassPathResource(location);
        if (!resource.exists()) {
            log.warn("SeedManifest: classpath resource not found: {}", location);
            return null;
        }
        try (InputStream in = resource.getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.error("SeedManifest: failed to read {} — {}", location, e.toString());
            throw new IllegalStateException("Failed to read seed resource: " + location, e);
        }
    }

    // ── Manifest DTOs (Jackson YAML 매핑) ──

    static class PromptManifest {
        public List<PromptEntry> prompts;
    }

    static class PromptEntry {
        public String name;
        // 빠졌거나 null 이면 "" — 해석할 때 맞춰 둔다. 읽는 쪽이 캐시된 공유 인스턴스에 써 넣지 않게 하려는 것이다.
        @JsonSetter(nulls = Nulls.AS_EMPTY)
        public String description = "";
        public String file;
        public List<String> agentTypes;
        public String splitFrom;
    }

    static class ToolManifest {
        public List<GroupEntry> groups;
        public List<ToolEntry> tools;
    }

    static class GroupEntry {
        public String name;
        public String when;
    }

    /**
     * {@code defaultIn}·{@code requiredIn}·{@code category}·{@code group}·{@code residentIn}·{@code standsWith}·{@code annotations}·
     * {@code outputSchema}·{@code asksPerson} 은 여기서 읽고 quvi_tool 에는 싣지 않는다 — 런타임이 manifest 를
     * 직접 읽는다. 컬럼으로 두면 seed 가 insert-if-absent 라 이미 배포된 환경에서만 조용히 옛 값이 남는데,
     * 릴리스에 고정된 값에 그 비대칭은 곧 버그다.
     */
    static class ToolEntry {
        public String name;
        public String description;
        public String parameters;
        public List<String> defaultIn;
        public List<String> requiredIn;
        public String category;
        public String group;
        public List<String> residentIn;
        public List<String> formerNames;
        public List<String> splitFrom;
        public List<String> standsWith;
        public Map<String, Boolean> annotations;
        public String outputSchema;
        public Boolean asksPerson;
    }

    static class ResponseFormatManifest {
        @JsonProperty("response_formats")
        public List<ResponseFormatEntry> responseFormats;
    }

    static class ResponseFormatEntry {
        public String name;
        public String description;
        public String schema;
        public List<String> agentTypes;
    }

}
