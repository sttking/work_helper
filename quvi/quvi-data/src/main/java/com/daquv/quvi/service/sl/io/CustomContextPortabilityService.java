package com.daquv.quvi.service.sl.io;

import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.repository.AgentCustomContextRepository;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.agentcustomcontext.CustomContextScope;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static com.daquv.quvi.service.sl.SlPayloadFields.importedString;

/**
 * export/import 의 custom context 행 — SL scope 의 {@value #SEMANTIC_CONTEXTS_KEY}(Semantic Context)와 Global scope 의
 * {@value #CUSTOM_CONTEXTS_KEY}(그 밖의 Universe 소유 항목)가 같은 행 모양과 같은 반영 규칙을 쓴다. 한 항목은 둘 중 한 블록으로만
 * 나간다 — 둘 다 실으면 ALL import 가 같은 행을 두 번 덮는다.
 */
@Service
@RequiredArgsConstructor
public class CustomContextPortabilityService {

    public static final String SEMANTIC_CONTEXTS_KEY = "semanticContexts";
    public static final String CUSTOM_CONTEXTS_KEY = "customContexts";

    private final AgentCustomContextService agentCustomContextService;
    private final AgentCustomContextRepository agentCustomContextRepository;
    private final SemanticContexts semanticContexts;

    public record Counts(int updated, int added, int skipped) {

        public static final Counts NONE = new Counts(0, 0, 0);
    }

    /**
     * universe 소유만 나간다 — 개인 소유는 version 축 밖이라 export 가 가리킬 좌표가 없다.
     *
     * @param semanticContext true 면 Semantic Context 만, false 면 그 밖의 항목만
     */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> export(Long versionId, boolean semanticContext) {
        Set<String> semanticTitles = semanticContexts.list(versionId).stream()
                .map(AgentCustomContext::getTitle).collect(Collectors.toSet());
        List<Map<String, Object>> items = new ArrayList<>();
        for (AgentCustomContextService.ItemSnapshot item : agentCustomContextService.snapshotForDiff(versionId)) {
            if (semanticTitles.contains(item.title()) != semanticContext) continue;
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("ownerKey", item.ownerKey());
            r.put("title", item.title());
            // 이 version 에 없는 Semantic Context 를 import 가 세울 때 쓴다 — 기존 행에는 반영하지 않는다(종류는 생성 시점에만 정해진다).
            r.put("kind", item.kind() != null ? item.kind().name() : null);
            r.put("status", AgentCustomContextService.statusValue(item.active()));
            r.put("body", item.body());
            r.put("when", item.description());
            r.put("pipelineTypes", item.agentTypes());
            r.put("nodes", item.nodes());
            items.add(r);
        }
        return items;
    }

