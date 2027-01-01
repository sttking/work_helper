package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.CardSpeech;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.agent.tool.dto.EditSettingAreasArgs;
import com.daquv.quvi.agent.tool.settings.IssuedSecret;
import com.daquv.quvi.agent.tool.settings.SecretValues;
import com.daquv.quvi.agent.tool.settings.SettingAction;
import com.daquv.quvi.agent.tool.settings.SettingArea;
import com.daquv.quvi.agent.tool.settings.SettingApplied;
import com.daquv.quvi.agent.tool.settings.SettingAreas;
import com.daquv.quvi.agent.tool.settings.SettingEdit;
import com.daquv.quvi.agent.tool.settings.SettingField;
import com.daquv.quvi.agent.tool.settings.SettingPlan;
import com.daquv.quvi.agent.tool.settings.SettingRefusal;
import com.daquv.quvi.agent.tool.settings.SettingScope;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.atrest.AgeMessage;
import org.springframework.http.HttpStatus;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * 설정 카드 의 영역 쪽 — 첫 호출은 거절될 것을 미리 거절하고 카드를 세우며, 카드를 누른 사람의 호출만 영역의 저장에 닿는다.
 * 비밀 칸의 값은 tool 인자로 오지 않는다: 카드의 입력창에서 사람이 넣어 [적용] 과 따로 실린다. 저장이 발급한 비밀도 tool 결과로
 * 돌아가지 않는다: 누른 사람의 카드로만 간다.
 */
final class SettingAreaEdit {

    // 칸의 바뀜이 없어도 일이 있는 op — 그 행에 하는 일 자체가 바뀜이다.
    private static final Set<String> ACTIONS = Set.of(SettingEdit.ADD, SettingEdit.DELETE, SettingEdit.ENABLE,
            SettingEdit.DISABLE, SettingEdit.APPROVE, SettingEdit.REJECT, SettingEdit.REOPEN, SettingEdit.RUN,
            SettingEdit.SEND, SettingEdit.RESTORE, SettingEdit.REVERT, SettingEdit.REPLAY,
            SettingEdit.DROP_OBJECT);

    private final SettingAreas areas;
    private final SettingAreaParts parts;

    SettingAreaEdit(SettingAreas areas, SettingAreaParts parts) {
        this.areas = areas;
        this.parts = parts;
    }

