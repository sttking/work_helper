package com.daquv.quviagent.areas.settings;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.contract.DeploymentSettingsApi;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.settings.DeploymentSettingsOperations;
import com.daquv.quviagent.settings.SettingRejectedException;
import com.daquv.quviagent.settings.SettingPermissions;
import com.daquv.quviagent.settings.SystemAdmins;
import com.daquv.quviagent.settings.WebSearchSettings;
import com.daquv.quviagent.areas.SettingRefusal;

/** 설정 화면의 웹 검색 탭 — 무엇으로 검색하는가. */
@Component
class WebSearchArea extends SystemAdminArea {

    private final DeploymentSettingsOperations settings;

    WebSearchArea(SystemAdmins admins, DeploymentSettingsOperations settings) {
        super(admins);
        this.settings = settings;
    }

    @Override
    public String name() {
        return "web-search";
    }

    @Override
    Optional<String> delegatedTo() {
        return Optional.of(SettingPermissions.WEB_SEARCH_CONFIGURE);
    }

    @Override
    public String summary() {
        return "What the deployment searches the web with: gemini, claude, openai or an attached MCP server's tool; "
                + "blank backend turns web search off";
    }

    @Override
    public String screen() {
        return "Deployment settings, Web search";
    }

    @Override
    public Set<String> ops() {
        return Set.of("set");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("backend", "string", "gemini, claude, openai or mcp; blank is off"),
                SettingField.of("model", "string", "The search model of a provider backend; blank is the language "
                        + "model's"),
                SettingField.of("mcpTool", "string", "The tool of the attached MCP server when backend is mcp"));
    }

    @Override
    public Object read(String person) {
        return settings.webSearch(person);
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        DeploymentSettingsApi.WebSearch now = settings.webSearch(person);
        List<ConfirmCard.Change> changes = list();
        for (String field : List.of("backend", "model", "mcpTool")) {
            // 저장은 null 을 "그대로 둔다"로 읽는다 — 비우는 값은 빈 글이다.
            if (edit.value(field) != null) {
                String before = switch (field) {
                    case "backend" -> now.backend();
                    case "model" -> now.model();
                    default -> now.mcpTool();
                };
                changed(changes, field, said(field, before), said(field, text(edit.value(field))));
            }
        }
        return SettingPlan.of(null, changes);
    }

    private static CardValue said(String field, String value) {
        if (value != null && !value.isEmpty()) {
            return CardValue.code(field, value);
        }
        return switch (field) {
            case "backend" -> CardValue.word("webSearchOff");
            case "model" -> CardValue.word("languageModel");
            default -> CardValue.none();
        };
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        try {
            return settings.changeWebSearch(person, new DeploymentSettingsApi.WebSearch(
                    edit.values().containsKey("backend") ? text(edit.value("backend")) : null,
                    edit.values().containsKey("model") ? text(edit.value("model")) : null,
                    edit.values().containsKey("mcpTool") ? text(edit.value("mcpTool")) : null, null));
        } catch (WebSearchSettings.Rejected | SettingRejectedException e) {
            throw SettingRefusal.invalid(e.getMessage());
        } catch (SystemAdmins.Refused e) {
            throw SettingRefusal.forbidden(e.getMessage());
        }
    }
}