    /**
     * 매칭 identity 는 {@code (ownerKey, title)}. 매칭되는 행에는 본문·활성 상태·적용 조건·실릴 자리를 반영한다.
     *
     * <p>매칭이 없으면 Semantic Context 만 새로 세운다 — 그것은 Semantic Layer 와 인용으로 묶여 같은 파일로 오가는
     * 정의라, 없으면 들여온 설명의 인용이 깨진다. 그 밖의 custom context 는 prompt/tool/RF 처럼 건너뛰고 경고에 남긴다 —
     * 다른 배포에서 온 파일 하나가 그 배포의 운영 지시를 새로 심지 않게.
     *
     * @param semanticOnly true(SL scope)면 실릴 자리가 Semantic Context 가 아닌 행은 매칭도 보지 않고 건너뛰고, 받는 쪽의
     *                     같은 이름 항목이 Semantic Context 가 아니어도 건너뛴다 — SL 로 들이는 파일이 받는 쪽의 다른 agent
     *                     지시를 덮지 않게(SL-I57)
     * @param warnings     항목별 경고가 이 목록 끝에 붙는다
     */
    @Transactional
    public Counts merge(Long versionId, List<Map<String, Object>> incoming, String key, boolean semanticOnly,
                        List<String> warnings) {
        if (incoming == null) {
            return Counts.NONE;
        }
        Set<String> otherTitles = semanticOnly ? otherTitleKeys(versionId) : Set.of();
        int updated = 0, added = 0, skipped = 0;
        for (Map<String, Object> ir : incoming) {
            String title = importedString(ir, "title", key);
            String ownerKey = importedString(ir, "ownerKey", key);
            if (title == null || ownerKey == null) continue;

            String contextEntry = "규칙 '" + title + "' (owner: " + ownerKey + ")";
            String statusValue = importedString(ir, "status", contextEntry);
            Boolean active = statusValue == null ? null : "ACTIVE".equals(statusValue);
            String when = importedString(ir, "when", contextEntry);
            String agentTypes = importedString(ir, "pipelineTypes", contextEntry);
            String nodes = importedString(ir, "nodes", contextEntry);
            String body = importedString(ir, "body", contextEntry);
            if (semanticOnly && !isSemanticContext(ownerKey, agentTypes, nodes)) {
                skipped++;
                warnings.add(contextEntry + " 는 Semantic Context 가 아니라 Semantic Layer 로 들이지 않았습니다"
                        + " — Global 로 가져올 것");
                continue;
            }
            // 파일 행만 보면 같은 이름의 다른 agent 지시가 덮이고 SQL_AGENT 로 옮겨진다 — importItem 이 실릴 자리까지 반영한다.
            if (semanticOnly && otherTitles.contains(AgentCustomContextService.titleKey(title))) {
                skipped++;
                warnings.add(contextEntry + " 는 이 version 에서 Semantic Context 가 아닌 항목의 이름이라 반영하지 않았습니다");
                continue;
            }
            AgentCustomContextService.ImportOutcome outcome = agentCustomContextService.importItem(
                    ownerKey, title, body, active, when, agentTypes, nodes, versionId);
            if (outcome.matched()) {
                if (outcome.refused() == null) {
                    updated++;
                    warnDeselected(contextEntry, outcome.deselected(), warnings);
                } else {
                    skipped++;
                    warnings.add(contextEntry + " 를 반영하지 않았습니다 — " + outcome.refused());
                }
                continue;
            }
            String unknownType = AgentCustomContextService.unknownAgentTypeRefusal(agentTypes);
            if (unknownType != null) {
                skipped++;
                warnings.add(contextEntry + " 를 세우지 않았습니다 — " + unknownType);
                continue;
            }
            CustomContextScope scope = AgentCustomContextService.importedScope(agentTypes, nodes);
            if (!isSemanticContext(ownerKey, scope)) {
                skipped++;
                warnings.add(contextEntry + " 에 매칭되는 규칙이 없습니다");
                continue;
            }
            AgentCustomContextService.ImportCreation created = agentCustomContextService.importMissingSemanticContext(
                    title, importedKind(importedString(ir, "kind", contextEntry), when), body,
                    Boolean.TRUE.equals(active), when, scope, versionId);
            if (created.refused() == null) {
                added++;
                warnDeselected("Semantic Context '" + title + "'", created.deselected(), warnings);
            } else {
                skipped++;
                warnings.add("Semantic Context '" + title + "' 를 새로 세우지 않았습니다 — " + created.refused());
            }
        }
        return new Counts(updated, added, skipped);
    }

    // 켜진 채 들어온 memory 는 같은 node 의 켜진 memory 를 끈다 — 파일에 없는 변경이라 무엇이 꺼졌는지 경고로 남긴다.
    private static void warnDeselected(String entry, List<String> deselected, List<String> warnings) {
        if (!deselected.isEmpty()) {
            warnings.add(entry + " 를 켜서 같은 Node 의 Memory 를 껐습니다: " + String.join(", ", deselected)
                    + " — Memory 는 Node 마다 하나만 켜집니다");
        }
    }

    // importItem 의 매칭과 같은 이름 비교(titleKey)다 — 다르게 비교하면 대소문자만 다른 행이 이 검사를 지나 매칭된다.
    private Set<String> otherTitleKeys(Long versionId) {
        Set<String> semantic = semanticContexts.list(versionId).stream()
                .map(c -> AgentCustomContextService.titleKey(c.getTitle())).collect(Collectors.toSet());
        return agentCustomContextRepository.findByVersionIdAndOwnerTypeOrderByPriorityAscIdAsc(
                        versionId, AgentCustomContextOwnerType.UNIVERSE).stream()
                .map(c -> AgentCustomContextService.titleKey(c.getTitle()))
                .filter(t -> !semantic.contains(t))
                .collect(Collectors.toSet());
    }

    private static boolean isSemanticContext(String ownerKey, String agentTypes, String nodes) {
        return AgentCustomContextService.unknownAgentTypeRefusal(agentTypes) == null
                && isSemanticContext(ownerKey, AgentCustomContextService.importedScope(agentTypes, nodes));
    }

    private static boolean isSemanticContext(String ownerKey, CustomContextScope scope) {
        return AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY.equals(ownerKey)
                && SemanticContexts.isItem(AgentCustomContextOwnerType.UNIVERSE, scope);
    }

    // kind 가 없던 시절의 export 는 적용 조건으로 가른다 — skill 만 적용 조건을 갖고, skill 은 그것 없이 등록되지 않는다.
    private static AgentCustomContextKind importedKind(String kind, String when) {
        if (kind != null) {
            try {
                return AgentCustomContextKind.valueOf(kind);
            } catch (IllegalArgumentException ignored) {
                // 모르는 값은 아래 추론으로 떨어진다.
            }
        }
        return when != null && !when.isBlank() ? AgentCustomContextKind.SKILL : AgentCustomContextKind.MEMORY;
    }
}
