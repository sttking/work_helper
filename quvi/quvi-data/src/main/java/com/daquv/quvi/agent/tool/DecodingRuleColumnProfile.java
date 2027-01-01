package com.daquv.quvi.agent.tool;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.CardSpeech;
import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.controller.ColumnProfileController;
import com.daquv.quvi.dto.columnprofile.ColumnProfileSummaryDto;
import com.daquv.quvi.dto.columnprofile.ColumnProfileValueDto;
import com.daquv.quvi.dto.columnprofile.ColumnProfileValuePageDto;
import com.daquv.quvi.dto.decoding.DecodingRuleCandidateColumnDto;
import com.daquv.quvi.dto.decoding.DecodingRuleDto;
import com.daquv.quvi.dto.decoding.DecodingRuleTargetDto;
import com.daquv.quvi.entity.DecodingRule;
import com.daquv.quvi.entity.DecodingRuleParamKey;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.columnprofile.ColumnProfileStore;
import com.daquv.quvi.service.decoding.DecodingRuleService;

/**
 * Decoding Rule 화면의 Column Profile — ListDecodingRules 의 값 view 와 EditDecodingRules 의 지금 수집 op. column 은 Decoding Rule 이
 * 짚는 이름으로 받는다 — 이 Version 에 그 column 의 규칙이 있으면 그 규칙의 profile(그 규칙의 Operator), 없으면 활성 semantic column 이
 * 싣는 column 의 이 사람 profile 이다. 둘 다 화면이 부르는 Column Profile 컨트롤러를 그대로 불러 역할·범위·Masking 판정이 화면과 같다.
 */
final class DecodingRuleColumnProfile {

    static final String VALUES_VIEW = "columnProfileValues";
    static final String COLLECT_OP = "collectColumnProfile";

    static final int DEFAULT_LIMIT = 100;
    static final int MAX_LIMIT = 500;

    private final ColumnProfileController profiles;
    private final DecodingRuleService rules;

    DecodingRuleColumnProfile(ColumnProfileController profiles, DecodingRuleService rules) {
        this.profiles = profiles;
        this.rules = rules;
    }

