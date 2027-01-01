package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData.Change;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.dbsource.DbSourceResponseDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.sql.StatementRuleService;
import com.daquv.quvi.service.sql.rule.StatementRule;
import com.daquv.quvi.service.universe.UniverseService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * DB Source 마다의 statement rule 집합 — DB Sources 화면의 그 설정과 같은 {@link StatementRuleService} 로, 그 화면처럼
 * System Admin 만 읽고 바꾼다.
 */
@Component
@RequiredArgsConstructor
public class DbSourceStatementRulesSettingArea implements SettingArea {

    static final String RULES = "rules";

    private final DbSourceService dbSourceService;
    private final StatementRuleService statementRules;
    private final UniverseService universeService;

    @Override
    public String name() {
        return "dbSourceStatementRules";
    }

    @Override
    public String summary() {
        return "Statement rules per DB Source: the kinds of statement it refuses outright (for example a SELECT that "
                + "lists every column); none on by default (System Admin).";
    }

    @Override
    public String screen() {
        return "DB Sources screen (Statement rules)";
    }

    @Override
    public Set<QuviRole> readers() {
        return SYSTEM_ADMINS;
    }

    @Override
    public Set<QuviRole> editors() {
        return SYSTEM_ADMINS;
    }

    @Override
    public Set<String> ops() {
        return Set.of(SettingEdit.UPDATE);
    }

    @Override
    public List<SettingField> fields() {
        return List.of(SettingField.of(RULES, "array").note("The whole set of rule keys that are on for this DB "
                + "Source; an empty array turns them all off. Allowed keys: " + allowedKeys() + ". `select-star` "
                + "refuses a SELECT whose output list holds `*` or `t.*` (COUNT(*) is allowed), whoever wrote the "
                + "statement."));
    }

    @Override
    public Object read(SettingScope scope) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (DbSourceResponseDto dto : dbSourceService.getConnections(scope.userId())) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", String.valueOf(dto.getId()));
            row.put("label", dto.getLabel());
            row.put("dbType", dto.getDbType());
            row.put("connectionType", dto.getConnectionType());
            row.put(RULES, keys(statementRules.current(dto.getId())));
            rows.add(row);
        }
        return rows;
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        DbSource source = stored(edit);
        Set<StatementRule> next = requested(edit);
        Set<StatementRule> before = statementRules.current(source.getId());
        List<Change> changes = new ArrayList<>();
        if (!before.equals(next)) {
            changes.add(Change.named(RULES, Said.of("item.dbSourceStatementRules.rules"), shown(before), shown(next)));
        }
        int universes = universeService.universeIdsForDbConnection(source.getId()).size();
        return SettingPlan.of(dbSourceService.labelsByConnectionId().getOrDefault(source.getId(),
                        "#" + source.getId()), changes)
                .effect(Said.of("effect.dbSourceStatementRules.update", "universes", universes));
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        DbSource source = stored(edit);
        Set<StatementRule> saved = statementRules.save(source.getId(), keysRequested(edit));
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", String.valueOf(source.getId()));
        row.put(RULES, keys(saved));
        return row;
    }

    // 하나뿐인 칸이라 빠뜨린 것을 저장된 값으로 채우지 않는다 — 집합을 묻지 않은 카드는 바꿀 것이 없다.
    private static List<String> keysRequested(SettingEdit edit) {
        if (!edit.has(RULES)) {
            throw SettingRefusal.missing("rules is required: the whole array of rule keys to keep on (" + allowedKeys()
                    + "); an empty array turns them all off.");
        }
        if (!(edit.value(RULES) instanceof List<?> list) || list.stream().anyMatch(o -> !(o instanceof String))) {
            throw SettingRefusal.invalid(RULES + " is an array of rule keys (" + allowedKeys() + "). Nothing was changed.");
        }
        return list.stream().map(String.class::cast).toList();
    }

    private static Set<StatementRule> requested(SettingEdit edit) {
        try {
            return StatementRuleService.parseKeys(keysRequested(edit));
        } catch (BusinessException unknownKey) {
            throw SettingRefusal.invalid(unknownKey.getMessage() + " Allowed keys: " + allowedKeys()
                    + ". Nothing was changed.");
        }
    }

    private DbSource stored(SettingEdit edit) {
        String id = edit.id();
        if (id == null || id.isBlank()) {
            throw SettingRefusal.missing("id is required: a DB Source id ReadResources returned for area " + name()
                    + ".");
        }
        try {
            return dbSourceService.findById(Long.valueOf(id.strip()))
                    .orElseThrow(() -> SettingRefusal.notFound("DB Source", id));
        } catch (NumberFormatException e) {
            throw SettingRefusal.notFound("DB Source", id);
        }
    }

    private static List<CardValue> shown(Set<StatementRule> rules) {
        return keys(rules).stream().map(k -> CardValue.code("statementRule", k)).toList();
    }

    private static List<String> keys(Set<StatementRule> rules) {
        return rules.stream().map(StatementRule::key).toList();
    }

    private static String allowedKeys() {
        return Arrays.stream(StatementRule.values()).map(StatementRule::key).collect(Collectors.joining(", "));
    }
}
