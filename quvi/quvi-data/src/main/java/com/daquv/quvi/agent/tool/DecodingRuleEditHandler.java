package com.daquv.quvi.agent.tool;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.DecodingRuleArgs;
import com.daquv.quvi.controller.ColumnProfileController;
import com.daquv.quvi.dto.decoding.DecodingRuleCandidateColumnDto;
import com.daquv.quvi.dto.decoding.DecodingRuleDto;
import com.daquv.quvi.entity.DecodingRule;
import com.daquv.quvi.entity.DecodingRuleKind;
import com.daquv.quvi.entity.DecodingRuleParamKey;
import com.daquv.quvi.service.decoding.DecodingRuleService;
import com.daquv.quvi.util.Strings;

/**
 * EditDecodingRules — 이 대화의 Branch 에 SQL agent 의 VALUE_PENALTY 규칙을 쓴다(op add·edit·delete). 화면과 같은 service 를 부르므로
 * 거절(DR-C2)도 같다. 규칙은 모델이 쥔 이름(GetTableSchema 의 Table.column, 또는 ListDecodingRules 의 column)으로 가리키고 행 id 는
 * 주지 않는다. op collectColumnProfile 은 규칙을 쓰지 않고 Column Profile 을 지금 수집하는 카드를 세운다.
 */
public class DecodingRuleEditHandler extends AbstractToolHandler<ToolState, DecodingRuleArgs> {

    static final String ADD = "add";
    static final String EDIT = "edit";
    static final String DELETE = "delete";
    private static final List<String> OPS = List.of(ADD, EDIT, DELETE, DecodingRuleColumnProfile.COLLECT_OP);
    // CHARSET_PENALTY 는 column 을 겨누지 않는다 — 규칙은 version 마다 하나라 kind 로 가리킨다.
    private static final Map<String, Set<String>> TAKES_CHARSET = Map.of(
            ADD, Set.of("kind", "strength", "sets", "enabled"),
            EDIT, Set.of("kind", "strength", "sets", "enabled"),
            DELETE, Set.of("kind"));
    // TEMPLATE_GRAMMAR 도 version 마다 하나이고 막을 것은 문법이 정한다 — 강도와 켜기만 받는다.
    private static final Map<String, Set<String>> TAKES_TEMPLATE = Map.of(
            ADD, Set.of("kind", "strength", "enabled"),
            EDIT, Set.of("kind", "strength", "enabled"),
            DELETE, Set.of("kind"));
    private static final Map<String, Set<String>> TAKES = Map.of(
            ADD, Set.of("column", "strength", "enabled"),
            EDIT, Set.of("column", "strength", "enabled", "stopFollowers"),
            DELETE, Set.of("column"),
            DecodingRuleColumnProfile.COLLECT_OP, Set.of("column"));

    private final DecodingRuleService rules;
    private final DecodingRuleColumnProfile profiles;

    /** @param profileController null 이면 op collectColumnProfile 을 거절한다 */
    public DecodingRuleEditHandler(DecodingRuleService rules, ColumnProfileController profileController) {
        super(DecodingRuleArgs.class);
        this.rules = rules;
        this.profiles = profileController == null ? null : new DecodingRuleColumnProfile(profileController, rules);
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.EDIT_DECODING_RULES.matches(toolName);
    }

