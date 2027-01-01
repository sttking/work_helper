package com.daquv.quviagent.areas.settings;

import static com.daquv.quviagent.areas.AreaSupport.changedNamed;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.settings.McpServerSetting;
import com.daquv.quviagent.settings.SystemAdmins;
import com.daquv.quviagent.words.Words;

/** quring 자신의 MCP Server 를 여닫는 일 — 화면은 없고 대화로만 한다. */
@Component
class QuringMcpServerArea extends SystemAdminArea {

    private final McpServerSetting setting;

    QuringMcpServerArea(SystemAdmins admins, McpServerSetting setting) {
        super(admins);
        this.setting = setting;
    }

    @Override
    public String name() {
        return "own-mcp-server";
    }

    @Override
    Optional<String> delegatedTo() {
        return Optional.empty();
    }

    @Override
    public String summary() {
        return "Whether other deployments of this service and MCP clients may operate this one through its own MCP Server, each "
                + "person with their own sign-in and roles";
    }

    @Override
    public String screen() {
        return "Deployment settings, this deployment's own MCP Server";
    }

    @Override
    public Set<String> ops() {
        return Set.of("set");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(SettingField.of("open", "boolean", "true: people may connect it elsewhere, each by signing in "
                + "here; false: it answers nobody, connections made earlier included"));
    }

    @Override
    public Object read(String person) {
        return Map.of("open", setting.open());
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        List<ConfirmCard.Change> changes = list();
        changedNamed(changes, "open", Words.say("card.item.own-mcp-server.open"), setting.open(), wanted(edit));
        return SettingPlan.of(null, changes);
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        try {
            setting.change(person, wanted(edit));
        } catch (SystemAdmins.Refused e) {
            throw SettingRefusal.forbidden(e.getMessage());
        }
        return read(person);
    }

    private static boolean wanted(SettingEdit edit) {
        if (edit.value("open") instanceof Boolean open) {
            return open;
        }
        throw SettingRefusal.missing("'open' is true or false");
    }
}
