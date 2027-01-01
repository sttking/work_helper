package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.universe.UniverseSourceDto;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.sql.mask.MaskPolicyFallbackService;
import com.daquv.quvi.service.sql.mask.MaskPolicyName;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * DB Source 자리마다의 Fallback Policy Name — Semantic Layer 화면의 그 칸과 같은 service 로 쓴다. Version 의 값이 아니다: 대화의
 * Version 은 Universe 를 찾는 데만 쓴다.
 */
@Component
@RequiredArgsConstructor
public class MaskPolicyFallbackSettingArea implements SettingArea {

    static final String NAME = "name";

    private final MaskPolicyFallbackService service;
    private final UniverseSourceViewService sourceViews;
    private final UniverseScopeGuard scopeGuard;

    @Override
    public String name() {
        return "maskPolicyFallback";
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.SEMANTIC_LAYER;
    }

    @Override
    public String summary() {
        return "The Fallback Policy Name of each DB Source of this Universe: the masking policy name an API response "
                + "carries for a result column that mixes columns of different policies. update with the "
                + "universeSourceId as id.";
    }

    @Override
    public String screen() {
        return "Semantic Layer screen (Fallback Policy Name)";
    }

    @Override
    public Set<QuviRole> readers() {
        return QuviRole.CURATION_READERS;
    }

    // Semantic Layer 화면의 쓰기 문 그대로다 — Version 의 값이 아니라 Branch 쓰기 판정(Editor)은 걸리지 않는다.
    @Override
    public Set<QuviRole> editors() {
        return QuviRole.CURATORS;
    }

    @Override
    public Set<String> ops() {
        return Set.of(SettingEdit.UPDATE);
    }

    @Override
    public List<SettingField> fields() {
        return List.of(SettingField.of(NAME, "string").note("Free text the customer chose; empty or null clears it, "
                + "so the column's first policy name in the SQL is carried instead"));
    }

    @Override
    public Object read(SettingScope scope) {
        Map<Long, String> labels = labels(scope);
        return service.readForVersion(requireVersion(scope)).stream().map(row -> {
            Map<String, Object> out = new LinkedHashMap<>();
            Object id = row.get("universeSourceId");
            out.put("id", String.valueOf(id));
            out.put("label", labels.get(id instanceof Number n ? n.longValue() : null));
            out.put(NAME, row.get("name"));
            return out;
        }).toList();
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        Long id = bindingId(edit);
        Long versionId = requireVersion(scope);
        Map<String, Object> bound = service.readForVersion(versionId).stream()
                .filter(row -> id.equals(row.get("universeSourceId") instanceof Number n ? n.longValue() : null))
                .findFirst().orElseThrow(() -> SettingRefusal.invalid("No DB Source of this Universe has "
                        + "universeSourceId " + id + ". Bound: " + labels(scope) + ". Nothing was changed."));
        String next = normalized(edit);
        String now = (String) bound.get("name");
        List<ConfirmRequiredData.Change> changes = Objects.equals(now, next) ? List.of()
                : List.of(ConfirmRequiredData.Change.named(NAME, Said.of("item.maskPolicyFallback.name"), shown(now),
                shown(next)));
        return SettingPlan.of(labels(scope).getOrDefault(id, "#" + id), changes)
                .effect(Said.of("effect.maskPolicyFallback"));
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        Long versionId = requireVersion(scope);
        scopeGuard.requireVersion(versionId);
        Long id = bindingId(edit);
        Map<String, Object> out = new HashMap<>();
        out.put("id", String.valueOf(id));
        out.put(NAME, service.writeForVersion(versionId, id, edit.text(NAME)));
        return out;
    }

    private Map<Long, String> labels(SettingScope scope) {
        Map<Long, String> labels = new LinkedHashMap<>();
        for (UniverseSourceDto s : sourceViews.dbSourcesOf(scope.universeId())) {
            labels.put(s.getUniverseSourceId(), s.getLabel());
        }
        return labels;
    }

    private static Long requireVersion(SettingScope scope) {
        if (scope.versionId() == null) {
            throw SettingRefusal.invalid("This conversation stands on no Version, so its Universe's DB Sources are "
                    + "not known. Nothing was changed.");
        }
        return scope.versionId();
    }

    private static Long bindingId(SettingEdit edit) {
        String id = edit.id();
        if (id == null || id.isBlank()) {
            throw SettingRefusal.missing("update takes a universeSourceId as id — an id ListTables returned for area "
                    + "maskPolicyFallback. Nothing was changed.");
        }
        try {
            return Long.valueOf(id.strip());
        } catch (NumberFormatException e) {
            throw SettingRefusal.notFound("DB Source of this Universe", id);
        }
    }

    private static String normalized(SettingEdit edit) {
        if (!edit.has(NAME)) {
            throw SettingRefusal.missing("update takes name (empty or null clears it). Nothing was changed.");
        }
        try {
            String name = MaskPolicyName.normalize(edit.text(NAME) == null ? "" : edit.text(NAME));
            return name.isEmpty() ? null : name;
        } catch (IllegalArgumentException e) {
            throw SettingRefusal.invalid(e.getMessage() + " Nothing was changed.");
        }
    }

    private static CardValue shown(String name) {
        return name == null ? CardValue.word("value.maskPolicyFallback.none") : CardValue.of(name);
    }
}
