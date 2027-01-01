package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.queryguard.QueryGuardConnectionSettingService;
import com.daquv.quvi.service.queryguard.QueryGuardRuleService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.universe.UniverseService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Query Guard 화면 Pool 탭의 차단 기준 — 이 Universe 가 묶은 DB Source 마다 차단 임계와 차단을 시작하는 Safe Pool 크기.
 * 차단 임계는 판정마다 기록될 뿐 PASS·BLOCK 을 바꾸지 않는다 — 판정은 Verdict 가 정한다.
 */
@Component
public class QueryGuardSettingArea implements SettingArea {

    static final String NAME = "queryGuard";
    static final String THRESHOLD = "similarityBlockThreshold";
    static final String MIN_POOL = "minSafePoolSize";
    static final String PARSE_RULE = "parseRule";
    static final String CONDITION = "condition";

    // Query Guard 가 꺼진 배포에는 service 가 없다 — enabled() 가 거짓이라 영역도 서지 않는다.
    private final ObjectProvider<QueryGuardConnectionSettingService> service;
    private final UniverseService universes;
    private final UniverseScopeGuard scopeGuard;
    private final DbSourceService dbSources;
    private final boolean enabled;

    public QueryGuardSettingArea(ObjectProvider<QueryGuardConnectionSettingService> service, UniverseService universes,
                                 UniverseScopeGuard scopeGuard, DbSourceService dbSources,
                                 @Value("${quvi.query-guard.enabled:false}") boolean enabled) {
        this.service = service;
        this.universes = universes;
        this.scopeGuard = scopeGuard;
        this.dbSources = dbSources;
        this.enabled = enabled;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public String summary() {
        return "Query Guard's block threshold (recorded beside each Verdict, not what decides it) and the Safe Pool "
                + "size it starts blocking from, per DB Source bound to this Universe. Each row's dbConnectionId is the "
                + "row id and the dbConnectionId every view and button of this area takes.";
    }

    @Override
    public String screen() {
        return "Query Guard screen's Pool tab";
    }

    @Override
    public boolean enabled() {
        return enabled;
    }

    @Override
    public Set<String> ops() {
        return Set.of(SettingEdit.UPDATE);
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of(THRESHOLD, "number").note("0 to 1, this DB Source's own block threshold. It is "
                        + "recorded beside each Verdict but does not change PASS or BLOCK: the wlknn Verdict decides by "
                        + "whether the nearest slow or the nearest fast SQL is closer, or blocks when nothing is "
                        + "familiar. null clears it back to the deployment default in defaults"),
                SettingField.of(MIN_POOL, "integer").note("0 or more, the Safe Pool size this DB Source needs before "
                        + "Query Guard blocks; 0 judges as soon as the pool holds one neighbour; null clears it back to "
                        + "the deployment default in defaults"));
    }

    @Override
    public Map<String, String> tests() {
        return Map.of(PARSE_RULE, "Reads one Guard Rule condition (values.condition) the way addRule and updateRule "
                + "will, judging no SQL and reaching no DB Source. When it reads: readable true, text (what it is "
                + "stored as), assertion, target, names, without, comparison and limit. When it does not: readable "
                + "false, problem (the kind of mistake), args (the words it concerns, such as suggestion for a "
                + "misspelt word) and readError in one English sentence. Nothing is saved.");
    }

    // 조건 한 줄만 읽는다 — SQL 로 판정해 보는 것은 Guard Rule 기록의 view ruleTry 다.
    @Override
    public Object test(SettingScope scope, String test, String id, Map<String, Object> values) {
        if (!PARSE_RULE.equals(test)) {
            return SettingArea.super.test(scope, test, id, values);
        }
        if (id != null) {
            throw SettingRefusal.invalid(PARSE_RULE + " reads a condition, not a stored rule; it takes no id. A "
                    + "stored rule's readable and readError are in ReadResources area " + NAME + " view rules.");
        }
        for (String field : values.keySet()) {
            if (!CONDITION.equals(field)) {
                throw SettingRefusal.invalid(PARSE_RULE + " takes values.condition only, not " + field + ".");
            }
        }
        if (!(values.get(CONDITION) instanceof String condition)) {
            throw SettingRefusal.missing("values.condition is required: one line of the Guard Rule grammar.");
        }
        return QueryGuardRuleService.parse(condition);
    }

