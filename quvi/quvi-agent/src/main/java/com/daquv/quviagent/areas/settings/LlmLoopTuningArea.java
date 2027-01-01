package com.daquv.quviagent.areas.settings;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.contract.LlmSettingsApi;
import com.daquv.quviagent.llmsetting.LlmSettingsOperations;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.settings.SettingPermissions;
import com.daquv.quviagent.settings.SystemAdmins;
import com.daquv.quviagent.words.Words;

/**
 * 설정 화면 LLM 탭의 루프 조정 — 한 턴이 돌 수 있는 회차·같은 호출의 반복·창 초과 복구·압축 임계·헛도는 경고·도구 호출·서브에이전트, 기본 채팅의 두 한도.
 * 칸을 비우면 제품 기본값이다.
 */
@Component
class LlmLoopTuningArea extends SystemAdminArea {

    private final LlmSettingsOperations llm;

    LlmLoopTuningArea(SystemAdmins admins, LlmSettingsOperations llm) {
        super(admins);
        this.llm = llm;
    }

    @Override
    public String name() {
        return "llm-loop-tuning";
    }

    @Override
    Optional<String> delegatedTo() {
        return Optional.of(SettingPermissions.LLM_CONFIGURE);
    }

    @Override
    public String summary() {
        return "How far one turn's loop may go: iteration limit, repeated call limit, overflow recoveries, "
                + "compaction ratio, the warnings for a loop that is going nowhere, tool call limit, subagents, and "
                + "the two limits of a default chat";
    }

    @Override
    public String screen() {
        return "Deployment settings, model loop";
    }