    @Override
    protected String handle(ToolState state, String toolName, DecodingRuleArgs args) {
        String given = Strings.stripToNull(args.op());
        if (given == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "op is required: one of " + OPS);
        }
        String op = OPS.stream().filter(o -> o.equalsIgnoreCase(given)).findFirst().orElse(null);
        if (op == null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "op `" + given + "` is not one of " + OPS);
        }
        DecodingRuleKind kind = kindOf(args);
        if (kind == null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "kind `" + args.kind() + "` is not one of "
                    + List.of(DecodingRuleKind.values()));
        }
        String untaken = untaken(kind, op, args);
        if (untaken != null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, untaken);
        }
        if (kind != DecodingRuleKind.VALUE_PENALTY) {
            return handleCharset(state, kind, op, args);
        }
        if (DecodingRuleColumnProfile.COLLECT_OP.equals(op)) {
            if (profiles == null) {
                return ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE,
                        "Column Profiles are not available on this server.");
            }
            return profiles.collect(state, toolName, args, args.column(), args.confirm());
        }
        if (state.isConfirmCardApply()) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "A confirmation card only collects a Column "
                    + "Profile; a Decoding Rule is changed on the Branch without a card.");
        }
        // 수집 카드는 main 위에서도 서므로 dispatcher 가 이름만 보고 Branch 를 마련하지 않는다(HANDLER_GATED) — 규칙을 쓰는 op 는
        // 다른 쓰기 도구처럼 무엇을 읽기 전에 마련한다. fork 뒤의 규칙 id 는 Branch 의 것이라 마련한 뒤에 찾아야 한다.
        String required = EditContextHandler.branchForWrite(state);
        if (required != null) {
            return required;
        }
        if (args.column() == null || args.column().isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT,
                    "column is required — Table.column as GetTableSchema names it, or *");
        }
        Long versionId = state.getVersionId();
        if (versionId == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "versionId is not set");
        }
        String column = args.column().strip();
        String userId = state.getActingUserId() != null ? state.getActingUserId() : state.getUserId();
        return switch (op) {
            case ADD -> add(versionId, userId, column, args);
            case EDIT -> edit(versionId, userId, column, args);
            default -> delete(versionId, column);
        };
    }

    /** 인자의 kind — 비면 VALUE_PENALTY, 모르는 이름이면 null. */
    private static DecodingRuleKind kindOf(DecodingRuleArgs args) {
        String given = Strings.stripToNull(args.kind());
        if (given == null) {
            return DecodingRuleKind.VALUE_PENALTY;
        }
        return Arrays.stream(DecodingRuleKind.values()).filter(k -> k.name().equalsIgnoreCase(given)).findFirst()
                .orElse(null);
    }

    /** @return op 가 받지 않는 인자를 준 호출의 거절 사유, 없으면 null. 카드만 싣는 confirm 은 대조하지 않는다 */
    private static String untaken(DecodingRuleKind kind, String op, DecodingRuleArgs args) {
        boolean charset = kind != DecodingRuleKind.VALUE_PENALTY;
        Map<String, Set<String>> takes = kind == DecodingRuleKind.TEMPLATE_GRAMMAR ? TAKES_TEMPLATE : TAKES_CHARSET;
        if (charset && !takes.containsKey(op)) {
            return "op " + op + " is for a VALUE_PENALTY rule; a " + kind + " rule takes " + takes.keySet();
        }
        Map<String, Object> given = new LinkedHashMap<>();
        // kind VALUE_PENALTY 는 기본값이라 적어 보내도 거절하지 않는다 — 다른 kind 를 적을 때만 묻는다.
        given.put("kind", charset ? kind.name() : null);
        given.put("sets", args.sets() == null || args.sets().isEmpty() ? null : args.sets());
        given.put("column", args.column());
        given.put("strength", args.strength());
        given.put("enabled", args.enabled());
        // false 는 기본값이라 무엇도 묻지 않는다 — 모델이 기본값을 채워 보내도 거절하지 않는다.
        given.put("stopFollowers", Boolean.TRUE.equals(args.stopFollowers()) ? true : null);
        Set<String> taken = charset ? takes.get(op) : TAKES.get(op);
        Set<String> extra = new TreeSet<>();
        given.forEach((field, value) -> {
            if (value != null && !taken.contains(field)) {
                extra.add(field);
            }
        });
        return extra.isEmpty() ? null : "op " + op + " does not take " + extra + "; it takes " + new TreeSet<>(taken);
    }

    /** 답변 본문 규칙 — Orchestrator 가 쓰는 말에서 고른 문자 집합의 글자를 누른다. 값 규칙처럼 Branch 에 카드 없이 쓴다. */
    private String handleCharset(ToolState state, DecodingRuleKind kind, String op, DecodingRuleArgs args) {
        if (state.isConfirmCardApply()) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "A confirmation card only collects a Column "
                    + "Profile; a Decoding Rule is changed on the Branch without a card.");
        }
        String required = EditContextHandler.branchForWrite(state);
        if (required != null) {
            return required;
        }
        if (args.column() != null && !args.column().isBlank()) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    "A " + kind + " rule has no column — leave column out; the Version holds one such rule");
        }
        Long versionId = state.getVersionId();
        if (versionId == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "versionId is not set");
        }
        String userId = state.getActingUserId() != null ? state.getActingUserId() : state.getUserId();
        DecodingRuleDto current = findOfKind(versionId, kind);
        return switch (op) {
            case ADD -> addCharset(versionId, userId, kind, current, args);
            case EDIT -> editCharset(userId, kind, current, args);
            default -> deleteCharset(kind, current);
        };
    }

    private String addCharset(Long versionId, String userId, DecodingRuleKind kind, DecodingRuleDto current,
                              DecodingRuleArgs args) {
        if (current != null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "This Version already has a " + kind + " rule — use edit");
        }
        boolean sets = kind == DecodingRuleKind.CHARSET_PENALTY;
        if (args.strength() == null || (sets && (args.sets() == null || args.sets().isEmpty()))) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, sets ? "add needs strength and sets" : "add needs strength");
        }
        Map<String, String> params = new LinkedHashMap<>();
        params.put(DecodingRuleParamKey.STRENGTH.key(), String.valueOf(args.strength()));
        if (sets) {
            params.put(DecodingRuleParamKey.SETS.key(), String.join(",", args.sets()));
        }
        DecodingRuleDto saved = rules.create(userId, DecodingRuleDto.builder()
                .kind(kind.name())
                .enabled(args.enabled())
                .params(params)
                .build(), versionId);
        return ToolResponse.success(charsetView(saved, "Added on this Branch."));
    }

    private String editCharset(String userId, DecodingRuleKind kind, DecodingRuleDto current, DecodingRuleArgs args) {
        if (current == null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "This Version has no " + kind + " rule — use add");
        }
        if (args.strength() == null && args.enabled() == null && (args.sets() == null || args.sets().isEmpty())) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "Give strength, sets or enabled — what changes");
        }
        Map<String, String> params = new LinkedHashMap<>(current.getParams() == null ? Map.of() : current.getParams());
        if (args.strength() != null) {
            params.put(DecodingRuleParamKey.STRENGTH.key(), String.valueOf(args.strength()));
        }
        if (args.sets() != null && !args.sets().isEmpty()) {
            params.put(DecodingRuleParamKey.SETS.key(), String.join(",", args.sets()));
        }
        boolean sameEnabled = args.enabled() == null || args.enabled().equals(current.getEnabled());
        if (sameEnabled && params.equals(current.getParams() == null ? Map.of() : current.getParams())) {
            return ToolResponse.error(ToolResponse.NO_OP_EDIT, "No change — the rule already holds these values on this "
                    + "Branch; nothing was written.");
        }
        DecodingRuleDto saved = rules.update(userId, current.getId(), DecodingRuleDto.builder()
                .kind(kind.name())
                .enabled(args.enabled())
                .description(current.getDescription())
                .params(params)
                .build());
        return ToolResponse.success(charsetView(saved, "Changed on this Branch."));
    }

    private String deleteCharset(DecodingRuleKind kind, DecodingRuleDto current) {
        if (current == null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "This Version has no " + kind + " rule");
        }
        rules.delete(current.getId());
        return ToolResponse.success(Map.of("message", "Removed from this Branch."));
    }

    private DecodingRuleDto findOfKind(Long versionId, DecodingRuleKind kind) {
        return rules.list(versionId).stream()
                .filter(r -> kind.name().equals(r.getKind()))
                .findFirst().orElse(null);
    }

    private static Map<String, Object> charsetView(DecodingRuleDto r, String message) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("message", message + " ListDecodingRules says whether it is sent.");
        data.put("kind", r.getKind());
        if (DecodingRuleKind.CHARSET_PENALTY.name().equals(r.getKind())) {
            data.put("sets", ListDecodingRulesHandler.setsOf(r));
        }
        data.put("strength", ListDecodingRulesHandler.strengthOf(r));
        data.put("enabled", r.getEnabled());
        data.values().removeIf(Objects::isNull);
        return data;
    }

    private String add(Long versionId, String userId, String column, DecodingRuleArgs args) {
        boolean any = DecodingRule.ANY_TARGET.equals(column);
        if (any && args.strength() == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT,
                    "strength is required for * — it is the strength every rule without its own takes");
        }
        DecodingRuleDto.DecodingRuleDtoBuilder dto = DecodingRuleDto.builder().enabled(args.enabled());
        if (!any) {
            List<DecodingRuleCandidateColumnDto> candidates = rules.candidateColumns(versionId);
            DecodingRuleCandidateColumnDto target = candidates.stream()
                    .filter(c -> column.equalsIgnoreCase(c.semanticName())).findFirst().orElse(null);
            if (target == null) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "No active semantic column " + column
                        + " on this Version — pass Table.column exactly as GetTableSchema names it");
            }
            dto.target(target.target());
        }
        Map<String, String> params = new LinkedHashMap<>();
        if (args.strength() != null) {
            params.put(DecodingRuleParamKey.STRENGTH.key(), String.valueOf(args.strength()));
        }
        dto.params(params);
        DecodingRuleDto saved = rules.create(userId, dto.build(), versionId);
        return ToolResponse.success(view(saved, "Added on this Branch."));
    }

    private String edit(Long versionId, String userId, String column, DecodingRuleArgs args) {
        if (args.strength() == null && args.enabled() == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "Give strength or enabled — what changes");
        }
        DecodingRuleDto current = find(versionId, column);
        if (current == null) {
            return notFound(versionId, column);
        }
        Integer strength = ListDecodingRulesHandler.strengthOf(current);
        boolean sameStrength = args.strength() == null || Objects.equals(args.strength(), strength);
        boolean sameEnabled = args.enabled() == null || args.enabled().equals(current.getEnabled());
        if (sameStrength && sameEnabled) {
            return ToolResponse.error(ToolResponse.NO_OP_EDIT, "No change — " + view(current, null)
                    + " already holds these values on this Branch; nothing was written.");
        }
        boolean any = DecodingRule.ANY_TARGET.equals(current.getTargetKey());
        List<String> followers = any ? ListDecodingRulesHandler.followersOf(rules.list(versionId)) : List.of();
        // 화면이 `*` 규칙을 끄기 전에 묻는 것과 같은 물음 — 카드가 아니라 거절로 묻는다. 규칙은 Branch 에 카드 없이 쓰고, MCP 처럼
        // 카드를 그릴 화면이 없는 채널에서도 같은 물음이 서야 한다.
        if (any && Boolean.FALSE.equals(args.enabled()) && !Boolean.FALSE.equals(current.getEnabled())
                && !followers.isEmpty() && !Boolean.TRUE.equals(args.stopFollowers())) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "Turning * off stops the " + followers.size()
                    + " enabled rules with no strength of their own from being sent (each stays on): " + followers
                    + ". Rules with a strength of their own are not affected. Name these rules to the operator and ask; "
                    + "call again with stopFollowers true only once they agree. Nothing was written.");
        }
        // params 는 통째로 바뀐다 — 지금 값(Operator·수집 일정)을 그대로 두고 strength 만 고친다
        Map<String, String> params = new LinkedHashMap<>(current.getParams() == null ? Map.of() : current.getParams());
        if (args.strength() != null) {
            params.put(DecodingRuleParamKey.STRENGTH.key(), String.valueOf(args.strength()));
        }
        DecodingRuleDto saved = rules.update(userId, current.getId(), DecodingRuleDto.builder()
                .enabled(args.enabled())
                .description(current.getDescription())
                .params(params)
                .build());
        Map<String, Object> data = view(saved, "Changed on this Branch.");
        if (any) {
            data.put("followers", followers.size());
        }
        return ToolResponse.success(data);
    }

    private String delete(Long versionId, String column) {
        DecodingRuleDto current = find(versionId, column);
        if (current == null) {
            return notFound(versionId, column);
        }
        rules.delete(current.getId());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("message", "Removed from this Branch.");
        data.put("column", ListDecodingRulesHandler.columnOf(current));
        return ToolResponse.success(data);
    }

    private DecodingRuleDto find(Long versionId, String column) {
        return rules.list(versionId).stream()
                .filter(r -> !ListDecodingRulesHandler.isCharset(r))
                .filter(r -> column.equalsIgnoreCase(ListDecodingRulesHandler.columnOf(r))
                        || column.equalsIgnoreCase(r.getPhysicalName()))
                .findFirst().orElse(null);
    }

    private String notFound(Long versionId, String column) {
        return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "No Decoding Rule for " + column
                + " on this Version — its rules are on " + rules.list(versionId).stream()
                .filter(r -> !ListDecodingRulesHandler.isCharset(r))
                .map(ListDecodingRulesHandler::columnOf).toList());
    }

    private static Map<String, Object> view(DecodingRuleDto r, String message) {
        Map<String, Object> data = new LinkedHashMap<>();
        if (message != null) {
            data.put("message", message + " ListDecodingRules says whether it is sent.");
        }
        data.put("column", ListDecodingRulesHandler.columnOf(r));
        data.put("physicalName", r.getPhysicalName());
        data.put("strength", ListDecodingRulesHandler.strengthOf(r));
        data.put("enabled", r.getEnabled());
        data.values().removeIf(Objects::isNull);
        return data;
    }
}