    @Override
    public Object read(SettingScope scope) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Long id : universes.dbSourceIdsOf(scope.universeId())) {
            rows.add(service.getObject().view(id));
        }
        return rows;
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        Long id = bound(scope, edit.id());
        Map<String, Object> now = service.getObject().view(id);
        Map<String, Object> next = body(edit);
        @SuppressWarnings("unchecked")
        Map<String, Object> defaults = (Map<String, Object>) now.get("defaults");
        List<ConfirmRequiredData.Change> changes = new ArrayList<>();
        for (String key : List.of(THRESHOLD, MIN_POOL)) {
            if (!next.containsKey(key)) {
                continue;
            }
            boolean overridden = Boolean.TRUE.equals(now.get(key + "Overridden"));
            CardValue from = overridden ? CardValue.of(now.get(key)) : deploymentDefault(now.get(key));
            Object value = next.get(key);
            CardValue to = value == null ? deploymentDefault(defaults.get(key)) : CardValue.of(value);
            if (!from.raw().equals(to.raw())) {
                changes.add(ConfirmRequiredData.Change.of(key, from, to));
            }
        }
        return SettingPlan.of(Said.of("target.dbSource", "id", dbSourceName(dbSources, id)), changes)
                .effect(next.isEmpty() ? null : Said.all(
                        next.containsKey(MIN_POOL) ? Said.of("effect.queryGuard.minSafePoolSize") : null,
                        next.containsKey(THRESHOLD) ? Said.of("effect.queryGuard.similarityBlockThreshold") : null));
    }

    // 카드를 읽는 사람은 번호로 어느 데이터 소스인지 알 수 없다 — 카탈로그의 접속 좌표로 부르고 번호는 곁에 둔다.
    public static String dbSourceName(DbSourceService dbSources, Long id) {
        String label = dbSources.labelsByConnectionId().get(id);
        return label == null ? String.valueOf(id) : label + " (id " + id + ")";
    }

    private static CardValue deploymentDefault(Object value) {
        return CardValue.word("value.deploymentDefaultOf", "value", value);
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        Long id = bound(scope, edit.id());
        scopeGuard.requireConnection(id);
        return service.getObject().update(id, body(edit));
    }

    private Long bound(SettingScope scope, String raw) {
        if (raw == null || raw.isBlank()) {
            throw SettingRefusal.missing("id is required: a dbConnectionId from ReadResources area " + NAME + ".");
        }
        Long id;
        try {
            id = Long.valueOf(raw.strip());
        } catch (NumberFormatException e) {
            throw SettingRefusal.notFound("DB Source bound to this Universe", raw);
        }
        if (!universes.dbSourceIdsOf(scope.universeId()).contains(id)) {
            throw SettingRefusal.notFound("DB Source bound to this Universe", raw);
        }
        return id;
    }

    // 저장과 같이 준 칸만 싣는다 — 값 null 은 그 DB Source 의 값을 지워 배포 기본값으로 돌리는 뜻이다.
    private static Map<String, Object> body(SettingEdit edit) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (edit.has(THRESHOLD)) {
            Object v = edit.value(THRESHOLD);
            if (v != null && (!(v instanceof Number n) || n.doubleValue() < 0 || n.doubleValue() > 1)) {
                throw SettingRefusal.invalid(THRESHOLD + " is a number from 0 to 1, or null. Nothing was changed.");
            }
            out.put(THRESHOLD, v == null ? null : ((Number) v).doubleValue());
        }
        if (edit.has(MIN_POOL)) {
            Long v = NotificationAreaValues.number(edit, MIN_POOL);
            if (v != null && (v < 0 || v > Integer.MAX_VALUE)) {
                throw SettingRefusal.invalid(MIN_POOL + " is 0 or more, or null. Nothing was changed.");
            }
            out.put(MIN_POOL, v == null ? null : v.intValue());
        }
        return out;
    }
}