    @Override
    public Set<String> ops() {
        return Set.of("set", "delete");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("maxIterations", "number", "Rounds one turn may take before it must answer; empty or 0 "
                        + "means unlimited"),
                SettingField.of("maxRepeatedFailures", "number", "How many times the same call may come back with the "
                        + "same result before the loop stops; empty or 0 uses the default"),
                SettingField.of("maxOverflowRecoveries", "number", "How many times one turn folds its history and "
                        + "retries after the model's window overflows; 0 does not recover"),
                SettingField.of("compactRatio", "number", "Share of the input window at which history is folded, "
                        + "0 to 1; 0 never folds"),
                SettingField.of("compactAhead", "boolean", "Summarize the history in the background shortly before it "
                        + "must be folded, so that a turn does not wait for it; may make one more model call at the same "
                        + "time; empty is on"),
                SettingField.of("noProgressWarnAfter", "number", "Warn when a tool returns the same shape of result "
                        + "this many times in a row; below 2 is off"),
                SettingField.of("sameToolWarnAfter", "number", "Warn each time the same tool has been called this many "
                        + "times in a turn; below 2 is off"),
                SettingField.of("finalOnLimit", "boolean", "At a limit, ask the model for one last answer without "
                        + "tools instead of ending with a stock line"),
                SettingField.of("maxToolCalls", "number", "Tool calls one turn may make, subagents' share included; "
                        + "empty or 0 uses the default"),
                SettingField.of("maxSubagents", "number", "Subagents that may run at once; 0 turns subagents off; "
                        + "empty uses the default"),
                SettingField.of("subagentSeconds", "number", "Seconds a subagent may run when it is given no budget; "
                        + "empty or 0 uses the default"),
                SettingField.of("maxSubSessions", "number", "Sub-sessions one person's default chat may run at once; "
                        + "empty or 0 means unlimited"),
                SettingField.of("maxReportTurns", "number", "Turns a default chat may take in a row on its sub-sessions' "
                        + "results with no word from the person; later results wait for the person's next message; "
                        + "empty or 0 uses the default"),
                SettingField.of("toolTimeoutSeconds", "number", "Seconds one tool call may run; 0 means unlimited; "
                        + "empty uses the default"));
    }

    @Override
    public Object read(String person) {
        return llm.view(person).loop();
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        LlmSettingsApi.LoopTuning now = llm.view(person).loop();
        List<ConfirmCard.Change> changes = list();
        if ("delete".equals(edit.op())) {
            diff(changes, now, new LlmSettingsApi.LoopTuningSave(null, null, null, null, null, null, null, null, null, null,
                    null, null, null, null));
            return new SettingPlan(null, changes, null, null);
        }
        diff(changes, now, save(edit, now));
        return new SettingPlan(null, changes, Words.say("card.effect.llm-loop-tuning.set"), null);
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        return LlmProvidersArea.guarded(() -> {
            if ("delete".equals(edit.op())) {
                return llm.restoreLoopTuning(person).loop();
            }
            return llm.saveLoopTuning(person, save(edit, llm.view(person).loop())).loop();
        });
    }

    // 화면은 모든 칸을 한 번에 저장한다 — 빠진 칸은 지금 값이고, null 로 준 칸은 비운다.
    private static LlmSettingsApi.LoopTuningSave save(SettingEdit edit, LlmSettingsApi.LoopTuning now) {
        var v = edit.values();
        return new LlmSettingsApi.LoopTuningSave(
                v.containsKey("maxIterations") ? integer("maxIterations", edit.value("maxIterations"))
                        : now.maxIterations(),
                v.containsKey("maxRepeatedFailures") ? integer("maxRepeatedFailures",
                        edit.value("maxRepeatedFailures")) : now.maxRepeatedFailures(),
                v.containsKey("maxOverflowRecoveries") ? integer("maxOverflowRecoveries",
                        edit.value("maxOverflowRecoveries")) : now.maxOverflowRecoveries(),
                v.containsKey("compactRatio") ? ratio(edit.value("compactRatio")) : now.compactRatio(),
                v.containsKey("noProgressWarnAfter") ? integer("noProgressWarnAfter",
                        edit.value("noProgressWarnAfter")) : now.noProgressWarnAfter(),
                v.containsKey("sameToolWarnAfter") ? integer("sameToolWarnAfter", edit.value("sameToolWarnAfter"))
                        : now.sameToolWarnAfter(),
                v.containsKey("finalOnLimit") ? flag("finalOnLimit", edit.value("finalOnLimit")) : now.finalOnLimit(),
                v.containsKey("maxToolCalls") ? integer("maxToolCalls", edit.value("maxToolCalls"))
                        : now.maxToolCalls(),
                v.containsKey("maxSubagents") ? integer("maxSubagents", edit.value("maxSubagents"))
                        : now.maxSubagents(),
                v.containsKey("subagentSeconds") ? integer("subagentSeconds", edit.value("subagentSeconds"))
                        : now.subagentSeconds(),
                v.containsKey("maxSubSessions") ? integer("maxSubSessions", edit.value("maxSubSessions"))
                        : now.maxSubSessions(),
                v.containsKey("maxReportTurns") ? integer("maxReportTurns", edit.value("maxReportTurns"))
                        : now.maxReportTurns(),
                v.containsKey("toolTimeoutSeconds") ? integer("toolTimeoutSeconds", edit.value("toolTimeoutSeconds"))
                        : now.toolTimeoutSeconds(),
                v.containsKey("compactAhead") ? flag("compactAhead", edit.value("compactAhead"))
                        : now.compactAhead());
    }

    private static Double ratio(Object v) {
        if (v == null) {
            return null;
        }
        try {
            return v instanceof Number n ? n.doubleValue() : Double.valueOf(String.valueOf(v).strip());
        } catch (NumberFormatException e) {
            throw SettingRefusal.invalid("'compactRatio' must be a number");
        }
    }

    // 비운 칸은 그 칸의 제품 기본값이 서므로 카드에는 (없음) 이 아니라 그 사실이 보이게 기본값을 곁들인다.
    private static void diff(List<ConfirmCard.Change> out, LlmSettingsApi.LoopTuning now,
                             LlmSettingsApi.LoopTuningSave next) {
        LlmSettingsApi.LoopTuning d = now.defaults();
        row(out, "maxIterations", now.maxIterations(), next.maxIterations(), d.maxIterations());
        row(out, "maxRepeatedFailures", now.maxRepeatedFailures(), next.maxRepeatedFailures(), d.maxRepeatedFailures());
        row(out, "maxOverflowRecoveries", now.maxOverflowRecoveries(), next.maxOverflowRecoveries(),
                d.maxOverflowRecoveries());
        row(out, "compactRatio", now.compactRatio(), next.compactRatio(), d.compactRatio());
        row(out, "noProgressWarnAfter", now.noProgressWarnAfter(), next.noProgressWarnAfter(), d.noProgressWarnAfter());
        row(out, "sameToolWarnAfter", now.sameToolWarnAfter(), next.sameToolWarnAfter(), d.sameToolWarnAfter());
        row(out, "finalOnLimit", now.finalOnLimit(), next.finalOnLimit(), d.finalOnLimit());
        row(out, "maxToolCalls", now.maxToolCalls(), next.maxToolCalls(), d.maxToolCalls());
        row(out, "maxSubagents", now.maxSubagents(), next.maxSubagents(), d.maxSubagents());
        row(out, "subagentSeconds", now.subagentSeconds(), next.subagentSeconds(), d.subagentSeconds());
        row(out, "maxSubSessions", now.maxSubSessions(), next.maxSubSessions(), d.maxSubSessions());
        row(out, "maxReportTurns", now.maxReportTurns(), next.maxReportTurns(), d.maxReportTurns());
        row(out, "toolTimeoutSeconds", now.toolTimeoutSeconds(), next.toolTimeoutSeconds(), d.toolTimeoutSeconds());
        row(out, "compactAhead", now.compactAhead(), next.compactAhead(), d.compactAhead());
    }

    private static void row(List<ConfirmCard.Change> out, String field, Object now, Object next, Object productDefault) {
        changed(out, field, shownOrDefault(field, now, productDefault), shownOrDefault(field, next, productDefault));
    }

    private static CardValue shownOrDefault(String field, Object value, Object productDefault) {
        if (value == null) {
            return said(productDefault + " (default)", byDefault(field, productDefault));
        }
        String meaning = meaning(field, value, productDefault);
        return meaning == null ? CardValue.of(value) : CardValue.coded(value, meaning);
    }

    private static String byDefault(String field, Object productDefault) {
        String meaning = meaning(field, productDefault, null);
        return Words.say("card.value.byDefault", "value", meaning == null ? CardValue.of(productDefault).said() : meaning);
    }

    /** 수가 그 수로 읽히지 않는 값의 뜻 — 없으면 null. */
    private static String meaning(String field, Object value, Object productDefault) {
        double number = value instanceof Number n ? n.doubleValue() : 0;
        if (value instanceof Boolean) {
            return null;
        }
        return switch (field) {
            case "maxIterations", "maxSubSessions", "toolTimeoutSeconds" ->
                    number <= 0 ? Words.say("card.value.noLimit") : null;
            case "noProgressWarnAfter", "sameToolWarnAfter" -> number < 2 ? Words.say("card.value.off") : null;
            case "maxOverflowRecoveries", "compactRatio", "maxSubagents" -> value != null && number == 0
                    ? Words.say("card.value.off") : null;
            case "maxRepeatedFailures", "maxToolCalls", "subagentSeconds", "maxReportTurns" -> number <= 0
                    && productDefault != null ? byDefault(field, productDefault) : null;
            case "finalOnLimit", "compactAhead" -> Words.say("card.value.on");
            default -> null;
        };
    }
}