    String handle(ToolState state, String toolName, EditSettingAreasArgs args, Long universeId) {
        String name = args.area();
        if (args.settings() != null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "settings is only for the Settings screen's values "
                    + "(area empty or `settings`); area " + name + " takes values");
        }
        if (SettingAreas.PERMISSION_SETTINGS.containsKey(name)) {
            return ToolResponse.error(ToolResponse.NOT_PERMITTED, SettingAreas.PERMISSION_SETTINGS.get(name)
                    + " Nothing was changed.");
        }
        SettingArea area = areas.find(name).orElse(null);
        if (area == null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, areas.unknown(name));
        }
        if (area.ops().isEmpty() && parts.of(area, SettingAreaParts.BUTTONS).isEmpty() && area.tests().isEmpty()) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "area " + name + " is read only, as the "
                    + area.screen() + " changes nothing; nothing was changed.");
        }
        String refused = refusedRole(area);
        if (refused != null) {
            return ToolResponse.error(ToolResponse.NOT_AUTHORIZED, refused);
        }
        String op = args.op();
        if (op == null || op.isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "op is required for area " + name + ": one of "
                    + parts.ops(area));
        }
        SettingAreaPart button = parts.find(area, op, SettingAreaParts.BUTTONS);
        if (button != null) {
            return press(state, toolName, args, universeId, button);
        }
        if (!area.ops().contains(op)) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "area " + name + " takes op " + parts.ops(area)
                    + ", not `" + op + "`");
        }
        Map<String, Object> values = SettingEdit.currentFields(args.values());
        // 카드가 들고 온 칸은 [적용] 에서만 읽는다 — agent 가 넘긴 것으로 남의 작업 공간을 가리키지 못하게
        if (values.containsKey(SettingEdit.CARD) && !state.isConfirmCardApply()) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, SettingEdit.CARD + " is filled by the card; do not "
                    + "pass it.");
        }
        Map<String, Object> fieldValues = new LinkedHashMap<>(values);
        fieldValues.remove(SettingEdit.CARD);
        List<String> secretFields = new ArrayList<>();
        String invalid = checkFields(area, fieldValues, secretFields);
        if (invalid != null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, invalid);
        }
        // Version 의 값은 설정 화면의 Version 칸처럼 이 대화의 Branch 에 쓴다 — main 위에서는 카드도 세우지 않는다.
        if (area.onBranch()) {
            String required = state.branchRequired();
            if (required != null) {
                return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, required);
            }
            state.beforeBranchWrite();
        }
        SettingEdit edit = new SettingEdit(op, args.id(), values);
        // Branch 를 처음 쓰는 호출은 위에서 versionId 가 fork 로 바뀐다 — scope 는 그 뒤에 만든다.
        SettingScope scope = new SettingScope(state.getUserId(), universeId, state.getVersionId(), state.getSessionId());
        Map<String, String> secrets = Map.of();
        try {
            SettingPlan plan = area.plan(scope, edit);
            if (plan.changes().isEmpty() && secretFields.isEmpty() && !ACTIONS.contains(op)) {
                return ToolResponse.error(ToolResponse.NO_OP_EDIT, "These values are already set — nothing to change.");
            }
            boolean issues = !plan.issues().isEmpty();
            // 비밀이 걸린 카드도 MCP 에서 세운다 — 그 표면은 카드를 사람에게 링크로 열어 값이 client 를 지나지 않는다.
            if (!state.confirms(args.confirm())) {
                EditSettingAreasArgs card = args;
                if (!plan.carry().isEmpty()) {
                    Map<String, Object> carried = new LinkedHashMap<>(fieldValues);
                    carried.put(SettingEdit.CARD, plan.carry());
                    card = new EditSettingAreasArgs(args.settings(), args.area(), args.op(), args.id(), carried,
                            args.confirm(), args.test());
                }
                return ToolResponse.success(ConfirmRequiredData.forSettingArea(plan.target().english(),
                        plan.changes(), secretFields, plan.issues(), speech(area.name(), op, plan), area.screen(),
                        area.onBranch(), state, toolName, card));
            }
            // 원문을 보일 카드가 없는 누름(MCP 에서 form 으로 받은 답)은 발급하지 않는다 — 그 결과는 client 의 agent 가 읽는다.
            if (issues && state.getIssuedSecrets() == null) {
                return ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE, "This save issues " + String.join(", ",
                        plan.issues()) + ", which is shown only to the person on the confirmation card. Nothing was "
                        + "changed; call the tool again so the card opens for the person.");
            }
            secrets = typedSecrets(state, secretFields);
            Object saved = area.apply(scope, edit, secrets);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("message", "Applied: " + op + " on " + name + " " + plan.target().english() + ".");
            if (saved instanceof SettingApplied applied) {
                saved = applied.result();
                // 카드가 없는 누름에 plan 이 내다보지 못한 발급이 와도 원문은 결과로 새지 않고 버려진다.
                if (!applied.issued().isEmpty() && state.getIssuedSecrets() != null) {
                    state.getIssuedSecrets().addAll(applied.issued());
                    data.put("issued", applied.issued().stream().map(SettingAreaEdit::identified).toList());
                    data.put("message", data.get("message") + " The issued value was shown once to the person on "
                            + "the card and is not in this result; it cannot be shown again.");
                }
            }
            data.put("result", saved);
            return ToolResponse.success(data);
        } catch (SettingRefusal r) {
            return ToolResponse.error(r.code(), masked(r.getMessage(), secrets));
        } catch (BusinessException e) {
            HttpStatus status = e.getHttpStatus();
            if (status == null || status.is5xxServerError()) {
                throw e;
            }
            String code = status == HttpStatus.FORBIDDEN || status == HttpStatus.UNAUTHORIZED
                    ? ToolResponse.NOT_AUTHORIZED : ToolResponse.INVALID_ARGUMENT;
            return ToolResponse.error(code, name + ": " + masked(e.getMessage(), secrets) + " Nothing was changed.");
        }
    }

    private static CardSpeech speech(String area, String op, SettingPlan plan) {
        Said lead = plan.lead() != null ? plan.lead() : Said.of("lead." + area + "." + op, "target", plan.target());
        return new CardSpeech(lead, plan.effect(), plan.warning(), plan.forAgent());
    }

    // 화면의 버튼 — 칸은 그 버튼이 적은 것만 받는다. 누름은 카드가 실은 인자 그대로라(버튼이 지은 취소 토큰 등) 다시 재지 않는다.
    private static String press(ToolState state, String toolName, EditSettingAreasArgs args, Long universeId,
                                SettingAreaPart button) {
        SettingAction action = SettingAreaParts.action(button, args.op(), SettingAreaParts.BUTTONS);
        if (!state.confirms(args.confirm())) {
            Set<String> untaken = new TreeSet<>();
            if (args.id() != null && !action.takes("id")) {
                untaken.add("id");
            }
            (args.values() == null ? Map.<String, Object>of() : args.values()).forEach((k, v) -> {
                if (v != null && ("id".equals(k) || !action.takes(k))) {
                    untaken.add("values." + k);
                }
            });
            if (!untaken.isEmpty()) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "op " + args.op() + " of area " + args.area()
                        + " does not take " + untaken + "; it takes " + action.takes().stream()
                        .map(f -> "id".equals(f.name()) ? "id" : "values." + f.name()).toList());
            }
        }
        try {
            return button.press(state, toolName, args, universeId);
        } catch (ReadToolResponse.Rejected e) {
            return e.response;
        }
    }

    // 첫 호출(대화의 사람)과 누름(누른 사람) 모두 그 화면의 저장과 같은 역할로 잰다 — 누를 수 없는 사람에게 카드를 세우지 않는다.
    static String refusedRole(SettingArea area) {
        Set<QuviRole> held = QuviRole.expand(AuthContext.getCurrentRoles());
        if (held.stream().anyMatch(area.editors()::contains)) {
            // Version 의 값은 화면의 저장도 VersionWriteGuard 에서 Semantic Layer 단계를 함께 잰다.
            if (area.onBranch() && !held.contains(QuviRole.SL_EDITOR)) {
                return "Changing " + area.name() + " also takes a Semantic Layer level (SL_EDITOR or above), as on the "
                        + area.screen() + " — nothing was changed.";
            }
            return null;
        }
        String who = area.editors().stream().map(QuviRole::name).sorted().collect(Collectors.joining(" or "));
        return "Changing " + area.name() + " takes " + who + ", as on the " + area.screen() + " — nothing was changed.";
    }

    private static String checkFields(SettingArea area, Map<String, Object> values, List<String> secretFields) {
        Map<String, SettingField> fields = new LinkedHashMap<>();
        area.fields().forEach(f -> fields.put(f.name(), f));
        for (Map.Entry<String, Object> e : values.entrySet()) {
            SettingField field = fields.get(e.getKey());
            if (field == null) {
                return "area " + area.name() + " has no field `" + e.getKey() + "`. Fields: " + fields.keySet();
            }
            boolean marker = SettingEdit.isSecretMarker(e.getValue());
            if (field.secret()) {
                // 봉인된 값은 비밀이 아니다 — 그대로 카드의 값으로 간다. 열고 슬롯을 맞추는 것은 영역의 plan 이다.
                if (field.sealed() && e.getValue() instanceof String sealed && AgeMessage.looksArmored(sealed)) {
                    if (sealed.length() > SecretValues.MAX_LENGTH) {
                        return e.getKey() + " sealed value is longer than " + SecretValues.MAX_LENGTH + " characters";
                    }
                    continue;
                }
                if (!marker) {
                    return e.getKey() + " is a secret: pass {\"secret\": true} and the person types the value on the "
                            + "card" + (field.sealed() ? ", or pass a value sealed to this server (an armored age message "
                            + "made with the seal tool)" : "") + ". The value you passed was not used, but it is now in "
                            + "this conversation — tell the person to treat it as exposed.";
                }
                secretFields.add(e.getKey());
                continue;
            }
            if (marker) {
                return e.getKey() + " is not a secret field; pass its value";
            }
            String path = SecretValues.firstSecretLooking(e.getKey(), e.getValue());
            if (path != null) {
                return secretShapeRefusal(path, "Secret fields of " + area.name() + ": "
                        + area.fields().stream().filter(SettingField::secret).map(SettingField::name).toList() + ".");
            }
        }
        return null;
    }

    // 설정 화면의 값(EditSettingAreasHandler)도 같은 문장으로 거절한다 — 영역마다 말이 달라지지 않게.
    static String secretShapeRefusal(String path, String secretFields) {
        return "The value of " + path + " looks like a secret (a key, token, password or a URL carrying one), "
                + "so it is not taken as text. A secret goes only into a secret field, as {\"secret\": true}, "
                + "for the person to type on the card. " + secretFields;
    }

    private static Map<String, String> typedSecrets(ToolState state, List<String> secretFields) {
        Map<String, String> typed = state.getCardSecrets() == null ? Map.of() : state.getCardSecrets();
        Map<String, String> out = new LinkedHashMap<>();
        List<String> missing = new ArrayList<>();
        for (String field : secretFields) {
            String v = typed.get(field);
            if (v == null || v.isEmpty()) {
                missing.add(field);
            } else if (v.length() > SecretValues.MAX_LENGTH) {
                throw SettingRefusal.invalid(field + " is longer than " + SecretValues.MAX_LENGTH
                        + " characters — nothing was changed.");
            } else {
                out.put(field, v);
            }
        }
        if (!missing.isEmpty()) {
            throw new SettingRefusal(ToolResponse.PRECONDITION_NOT_MET, "The card's secret fields " + missing
                    + " were not typed in — nothing was changed.");
        }
        return out;
    }

    // agent 가 듣는 것은 무엇이 발급됐고 저장된 뒤 무엇으로 알아보는가까지다.
    private static Map<String, Object> identified(IssuedSecret secret) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", secret.name());
        if (secret.hint() != null) m.put("hint", secret.hint());
        return m;
    }

    // 저장이 거절하며 넘긴 문장에 넣은 값이 섞여 들어와도 대화에 남지 않게.
    private static String masked(String message, Map<String, String> secrets) {
        if (message == null) {
            return null;
        }
        String out = message;
        for (Map.Entry<String, String> e : secrets.entrySet()) {
            out = out.replace(e.getValue(), "***" + e.getKey() + "***");
        }
        return out;
    }
}