    String values(ToolState state, String column, String query, Integer page, Integer limit) {
        // 값은 Decoding Rule 화면처럼 curator 만 읽는다 — Auditor 는 수집 상태(view rules)까지다.
        Set<QuviRole> held = QuviRole.expand(AuthContext.getCurrentRoles());
        if (held.stream().noneMatch(QuviRole.CURATORS::contains)) {
            return ToolResponse.error(ToolResponse.NOT_AUTHORIZED, "A Column Profile's values are read by the people "
                    + "who work on the Decoding Rule screen (Universe Admin, System Admin or a Semantic Layer role); view "
                    + "rules shows each rule's collection state.");
        }
        String refused = refusal(state, column);
        if (refused != null) {
            return refused;
        }
        Target target = resolve(state.getVersionId(), column.strip());
        if (target == null) {
            return unknown(column.strip());
        }
        ColumnProfileSummaryDto summary = summary(state.getVersionId(), target);
        if (summary.getProfileId() == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, target.column() + " has no Column Profile "
                    + "yet — it was never collected" + (target.ruleId() == null ? " for this person" : "")
                    + ". EditDecodingRules op " + COLLECT_OP + " puts up a card to collect it.");
        }
        int p = page == null ? 0 : Math.max(0, page);
        int size = limit == null ? DEFAULT_LIMIT : Math.max(1, Math.min(MAX_LIMIT, limit));
        ColumnProfileValuePageDto found = DocumentQueryReadHandler.dataOf(
                profiles.values(summary.getProfileId(), query, p, size));
        List<Map<String, Object>> values = new ArrayList<>();
        for (ColumnProfileValueDto v : found.getItems() == null ? List.<ColumnProfileValueDto>of() : found.getItems()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("value", v.getItemValue());
            row.put("frequency", v.getFrequency());
            values.add(row);
        }
        Map<String, Object> data = profileState(target, summary);
        data.put("matched", found.getTotal());
        data.put("page", found.getPage());
        if ((long) (found.getPage() + 1) * found.getSize() < found.getTotal()) {
            data.put("nextPage", found.getPage() + 1);
        }
        data.put("values", values);
        return ToolResponse.success(data);
    }

    /**
     * @param args 카드에 실을 호출 인자 — [Apply] 가 같은 도구를 이 인자와 confirm 으로 다시 부른다
     */
    String collect(ToolState state, String toolName, Object args, String column, Boolean confirm) {
        if (!state.hasScreenForCards()) {
            return ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE, "A Column Profile is collected by a person "
                    + "pressing a card in the console conversation screen, so it cannot be done here. A person does it "
                    + "with Collect now on the Decoding Rule screen.");
        }
        String refused = refusal(state, column);
        if (refused != null) {
            return refused;
        }
        Long versionId = state.getVersionId();
        Target target = resolve(versionId, column.strip());
        if (target == null) {
            return unknown(column.strip());
        }
        if (state.confirms(confirm)) {
            ColumnProfileSummaryDto after = DocumentQueryReadHandler.dataOf(target.ruleId() != null
                    ? profiles.collect(target.ruleId())
                    : profiles.collectDraft(versionId, null, target.location()));
            Map<String, Object> data = profileState(target, after);
            data.put("message", ColumnProfileStore.FAILED.equals(after.getLastCollectionStatus())
                    ? "Collection failed: " + after.getLastCollectionMessage()
                    : "Collected. ListDecodingRules view " + VALUES_VIEW + " reads the values.");
            return ToolResponse.success(data);
        }
        // 화면의 지금 수집과 같은 줄 — 누를 수 없는 사람에게 카드를 세우지 않는다.
        if (!AuthContext.hasAnyRole(QuviRole.SL_MAINTAINER)) {
            return ToolResponse.error(ToolResponse.NOT_AUTHORIZED, "Collecting a Column Profile now takes the Semantic "
                    + "Layer Maintainer role, as on the screen — no card was raised.");
        }
        ColumnProfileSummaryDto now = summary(versionId, target);
        String operator = target.operator() != null ? target.operator() : state.getUserId();
        CardSpeech speech = CardSpeech.of(Said.of("lead.columnProfile.collect", "target", target.column()),
                Said.of("effect.columnProfile.collect", "operator", operator));
        return ToolResponse.success(ConfirmRequiredData.forScreenOperation(List.of(target.column()),
                List.of(ConfirmRequiredData.Change.named(Said.of("item.columnProfileOf", "target", now.getTarget()),
                        collected(now), CardValue.word("value.collectedNow"))),
                speech, "Decoding Rule screen", state, toolName, args));
    }

    private static CardValue collected(ColumnProfileSummaryDto now) {
        if (now.getProfileId() == null) {
            return CardValue.NONE;
        }
        String status = now.getLastCollectionStatus();
        return CardValue.word(Boolean.FALSE.equals(now.getValuesComplete()) ? "value.columnProfile.incomplete"
                        : "value.columnProfile", "status", status == null ? Said.of("value.none")
                        : CardValue.code("runStatus", status).said(),
                "at", DocumentQueryCardHandler.minute(now.getLastCollectedAt()), "n", now.getValueCount());
    }

    private static String refusal(ToolState state, String column) {
        if (column == null || column.isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT,
                    "column is required — Table.column as ListDecodingRules or GetTableSchema names it");
        }
        if (state.getVersionId() == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "versionId is not set");
        }
        if (DecodingRule.ANY_TARGET.equals(column.strip())) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    "* names no column, so it has no Column Profile — name the Table.column");
        }
        return null;
    }

    private static String unknown(String column) {
        return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "No Decoding Rule and no active semantic column "
                + "is " + column + " on this Version — Table.column as ListDecodingRules or GetTableSchema names it");
    }

    private Target resolve(Long versionId, String column) {
        for (DecodingRuleDto r : rules.list(versionId)) {
            if (DecodingRule.ANY_TARGET.equals(r.getTargetKey())) continue;
            if (column.equalsIgnoreCase(ListDecodingRulesHandler.columnOf(r))
                    || column.equalsIgnoreCase(r.getPhysicalName())) {
                String operator = r.getParams() == null ? null : r.getParams().get(DecodingRuleParamKey.OPERATOR.key());
                return new Target(ListDecodingRulesHandler.columnOf(r), r.getId(), r.getTarget(), operator);
            }
        }
        for (DecodingRuleCandidateColumnDto c : rules.candidateColumns(versionId)) {
            if (column.equalsIgnoreCase(c.semanticName())) {
                return new Target(c.semanticName(), null, c.target(), null);
            }
        }
        return null;
    }

    private ColumnProfileSummaryDto summary(Long versionId, Target target) {
        if (target.ruleId() != null) {
            List<ColumnProfileSummaryDto> all = DocumentQueryReadHandler.dataOf(profiles.list(null, versionId));
            return (all == null ? List.<ColumnProfileSummaryDto>of() : all).stream()
                    .filter(s -> Objects.equals(s.getRuleId(), target.ruleId()))
                    .findFirst().orElseGet(ColumnProfileSummaryDto::new);
        }
        DecodingRuleTargetDto l = target.location();
        return DocumentQueryReadHandler.dataOf(profiles.draft(versionId, null, l.universeSourceId(), l.dbName(),
                l.schemaName(), l.tableName(), l.columnName()));
    }

    static Map<String, Object> profileState(Target target, ColumnProfileSummaryDto s) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("column", target.column());
        data.put("physical", s.getTarget());
        data.put("lastCollectionStatus", s.getLastCollectionStatus());
        data.put("lastCollectionMessage", s.getLastCollectionMessage());
        data.put("lastCollectedAt", s.getLastCollectedAt());
        data.put("rowCount", s.getRowCount());
        data.put("nullCount", s.getNullCount());
        data.put("distinctCount", s.getDistinctCount());
        data.put("valuesComplete", s.getValuesComplete());
        data.put("valueCount", s.getValueCount());
        data.values().removeIf(Objects::isNull);
        return data;
    }

    /**
     * @param ruleId   null 이면 규칙이 없는 column — 이 사람이 Operator 인 profile 을 짚는다
     * @param operator 규칙의 Operator. 규칙이 없으면 null
     */
    record Target(String column, Long ruleId, DecodingRuleTargetDto location, String operator) {}
}
