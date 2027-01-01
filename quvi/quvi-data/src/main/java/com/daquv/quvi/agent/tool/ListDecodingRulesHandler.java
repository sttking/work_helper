package com.daquv.quvi.agent.tool;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.ListDecodingRulesArgs;
import com.daquv.quvi.controller.ColumnProfileController;
import com.daquv.quvi.controller.DecodingRuleController;
import com.daquv.quvi.dto.columnprofile.ColumnProfileSummaryDto;
import com.daquv.quvi.dto.decoding.DecodingRuleDto;
import com.daquv.quvi.entity.DecodingRule;
import com.daquv.quvi.entity.DecodingRuleKind;
import com.daquv.quvi.entity.DecodingRuleParamKey;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.columnprofile.ColumnProfileQueryService;
import com.daquv.quvi.service.decoding.DecodingRulePayloadSource;
import com.daquv.quvi.service.decoding.DecodingRuleService;
import com.daquv.quvi.util.Strings;

/**
 * ListDecodingRules — 이 대화의 Version 의 SQL agent 규칙과, 그것이 실제로 모델 서버에 실리는지. 실리지 않는 까닭은 요청을 조립하는
 * 그 판정(DecodingRulePayloadSource)에서 온다 — 따로 계산하면 "실린다" 고 말한 규칙이 실리지 않을 수 있다. 규칙마다 그 Column
 * Profile 의 수집 상태를 단다 — 화면에서도 규칙 목록의 한 칸이다. view columnProfileValues 는 한 column 의 Column Profile 값이다.
 * 나머지 view 는 Agent 화면이 읽는 행 그대로다({@link DecodingRuleScreenViews}).
 */
public class ListDecodingRulesHandler extends AbstractToolHandler<ToolState, ListDecodingRulesArgs> {

    private static final String RULES_VIEW = "rules";

    private final DecodingRuleService rules;
    private final DecodingRulePayloadSource payload;
    private final SettingService settingService;
    private final ColumnProfileQueryService profiles;
    private final DecodingRuleColumnProfile profileValues;
    private final DecodingRuleScreenViews screenViews;

    public ListDecodingRulesHandler(DecodingRuleService rules,
                                    DecodingRulePayloadSource payload, SettingService settingService,
                                    ColumnProfileQueryService profiles, ColumnProfileController profileController) {
        this(rules, payload, settingService, profiles, profileController, null);
    }

    /**
     * @param profiles          null 이면 규칙에 수집 상태를 달지 않는다
     * @param profileController null 이면 view columnProfileValues 와 화면 view 를 거절한다
     * @param ruleController    null 이면 화면 view 를 거절한다
     */
    public ListDecodingRulesHandler(DecodingRuleService rules,
                                    DecodingRulePayloadSource payload, SettingService settingService,
                                    ColumnProfileQueryService profiles, ColumnProfileController profileController,
                                    DecodingRuleController ruleController) {
        super(ListDecodingRulesArgs.class);
        this.rules = rules;
        this.payload = payload;
        this.settingService = settingService;
        this.profiles = profiles;
        this.profileValues = profileController == null ? null
                : new DecodingRuleColumnProfile(profileController, rules);
        this.screenViews = profileController == null || ruleController == null ? null
                : new DecodingRuleScreenViews(ruleController, profileController);
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.LIST_DECODING_RULES.matches(toolName);
    }

    @Override
    public boolean concurrentSafe(String toolName) {
        return true;
    }

