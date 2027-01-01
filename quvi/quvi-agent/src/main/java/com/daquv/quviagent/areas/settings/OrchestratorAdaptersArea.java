package com.daquv.quviagent.areas.settings;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.settings.OrchestratorAdapterOperations;
import com.daquv.quviagent.settings.OrchestratorAdapterSettingsService;
import com.daquv.quviagent.settings.SettingRejectedException;
import com.daquv.quviagent.settings.SettingPermissions;
import com.daquv.quviagent.settings.SystemAdmins;
import com.daquv.quviagent.words.Words;

/** Claude Code·Codex 오케스트레이터 어댑터의 런타임 설정 — 기본 모델, 기본 effort, 요청/세션 열기 타임아웃. 칸을 비우면 제품 기본값이다. */
@Component
class OrchestratorAdaptersArea extends SystemAdminArea {

    private final OrchestratorAdapterOperations service;

    OrchestratorAdaptersArea(SystemAdmins admins, OrchestratorAdapterOperations service) {
        super(admins);
        this.service = service;
    }

    @Override
    public String name() {
        return "orchestrator-adapters";
    }

    @Override
    Optional<String> delegatedTo() {
        return Optional.of(SettingPermissions.ORCHESTRATOR_ADAPTER_CONFIGURE);
    }

    @Override
    public String summary() {
        return "Runtime settings of the Claude Code and Codex orchestrator adapters: default model, default effort, "
                + "request timeout and session open timeout. The id is the adapter ('claude' or 'codex')";
    }

    @Override
    public String screen() {
        return "Claude/Codex adapter settings";
    }

    @Override
    public Set<String> ops() {
        return Set.of("set", "delete");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("model", "string", "Default model name for sessions on this adapter; empty or null "
                        + "uses the adapter's own default"),
                SettingField.of("effort", "string", "Default reasoning effort; empty or null leaves it to the adapter")
                        .oneOf(List.of("none", "low", "medium", "high")),
                SettingField.of("requestTimeoutSeconds", "number", "Timeout for adapter requests in seconds (5-600); "
                        + "empty or null uses the default (30)"),
                SettingField.of("openTimeoutSeconds", "number", "Timeout for opening or resuming an adapter session "
                        + "in seconds (5-600); empty or null uses the default (60)"));
    }

    @Override
    public Object read(String person) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (String adapter : OrchestratorAdapterSettingsService.ADAPTERS) {
            result.put(adapter, service.view(adapter));
        }
        return result;
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        String kind = requireAdapter(edit);
        OrchestratorAdapterSettingsService.View now = service.view(kind);
        String called = CardValue.code("adapter", kind).said();
        String effect = Words.say("card.effect.orchestrator-adapters");
        List<ConfirmCard.Change> changes = list();
        if ("delete".equals(edit.op())) {
            diff(changes, now, new OrchestratorAdapterSettingsService.Request(null, null, null, null));
            return new SettingPlan(called, changes, effect, null);
        }
        OrchestratorAdapterSettingsService.Request next = nextRequest(edit, now.values());
        diff(changes, now, next);
        return new SettingPlan(called, changes, effect, null);
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        String kind = requireAdapter(edit);
        return guard(() -> {
            if ("delete".equals(edit.op())) {
                return service.restore(person, kind);
            }
            return service.save(person, kind, nextRequest(edit, service.view(kind).values()));
        });
    }

    private static String requireAdapter(SettingEdit edit) {
        if (edit.id() == null || edit.id().isBlank()) {
            throw SettingRefusal.missing("'id' ('claude' or 'codex') is required");
        }
        return guard(() -> OrchestratorAdapterSettingsService.normalizeKind(edit.id()));
    }

    private static OrchestratorAdapterSettingsService.Request nextRequest(
            SettingEdit edit, OrchestratorAdapterSettingsService.Request now) {
        Map<String, Object> v = edit.values();
        return new OrchestratorAdapterSettingsService.Request(
                v.containsKey("model") ? text(edit.value("model")) : now.model(),
                v.containsKey("effort") ? text(edit.value("effort")) : now.effort(),
                v.containsKey("requestTimeoutSeconds")
                        ? integer("requestTimeoutSeconds", edit.value("requestTimeoutSeconds"))
                        : now.requestTimeoutSeconds(),
                v.containsKey("openTimeoutSeconds")
                        ? integer("openTimeoutSeconds", edit.value("openTimeoutSeconds"))
                        : now.openTimeoutSeconds());
    }

    private static void diff(List<ConfirmCard.Change> out, OrchestratorAdapterSettingsService.View now,
                             OrchestratorAdapterSettingsService.Request next) {
        OrchestratorAdapterSettingsService.Request cur = now.values();
        OrchestratorAdapterSettingsService.Defaults d = now.defaults();
        row(out, "model", cur.model(), next.model(), d.model());
        row(out, "effort", cur.effort(), next.effort(), d.effort());
        row(out, "requestTimeoutSeconds", cur.requestTimeoutSeconds(), next.requestTimeoutSeconds(),
                d.requestTimeoutSeconds());
        row(out, "openTimeoutSeconds", cur.openTimeoutSeconds(), next.openTimeoutSeconds(), d.openTimeoutSeconds());
    }

    private static void row(List<ConfirmCard.Change> out, String field, Object now, Object next, Object productDefault) {
        changed(out, field, orDefault(field, now, productDefault), orDefault(field, next, productDefault));
    }

    private static CardValue orDefault(String field, Object value, Object productDefault) {
        if (value != null && !String.valueOf(value).isEmpty()) {
            return said(field, value);
        }
        if (productDefault == null) {
            return CardValue.word("adapterDefault");
        }
        CardValue d = said(field, productDefault);
        return new CardValue(Words.english("card.value.defaultOf", "value", d.raw()),
                Words.say("card.value.defaultOf", "value", d.said()), d.coded());
    }

    private static CardValue said(String field, Object value) {
        return value instanceof Integer seconds
                ? new CardValue(String.valueOf(seconds), Words.say("card.value.seconds", "count", seconds), false)
                : CardValue.code(field, value);
    }

    private static <T> T guard(Supplier<T> call) {
        try {
            return call.get();
        } catch (SettingRejectedException e) {
            throw SettingRefusal.invalid(e.getMessage());
        }
    }
}
