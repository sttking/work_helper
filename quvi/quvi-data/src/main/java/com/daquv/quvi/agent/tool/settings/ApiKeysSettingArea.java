package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData.Change;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.auth.ApiKeyResponse;
import com.daquv.quvi.entity.ApiKeyStatus;
import com.daquv.quvi.service.auth.ApiKeyService;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * API Key — API Key 화면이 하는 일, 목록과 폐기. System Admin 만 연다.
 *
 * <p>함정: 발급(add)을 두지 않는다. API Key 는 공급자의 오프라인 서명으로만 만들어지고 이 배포에는 발급하는 저장이 없다 — 여기 두면
 * 화면에 없는 "만들기" 가 agent 에만 생긴다. 목록에는 화면처럼 앞 몇 자(preview)만 싣고 key 는 저장된 적이 없다.
 */
@Component
public class ApiKeysSettingArea implements SettingArea {

    private final ApiKeyService service;

    public ApiKeysSettingArea(ApiKeyService service) {
        this.service = service;
    }

    @Override
    public String name() {
        return "apiKeys";
    }

    @Override
    public String summary() {
        return "API Keys: the keys outside systems and MCP clients call this deployment with — name, first characters, "
                + "issue time, expiry and state, never the key. delete revokes one. A new key is not issued here: "
                + "Daquv signs it offline and it is registered by the DBA or the deployment settings.";
    }

    @Override
    public String screen() {
        return "API Key screen";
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
        return Set.of(SettingEdit.DELETE);
    }

    @Override
    public List<SettingField> fields() {
        return List.of();
    }

    @Override
    public Object read(SettingScope scope) {
        return service.list().stream().map(ApiKeysSettingArea::row).toList();
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        ApiKeyResponse key = find(edit.id());
        if (key.getStatus() == ApiKeyStatus.REVOKED) {
            throw new SettingRefusal(ToolResponse.NO_OP_EDIT, "API Key " + label(key) + " is already revoked — "
                    + "nothing to change.");
        }
        return SettingPlan.of(label(key), List.of(Change.named(Said.data(label(key)), CardValue.word("value.exists"),
                        CardValue.word("value.revoked"))))
                .effect(Said.of("effect.apiKeys.delete")).warning(Said.of("warn.cannotBeUndone"));
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        ApiKeyResponse key = find(edit.id());
        service.revoke(key.getId());
        return row(find(edit.id()));
    }

    private ApiKeyResponse find(String id) {
        if (id == null || id.isBlank()) {
            throw SettingRefusal.missing("id is required: an API Key id ReadResources returned for area " + name() + ".");
        }
        return service.list().stream().filter(k -> String.valueOf(k.getId()).equals(id.strip())).findFirst()
                .orElseThrow(() -> SettingRefusal.notFound("API Key", id));
    }

    private static Map<String, Object> row(ApiKeyResponse k) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", String.valueOf(k.getId()));
        row.put("keyName", k.getKeyName());
        row.put("preview", k.getApiKeyPreview());
        row.put("status", k.getStatus() == null ? null : k.getStatus().name());
        row.put("expired", k.isExpired());
        row.put("createdAt", k.getCreatedAt());
        row.put("expiresAt", k.getExpiresAt());
        row.put("lastUsedAt", k.getLastUsedAt());
        return row;
    }

    private static String label(ApiKeyResponse k) {
        String name = k.getKeyName() == null || k.getKeyName().isBlank() ? "#" + k.getId() : k.getKeyName();
        return k.getApiKeyPreview() == null ? name : name + " (" + k.getApiKeyPreview() + ")";
    }
}