    @Override
    protected String handle(ToolState state, String toolName, ListDecodingRulesArgs args) {
        String view = Strings.stripToNull(args.view());
        if (DecodingRuleScreenViews.isView(view)) {
            if (screenViews == null) {
                return ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE, "view " + view + " cannot be read on this "
                        + "server; view " + RULES_VIEW + " reads the rules.");
            }
            return screenViews.read(state, view, args);
        }
        if (view != null && !RULES_VIEW.equals(view) && !DecodingRuleColumnProfile.VALUES_VIEW.equals(view)) {
            List<String> views = new ArrayList<>(List.of(RULES_VIEW, DecodingRuleColumnProfile.VALUES_VIEW));
            views.addAll(DecodingRuleScreenViews.TAKES.keySet());
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "view `" + view + "` is not one of " + views);
        }
        List<String> screenOnly = DecodingRuleScreenViews.screenOnlyGiven(args);
        if (!screenOnly.isEmpty()) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "view " + (view == null ? RULES_VIEW : view)
                    + " does not take " + screenOnly + "; they go with the Agent screen's views "
                    + DecodingRuleScreenViews.TAKES.keySet());
        }
        if (DecodingRuleColumnProfile.VALUES_VIEW.equals(view)) {
            if (profileValues == null) {
                return ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE,
                        "Column Profiles are not available on this server.");
            }
            return profileValues.values(state, args.column(), args.query(), args.page(), args.limit());
        }
        if (args.column() != null || args.query() != null || args.page() != null || args.limit() != null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "column, query, page and limit go only with view "
                    + DecodingRuleColumnProfile.VALUES_VIEW + "; view " + RULES_VIEW + " takes no other field");
        }
        Long universeId = UniverseScope.universeIdOf(state, settingService);
        if (universeId == null) {
            return UniverseScope.notConfigured(state);
        }
        Long versionId = state.getVersionId() != null ? state.getVersionId() : rules.resolveMainVersionId(universeId);
        DecodingRulePayloadSource.Selection selection = payload.withoutValues(versionId);
        Map<Long, ColumnProfileSummaryDto> profileByRule = new HashMap<>();
        if (profiles != null) {
            profiles.summaries(versionId).forEach(p -> profileByRule.put(p.getRuleId(), p));
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        List<DecodingRuleDto> all = rules.list(versionId);
        int followers = followersOf(all).size();
        for (DecodingRuleDto r : all) {
            if (isCharset(r)) {
                rows.add(charsetRow(r, versionId));
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("column", columnOf(r));
            row.put("physicalName", r.getPhysicalName());
            row.put("strength", strengthOf(r));
            row.put("enabled", r.getEnabled());
            if (Boolean.TRUE.equals(r.getEnabled())) {
                DecodingRulePayloadSource.LeaveOut reason = selection.leftOut().get(r.getId());
                if (DecodingRule.ANY_TARGET.equals(r.getTargetKey())) {
                    row.put("sent", null);
                } else if (reason != null) {
                    row.put("leftOut", reason.name());
                } else {
                    row.put("sent", true);
                    // strength 는 사람이 정한 값이고 고치는 것도 그것이다. 같은 이름 묶음이 더 약하게 실으면 그 값을 따로 단다.
                    row.put("sentStrength", selection.sentStrengthIfDifferent(r.getId(), r.getParams()));
                }
            }
            if (DecodingRule.ANY_TARGET.equals(r.getTargetKey())) {
                row.put("followers", followers);
            }
            ColumnProfileSummaryDto profile = profileByRule.get(r.getId());
            if (profile != null) {
                row.put("profile", profileOf(profile));
            }
            row.values().removeIf(Objects::isNull);
            rows.add(row);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("rules", rows);
        return ToolResponse.success(data);
    }

    /** version 마다 하나인 Orchestrator 의 규칙(CHARSET_PENALTY·TEMPLATE_GRAMMAR) — column 이 없다. */
    static boolean isCharset(DecodingRuleDto r) {
        return r.getKind() != null && !DecodingRuleKind.VALUE_PENALTY.name().equals(r.getKind());
    }

    /** 답변 본문 규칙 한 줄 — 어느 node 의 어느 자리인지, 막는 집합. */
    private Map<String, Object> charsetRow(DecodingRuleDto r, Long versionId) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("kind", r.getKind());
        row.put("node", r.getNodeType());
        row.put("site", r.getSite());
        if (DecodingRuleKind.CHARSET_PENALTY.name().equals(r.getKind())) {
            row.put("sets", setsOf(r));
        }
        row.put("strength", strengthOf(r));
        row.put("enabled", r.getEnabled());
        if (Boolean.TRUE.equals(r.getEnabled())) {
            // 요청이 고르는 판정 그대로 — 저장된 설정을 읽을 수 없어 빠지는 규칙을 보낸다고 하지 않는다.
            boolean sent = DecodingRuleKind.CHARSET_PENALTY.name().equals(r.getKind())
                    ? payload.selectCharset(versionId) != null : payload.selectTemplateStrength(versionId).isPresent();
            row.put("sent", sent ? true : null);
        }
        row.values().removeIf(Objects::isNull);
        return row;
    }

    static List<String> setsOf(DecodingRuleDto r) {
        String raw = r.getParams() == null ? null : r.getParams().get(DecodingRuleParamKey.SETS.key());
        return raw == null || raw.isBlank() ? List.of() : Arrays.stream(raw.split(",")).map(String::strip).toList();
    }

    private static Map<String, Object> profileOf(ColumnProfileSummaryDto p) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (p.getProfileId() == null) {
            m.put("lastCollectionStatus", "NEVER");
            return m;
        }
        m.put("lastCollectionStatus", p.getLastCollectionStatus());
        m.put("lastCollectionMessage", p.getLastCollectionMessage());
        m.put("lastCollectedAt", p.getLastCollectedAt());
        m.put("distinctCount", p.getDistinctCount());
        m.put("valuesComplete", p.getValuesComplete());
        m.values().removeIf(Objects::isNull);
        return m;
    }

    /** 도구가 규칙을 가리키는 이름 — semantic 이름이 있으면 그것, 이 Version 에서 실을 곳이 없으면 physical 이름, {@code *} 규칙은 *. */
    static String columnOf(DecodingRuleDto r) {
        if (DecodingRule.ANY_TARGET.equals(r.getTargetKey())) {
            return DecodingRule.ANY_TARGET;
        }
        return r.getSemanticName() != null ? r.getSemanticName() : r.getPhysicalName();
    }

    /** {@code *} 규칙의 강도를 따르는 규칙 — 자기 강도가 없는 켜진 column 규칙. {@code *} 규칙이 꺼지면 이들이 실리지 않는다. */
    static List<String> followersOf(List<DecodingRuleDto> rules) {
        return rules.stream()
                .filter(r -> !isCharset(r))
                .filter(r -> !DecodingRule.ANY_TARGET.equals(r.getTargetKey()))
                .filter(r -> !Boolean.FALSE.equals(r.getEnabled()) && strengthOf(r) == null)
                .map(ListDecodingRulesHandler::columnOf)
                .toList();
    }

    static Integer strengthOf(DecodingRuleDto r) {
        String raw = r.getParams() == null ? null : r.getParams().get(DecodingRuleParamKey.STRENGTH.key());
        try {
            return raw == null || raw.isBlank() ? null : Integer.valueOf(raw.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
