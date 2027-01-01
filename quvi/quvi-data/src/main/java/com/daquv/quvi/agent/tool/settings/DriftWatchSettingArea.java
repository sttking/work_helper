package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData.Change;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.sl.drift.DriftRead;
import com.daquv.quvi.service.sl.drift.DriftWatchService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Drift Watch 의 스위치 — Universe 의 켬/끔과 DB Source 마다의 켬/끔. Semantic Layer 화면 Drift 탭의 설정 저장과 같다.
 */
@Component
@RequiredArgsConstructor
public class DriftWatchSettingArea implements SettingArea {

    private final DriftWatchService service;
    private final UniverseScopeGuard scopeGuard;

    @Override
    public String name() {
        return "driftWatch";
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.SEMANTIC_LAYER;
    }

    @Override
    public String summary() {
        return "Drift Watch for this Universe: whether it reads the bound DB Sources on the deployment's schedule, and "
                + "which DB Sources it leaves out.";
    }

    @Override
    public String screen() {
        return "Semantic Layer screen's Drift tab";
    }

    // 탭은 Semantic Layer 화면을 여는 누구나 읽는다 — 쓰기만 Universe Admin·System Admin 이다(고객 DB 를 주기적으로 읽는 결정).
    @Override
    public Set<QuviRole> readers() {
        return QuviRole.CURATION_READERS;
    }

    @Override
    public Set<String> ops() {
        return Set.of(SettingEdit.SET);
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("enabled", "boolean").note("Drift Watch's switch for this Universe."),
                SettingField.of("disabledSources", "array").note("Replaces the whole list of DB Sources left out: "
                        + "universeSourceId values from ListTables area driftWatch. A DB Source not listed is read "
                        + "while Drift Watch is on, including one bound later."));
    }

    @Override
    public Object read(SettingScope scope) {
        Map<String, Object> view = service.view(scope.universeId());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("enabled", view.get("enabled"));
        out.put("periodHours", view.get("periodHours"));
        out.put("lastRunAt", view.get("lastRunAt"));
        List<Map<String, Object>> viewSources = sources(view);
        out.put("openFlags", DriftWatchReading.openCount(view, viewSources));
        List<Map<String, Object>> sources = new ArrayList<>();
        for (Map<String, Object> s : viewSources) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("universeSourceId", s.get("universeSourceId"));
            row.put("label", s.get("label"));
            row.put("enabled", s.get("enabled"));
            row.put("schemas", s.get("schemas"));
            if (DriftWatchReading.reading(s)) {
                row.put("lastRead", Map.of("result", DriftWatchReading.READING));
            } else if (s.get("lastRead") instanceof DriftRead r) {
                Map<String, Object> last = new LinkedHashMap<>();
                last.put("at", r.getAt());
                last.put("result", r.getResult());
                last.put("tablesRead", r.getTablesRead());
                if (r.getReason() != null) {
                    last.put("reason", r.getReason());
                }
                row.put("lastRead", last);
            }
            sources.add(row);
        }
        out.put("sources", sources);
        return out;
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        if (edit.id() != null) {
            throw SettingRefusal.invalid("driftWatch is one settings block; set takes no id.");
        }
        Map<String, Object> view = service.view(scope.universeId());
        boolean enabledNow = Boolean.TRUE.equals(view.get("enabled"));
        Map<Long, String> labels = new LinkedHashMap<>();
        Set<Long> offNow = new TreeSet<>();
        for (Map<String, Object> s : sources(view)) {
            Long id = ((Number) s.get("universeSourceId")).longValue();
            labels.put(id, String.valueOf(s.get("label")));
            if (!Boolean.TRUE.equals(s.get("enabled"))) {
                offNow.add(id);
            }
        }
        boolean enabled = edit.has("enabled") ? bool(edit) : enabledNow;
        Set<Long> off = edit.has("disabledSources") ? sourceIds(edit.value("disabledSources"), labels) : offNow;

        List<Change> changes = new ArrayList<>();
        if (enabled != enabledNow) {
            changes.add(Change.named("enabled", Said.of("item.driftWatch.enabled"), enabledNow, enabled));
        }
        if (!off.equals(offNow)) {
            changes.add(Change.of("disabledSources", names(offNow, labels), names(off, labels)));
        }
        return SettingPlan.of(Said.of("value.driftWatch"), changes).effect(Said.all(Said.of("effect.universeNow"),
                enabled ? Said.of("effect.driftWatch.on", "hours", view.get("periodHours")) : null));
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        Long universeId = scope.universeId();
        scopeGuard.requireUniverse(universeId);
        Map<String, Object> view = service.view(universeId);
        Map<Long, String> labels = new LinkedHashMap<>();
        List<Long> offNow = new ArrayList<>();
        for (Map<String, Object> s : sources(view)) {
            Long id = ((Number) s.get("universeSourceId")).longValue();
            labels.put(id, String.valueOf(s.get("label")));
            if (!Boolean.TRUE.equals(s.get("enabled"))) {
                offNow.add(id);
            }
        }
        // 저장은 켬/끔과 뺀 목록을 함께 쓴다 — 주지 않은 쪽은 지금 값으로 채워야 다른 쪽이 지워지지 않는다.
        boolean enabled = edit.has("enabled") ? bool(edit) : Boolean.TRUE.equals(view.get("enabled"));
        Collection<Long> off = edit.has("disabledSources") ? sourceIds(edit.value("disabledSources"), labels) : offNow;
        service.saveSettings(universeId, enabled, off);
        return read(scope);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> sources(Map<String, Object> view) {
        Object s = view.get("sources");
        return s instanceof List<?> list ? (List<Map<String, Object>>) list : List.of();
    }

    private static boolean bool(SettingEdit edit) {
        if (!(edit.value("enabled") instanceof Boolean b)) {
            throw SettingRefusal.invalid("enabled is true or false.");
        }
        return b;
    }

    // 서비스는 묶이지 않은 id 를 조용히 버린다 — 카드가 그렇게 버려질 값을 보이지 않도록 여기서 거절한다.
    private static Set<Long> sourceIds(Object value, Map<Long, String> labels) {
        if (!(value instanceof Collection<?> list)) {
            throw SettingRefusal.invalid("disabledSources is an array of universeSourceId values ([] reads every "
                    + "DB Source).");
        }
        Set<Long> out = new TreeSet<>();
        for (Object o : list) {
            Long id = o instanceof Number n && n.doubleValue() == Math.rint(n.doubleValue()) ? n.longValue() : null;
            if (id == null || !labels.containsKey(id)) {
                throw SettingRefusal.invalid("No DB Source bound to this Universe has universeSourceId " + o
                        + ". Bound: " + labels + ".");
            }
            out.add(id);
        }
        return out;
    }

    private static List<String> names(Set<Long> ids, Map<Long, String> labels) {
        return ids.stream().map(id -> labels.get(id) + " (" + id + ")").toList();
    }
}
