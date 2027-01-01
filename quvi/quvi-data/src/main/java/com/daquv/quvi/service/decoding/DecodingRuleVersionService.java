package com.daquv.quvi.service.decoding;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.dto.sl.DiffStatus;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.dto.sl.SlDiffResult.FieldChange;
import com.daquv.quvi.entity.DecodingRule;
import com.daquv.quvi.entity.DecodingRuleKind;
import com.daquv.quvi.entity.DecodingRuleParam;
import com.daquv.quvi.entity.DecodingSite;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.repository.DecodingRuleParamRepository;
import com.daquv.quvi.repository.DecodingRuleRepository;
import com.daquv.quvi.service.columnprofile.ColumnProfileTargets.Location;
import com.daquv.quvi.service.sl.spec.FieldSpec;
import com.daquv.quvi.util.InListChunks;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Decoding Rule 이 version 축에서 하는 일 — fork 복사, version 삭제, diff 투영, diff 반영.
 *
 * <p>diff 항목의 이름은 {@code nodeType|kind|site|} 뒤에 {@code *} 이거나 {@code <소스>:<physicalName>} 이다 — 행 id 는
 * version 마다 달라 짝을 잇지 못하고, semantic 이름은 version 마다 바뀔 수 있다. 반영은 그 이름을 그 version 의 규칙에서
 * targetKey 로 되짚어 한다. target 을 바꾼 규칙은 옛 이름의 DELETED 와 새 이름의 ADDED 로 오른다.
 *
 * <p>계약: merge 는 규칙 하나씩 diff 로 반영한다. Decoding Rule 을 건드리지 않은 branch 의 merge 는 main 의 규칙을 바꾸지
 * 않는다 — 새 main 은 현재 main 의 사본에서 시작하고 diff 에 그 항목이 없다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DecodingRuleVersionService {

    public static final String FIELD_ENABLED = "enabled";
    public static final String FIELD_DESCRIPTION = "description";
    public static final String FIELD_PARAMS = "params";

    private static final String KEY_SEPARATOR = "|";

    /** diff 가 보는 규칙 하나 — params 는 key 순 {@code key=value} 줄이라 줄 단위 diff 가 그대로 선다. */
    public record Snapshot(String enabled, String description, String params) {}

    public static final List<FieldSpec<Snapshot>> DIFF_FIELDS = List.of(
            FieldSpec.readOnly(FIELD_ENABLED, Snapshot::enabled),
            FieldSpec.readOnly(FIELD_DESCRIPTION, Snapshot::description),
            FieldSpec.readOnly(FIELD_PARAMS, Snapshot::params));

    private final DecodingRuleRepository ruleRepository;
    private final DecodingRuleParamRepository paramRepository;

    /**
     * 그 version 의 규칙마다 diff 이름. 빈 조각을 건너뛰는 physicalName 은 한 소스 안에서도 다른 위치끼리 겹칠 수 있다 — 그때만
     * 겹친 이름 뒤에 targetKey 앞 8자를 붙여 가른다(같은 version 안에서 이름이 하나의 규칙을 가리켜야 반영이 선다).
     */
    private static Map<DecodingRule, String> namesOf(List<DecodingRule> rules) {
        Map<String, Long> counts = rules.stream()
                .collect(Collectors.groupingBy(DecodingRuleVersionService::plainName, Collectors.counting()));
        Map<DecodingRule, String> out = new HashMap<>();
        for (DecodingRule rule : rules) {
            String plain = plainName(rule);
            out.put(rule, counts.get(plain) > 1 ? plain + " #" + rule.getTargetKey().substring(0, 8) : plain);
        }
        return out;
    }

    // 소스는 겹칠 때만이 아니라 늘 붙인다 — 이름은 version 마다 따로 지어 두 version 을 잇는다. 겹칠 때만 붙이면 target 을
    // 다른 소스의 같은 이름 column 으로 옮긴 규칙이 양쪽에서 같은 이름이 되어, diff 가 그 이동을 못 보고 merge 가 main 에서
    // 새 target 의 규칙을 찾지 못해 건너뛴다.
    private static String plainName(DecodingRule rule) {
        return String.join(KEY_SEPARATOR, rule.getNodeType().name(), rule.getKind().name(), rule.getSite().name(),
                rule.isAnyTarget() ? DecodingRule.ANY_TARGET
                        : rule.getTargetSourceId() + ":" + Location.of(rule).display());
    }

    /** diff 이름 → 그 version 의 규칙 투영. 코드가 모르는 node 의 행(저장소가 null 로 읽는다)은 뺀다. */
    @Transactional(readOnly = true)
    public Map<String, Snapshot> snapshotForDiff(Long versionId) {
        List<DecodingRule> rules = rulesOf(versionId);
        Map<Long, List<DecodingRuleParam>> params = paramsOf(rules);
        Map<DecodingRule, String> names = namesOf(rules);
        Map<String, Snapshot> out = new LinkedHashMap<>();
        for (DecodingRule rule : rules) {
            out.put(names.get(rule), new Snapshot(String.valueOf(rule.isEnabled()), rule.getDescription(),
                    paramsText(params.getOrDefault(rule.getId(), List.of()))));
        }
        return out;
    }

    /** 원본 version 의 규칙과 설정을 대상 version 으로 옮겨 심는다 — 행은 새 id 를 받는다. */
    @Transactional
    public void forkToScope(Long fromVersionId, Long toVersionId) {
        List<DecodingRule> sources = rulesOf(fromVersionId);
        if (sources.isEmpty()) return;
        Map<Long, List<DecodingRuleParam>> params = paramsOf(sources);
        for (DecodingRule source : sources) {
            DecodingRule copy = ruleRepository.save(copyOf(source, toVersionId));
            copyParams(params.getOrDefault(source.getId(), List.of()), copy.getId());
        }
        log.info("Decoding Rule copied: {} -> {} ({} rules)", fromVersionId, toVersionId, sources.size());
    }

    @Transactional
    public void deleteByScope(Long versionId) {
        // 코드가 모르는 node 의 행도 지운다 — 남기면 version 행을 가리키는 고아가 된다.
        List<DecodingRule> rules = ruleRepository.findByVersionIdOrderByIdAsc(versionId);
        if (rules.isEmpty()) return;
        paramRepository.deleteAll(InListChunks.query(rules.stream().map(DecodingRule::getId).toList(),
                paramRepository::findByRuleIdIn));
        ruleRepository.deleteAll(rules);
    }

    /**
     * diff 항목 하나를 대상 version 에 반영한다. 값은 diff 의 문자열이 아니라 {@code sourceVersionId} 의 같은 이름 행에서
     * 읽고, 대상 version 의 행은 그 행의 targetKey 로 찾는다. 무엇을 옮길지는 항목의 변경 목록이 정한다 — rebase 에서 사람이
     * ours 를 고른 칸은 목록에서 빠져 오고, 그 칸은 대상의 값이 남는다.
     */
    @Transactional
    public void applyDiff(DiffEntry entry, Long targetVersionId, Long sourceVersionId) {
        Optional<Key> key = Key.parse(entry.getName());
        if (key.isEmpty()) {
            log.warn("[DecodingRule] diff 항목의 이름을 읽을 수 없다 — 건너뛴다: name={}", entry.getName());
            return;
        }
        if (entry.getStatus() == DiffStatus.DELETED) {
            byName(targetVersionId, entry.getName()).ifPresent(this::deleteRule);
            return;
        }
        Optional<DecodingRule> source = sourceVersionId == null ? Optional.empty()
                : byName(sourceVersionId, entry.getName());
        if (source.isEmpty()) {
            log.warn("[DecodingRule] diff 원본이 없다 — 건너뛴다: name={}, sourceVersionId={}",
                    entry.getName(), sourceVersionId);
            return;
        }
        Optional<DecodingRule> target = byTargetKey(targetVersionId, key.get(), source.get().getTargetKey());
        if (entry.getStatus() == DiffStatus.ADDED) {
            // 이미 서 있으면 지우고 다시 세우지 않고 덮는다 — Hibernate 는 INSERT 를 DELETE 보다 먼저 내보내
            // 같은 자연키가 잠시 둘이 되어 unique 에 걸린다.
            if (target.isPresent()) {
                apply(Set.of(FIELD_ENABLED, FIELD_DESCRIPTION, FIELD_PARAMS), source.get(), target.get());
            } else {
                DecodingRule created = ruleRepository.save(copyOf(source.get(), targetVersionId));
                copyParams(paramRepository.findByRuleId(source.get().getId()), created.getId());
            }
            return;
        }
        if (target.isEmpty()) {
            log.warn("[DecodingRule] diff 적용 대상이 없다 — 건너뛴다: name={}, target={}, source={}",
                    entry.getName(), targetVersionId, sourceVersionId);
            return;
        }
        apply(entry.getChanges() == null ? Set.of()
                        : entry.getChanges().stream().map(FieldChange::getField).collect(Collectors.toSet()),
                source.get(), target.get());
    }

    private void apply(Set<String> changed, DecodingRule source, DecodingRule target) {
        target.replace((changed.contains(FIELD_ENABLED) ? source : target).isEnabled(),
                (changed.contains(FIELD_DESCRIPTION) ? source : target).getDescription());
        ruleRepository.save(target);
        if (changed.contains(FIELD_PARAMS)) {
            paramRepository.deleteAll(paramRepository.findByRuleId(target.getId()));
            // INSERT 가 DELETE 보다 먼저 나가면 같은 (rule, key) 가 잠시 둘이 된다.
            paramRepository.flush();
            copyParams(paramRepository.findByRuleId(source.getId()), target.getId());
        }
    }

    private record Key(NodeType nodeType, DecodingRuleKind kind, DecodingSite site, String target) {
        // physicalName 에 '|' 가 들어도 앞의 셋만 자르므로 남는다.
        static Optional<Key> parse(String name) {
            if (name == null) return Optional.empty();
            String[] parts = name.split("\\|", 4);
            if (parts.length < 4) return Optional.empty();
            try {
                NodeType nodeType = NodeType.byStoredName(parts[0]);
                if (nodeType == null) return Optional.empty();
                return Optional.of(new Key(nodeType, DecodingRuleKind.valueOf(parts[1]),
                        DecodingSite.valueOf(parts[2]), parts[3]));
            } catch (IllegalArgumentException e) {
                return Optional.empty();
            }
        }
    }

    private Optional<DecodingRule> byName(Long versionId, String name) {
        List<DecodingRule> rules = rulesOf(versionId);
        Map<DecodingRule, String> names = namesOf(rules);
        return rules.stream().filter(r -> name.equals(names.get(r))).findFirst();
    }

    private Optional<DecodingRule> byTargetKey(Long versionId, Key key, String targetKey) {
        return ruleRepository.findByVersionIdAndNodeTypeAndKindAndSiteAndTargetKey(versionId, key.nodeType(),
                key.kind(), key.site(), targetKey);
    }

    private void deleteRule(DecodingRule rule) {
        paramRepository.deleteAll(paramRepository.findByRuleId(rule.getId()));
        ruleRepository.delete(rule);
    }

    private List<DecodingRule> rulesOf(Long versionId) {
        return ruleRepository.findByVersionIdOrderByIdAsc(versionId).stream()
                .filter(r -> r.getNodeType() != null)
                .toList();
    }

    private Map<Long, List<DecodingRuleParam>> paramsOf(List<DecodingRule> rules) {
        if (rules.isEmpty()) return Map.of();
        return InListChunks.query(rules.stream().map(DecodingRule::getId).toList(), paramRepository::findByRuleIdIn)
                .stream().collect(Collectors.groupingBy(DecodingRuleParam::getRuleId));
    }

    private void copyParams(List<DecodingRuleParam> sources, Long targetRuleId) {
        if (sources.isEmpty()) return;
        List<DecodingRuleParam> copies = new ArrayList<>(sources.size());
        for (DecodingRuleParam p : sources) {
            copies.add(DecodingRuleParam.builder()
                    .ruleId(targetRuleId).paramKey(p.getParamKey()).paramValue(p.getParamValue()).build());
        }
        paramRepository.saveAll(copies);
    }

    private static DecodingRule copyOf(DecodingRule source, Long versionId) {
        return DecodingRule.builder()
                .universeId(source.getUniverseId())
                .versionId(versionId)
                .nodeType(source.getNodeType())
                .kind(source.getKind())
                .site(source.getSite())
                .targetSourceId(source.getTargetSourceId())
                .targetDbName(source.getTargetDbName())
                .targetSchemaName(source.getTargetSchemaName())
                .targetTableName(source.getTargetTableName())
                .targetColumnName(source.getTargetColumnName())
                .targetKey(source.getTargetKey())
                .enabled(source.isEnabled())
                .description(source.getDescription())
                .build();
    }

    /** 설정의 key 순 줄 표현 — 설정이 없으면 null(빈 문자열과 갈리면 "없음 ↔ 빈" 이 변경으로 보인다). */
    static String paramsText(List<DecodingRuleParam> params) {
        if (params.isEmpty()) return null;
        return DecodingRuleService.paramMap(params).entrySet().stream()
                .map(e -> e.getKey() + "=" + e.getValue())
                .collect(Collectors.joining("\n"));
    }
}
