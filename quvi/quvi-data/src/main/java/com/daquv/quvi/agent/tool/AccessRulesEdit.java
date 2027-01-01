package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.ChangeEntry;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.CardSpeech;
import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData.Change;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData.Preview;
import com.daquv.quvi.agent.tool.dto.EditTableArgs;
import com.daquv.quvi.agent.tool.dto.EditTableData;
import com.daquv.quvi.dto.sl.SlAccessRuleDto;
import com.daquv.quvi.entity.AccessRuleEnforcement;
import com.daquv.quvi.entity.AccessRuleType;
import com.daquv.quvi.entity.SemanticAccessRule;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.sl.SemanticAccessRuleService;
import com.daquv.quvi.service.sl.EvalCaseImpactService;
import com.daquv.quvi.util.Strings;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * EditTable 의 Access Rule 쪽 — 첫 호출은 저장이 거절할 목록을 같은 판정으로 미리 거절하고, 바뀌는 규칙과 그 규칙으로 Gold SQL 을
 * 셰이핑해 본 결과를 실은 카드만 세운다. 카드를 누른 사람의 호출만 화면의 저장({@link SemanticAccessRuleService#saveConfig})에 닿는다.
 */
final class AccessRulesEdit {

    private static final int PREVIEW_ROWS = 5;

    private final SemanticAccessRuleService accessRules;
    private final EvalCaseImpactService evalCaseImpactService;

    AccessRulesEdit(SemanticAccessRuleService accessRules, EvalCaseImpactService evalCaseImpactService) {
        this.accessRules = accessRules;
        this.evalCaseImpactService = evalCaseImpactService;
    }

    String handle(ToolState state, String toolName, EditTableArgs args, SemanticTable table,
                  String tableName) {
        if (accessRules == null) {
            return ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE, "Access Rules cannot be changed here; a "
                    + "person changes them on the Semantic Layer screen. Nothing was saved.");
        }
        if (args.description() != null || args.newName() != null || args.schemaName() != null
                || args.dbName() != null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "accessRules goes in a call of its own, without "
                    + "description, newName, schemaName or dbName — nothing was saved.");
        }
        Long versionId = table.getVersionId();
        SlAccessRuleDto dto = SlAccessRuleDto.builder().tableId(table.getTableId()).rules(args.accessRules().stream()
                .map(r -> SlAccessRuleDto.Rule.builder().type(r.type()).enforcement(r.enforcement())
                        .expression(r.expression()).condition(r.condition()).description(r.description()).build())
                .toList()).build();
        // 저장과 같은 판정을 먼저 — 없는 컬럼·못 쓰는 조건·적용할 수 없는 필수 규칙이면 누를 수 없는 카드를 세우지 않는다.
        String rejection = accessRules.saveRejection(versionId, table.getTableId(), dto);
        if (rejection != null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "Access Rules of " + tableName + " would be "
                    + "refused: " + rejection + " Nothing was saved.");
        }
        List<CardValue> before = shown(accessRules.getConfig(versionId, table.getTableId()).getRules());
        List<CardValue> after = shown(dto.getRules());
        if (raws(before).equals(raws(after))) {
            return ToolResponse.error(ToolResponse.NO_OP_EDIT, "No change applied — " + tableName + " already has "
                    + "these Access Rules (nothing was written). Current: "
                    + (before.isEmpty() ? "none" : raws(before)));
        }
        List<Change> changes = changes(before, after);
        if (!state.confirms(args.confirm())) {
            CardSpeech speech = CardSpeech.of(Said.of("lead.accessRules", "target", tableName),
                    Said.all(Said.of("effect.accessRules"), Said.of("effect.definitionOnBranch")));
            return ToolResponse.success(ConfirmRequiredData.forDefinition(tableName, changes,
                    List.of(preview(versionId, table.getTableId(), dto)), speech, state, toolName, args));
        }
        accessRules.saveConfig(versionId, table.getTableId(), dto);
        return ToolResponse.success(new EditTableData("Access Rules saved", tableName, changes.stream()
                .map(c -> ChangeEntry.edited(c.target(), c.from(), c.to())).toList(), List.of(),
                AffectedEvalCases.of(evalCaseImpactService, impact -> impact.ofTable(versionId, table.getTableId(),
                        state.getUserId()))));
    }

    // 저장이 하는 대로 읽는다 — 빈 식은 버리고, relation·column·deny 는 늘 mandatory, 조건은 column 에만 남는다.
    private static List<CardValue> shown(List<SlAccessRuleDto.Rule> rules) {
        List<CardValue> out = new ArrayList<>();
        if (rules == null) return out;
        for (SlAccessRuleDto.Rule r : rules) {
            String expression = Strings.stripToNull(r.getExpression());
            if (expression == null) continue;
            AccessRuleType type = AccessRuleType.parse(r.getType()).orElse(null);
            SemanticAccessRule rule = SemanticAccessRule.builder().ruleType(type)
                    .enforcement(AccessRuleEnforcement.parse(r.getEnforcement())).expression(expression)
                    .condition(Strings.stripToNull(r.getCondition())).description(Strings.stripToNull(r.getDescription()))
                    .build();
            String raw = (type == null ? r.getType() : type.token()) + " " + rule.getEnforcement().token() + ": "
                    + expression + (rule.getCondition() == null ? "" : " — visible when " + rule.getCondition())
                    + (rule.getDescription() == null ? "" : " (shown to users: " + rule.getDescription() + ")");
            out.add(new CardValue(raw, said(rule, r.getType()), false));
        }
        return out;
    }

    private static Said said(SemanticAccessRule rule, String givenType) {
        return Said.all(Said.of("value.accessRule", "type", rule.getRuleType() == null ? givenType
                        : CardValue.code("accessRuleType", rule.getRuleType()).said(),
                        "enforcement", CardValue.code("accessRuleEnforcement", rule.getEnforcement()).said(),
                        "expression", rule.getExpression()),
                rule.getCondition() == null ? null
                        : Said.of("value.accessRule.condition", "condition", rule.getCondition()),
                rule.getDescription() == null ? null
                        : Said.of("value.accessRule.description", "description", rule.getDescription()));
    }

    private static List<String> raws(List<CardValue> rules) {
        return rules.stream().map(CardValue::raw).toList();
    }

    private static List<Change> changes(List<CardValue> before, List<CardValue> after) {
        List<Change> out = new ArrayList<>();
        for (int i = 0; i < Math.max(before.size(), after.size()); i++) {
            CardValue from = i < before.size() ? before.get(i) : CardValue.NONE;
            CardValue to = i < after.size() ? after.get(i) : CardValue.NONE;
            if (!Objects.equals(from.raw(), to.raw())) {
                out.add(Change.named("rule " + (i + 1), Said.of("item.accessRuleAt", "n", i + 1), from, to));
            }
        }
        return out;
    }

    // 화면의 미리보기와 같은 service — 저장하지 않은 규칙으로 그 table 을 읽는 Gold SQL 을 셰이핑만 한다(실행하지 않는다).
    private Preview preview(Long versionId, Long tableId, SlAccessRuleDto dto) {
        Map<String, Object> result;
        try {
            result = accessRules.preview(versionId, tableId, dto.getRules(), null);
        } catch (RuntimeException e) {
            return notRun(e.getMessage());
        }
        if (!Boolean.TRUE.equals(result.get("valid"))) {
            return notRun(result.get("error"));
        }
        List<?> cases = result.get("cases") instanceof List<?> l ? l : List.of();
        if (cases.isEmpty()) {
            return new Preview(Said.of("preview.accessRules.none").here(), List.of());
        }
        List<Change> rows = new ArrayList<>();
        int shaped = 0;
        int rejected = 0;
        for (Object o : cases) {
            if (!(o instanceof Map<?, ?> c)) continue;
            boolean applied = Boolean.TRUE.equals(c.get("applied"));
            boolean refused = Boolean.TRUE.equals(c.get("rejected"));
            if (applied) shaped++;
            if (refused) rejected++;
            if ((applied || refused || c.get("error") != null) && rows.size() < PREVIEW_ROWS) {
                CardValue to = refused ? CardValue.word("value.previewRejected", "reason", reason(c.get("reason")))
                        : c.get("error") != null
                        ? CardValue.word("value.previewNotShaped", "reason", reason(c.get("error")))
                        : CardValue.of(String.valueOf(c.get("shapedSql")));
                rows.add(Change.named(ColumnMaskingEdit.caseName(c.get("evalCaseId")),
                        String.valueOf(c.get("originalSql")), to));
            }
        }
        return new Preview(Said.all(Said.of("preview.accessRules", "matched", result.get("matchedCount"), "checked",
                        cases.size(), "shaped", shaped, "rejected", rejected),
                rows.isEmpty() ? null : Said.of("preview.upTo", "n", PREVIEW_ROWS)).here(), rows);
    }

    private static Preview notRun(Object why) {
        return new Preview(Said.of("preview.accessRules.failed", "reason", reason(why)).here(), List.of());
    }

    static Object reason(Object given) {
        return given == null ? Said.of("value.noReason") : given;
    }
}
