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
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.settings.PersonalMcpServerSetting;
import com.daquv.quviagent.settings.PersonalMcpServerSetting.Limits;
import com.daquv.quviagent.settings.SystemAdmins;
import com.daquv.quviagent.words.Words;

/** 사람이 스스로 등록하는 MCP Server({@link MyMcpServersArea})에 배포가 거는 것 — 화면은 없고 대화로만 한다. */
@Component
class PersonalMcpServersArea extends SystemAdminArea {

    private static final String ENABLED = "enabled";
    private static final String HOSTS = "allowedHosts";
    private static final String PRIVATE = "privateAddresses";

    private final PersonalMcpServerSetting setting;

    PersonalMcpServersArea(SystemAdmins admins, PersonalMcpServerSetting setting) {
        super(admins);
        this.setting = setting;
    }

    @Override
    public String name() {
        return "personal-mcp-servers";
    }

    @Override
    Optional<String> delegatedTo() {
        return Optional.empty();
    }

    @Override
    public String summary() {
        return "Whether people may register MCP Servers for themselves (area my-mcp-servers), at which hosts, and whether at "
                + "addresses of the internal network. It holds at once for the ones registered already. To close it for some "
                + "people only, a Group turns off PERSONAL_MCP_SERVERS";
    }

    @Override
    public String screen() {
        return "Deployment settings, MCP Servers people register for themselves";
    }

    @Override
    public Set<String> ops() {
        return Set.of("set");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of(ENABLED, "boolean", "false: nobody registers one and the ones registered are not attached"),
                SettingField.of(HOSTS, "string", "the only hosts they may be at, separated by commas: api.example.com, or "
                        + "*.example.com for everything under it; empty text: any host"),
                SettingField.of(PRIVATE, "boolean", "true: they may also be at addresses of the internal network. Anyone "
                        + "signed in can then make this deployment call an internal address, so name the hosts too"));
    }

    @Override
    public Object read(String person) {
        Limits now = setting.limits();
        return Map.of(ENABLED, now.enabled(), HOSTS, String.join(", ", now.hosts()), PRIVATE, now.privateAddresses());
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        Limits now = setting.limits();
        Limits next = wanted(now, edit);
        List<ConfirmCard.Change> changes = list();
        changedNamed(changes, ENABLED, Words.say("card.item.personal-mcp-servers.enabled"), now.enabled(), next.enabled());
        changed(changes, HOSTS, hosts(now), hosts(next));
        changed(changes, PRIVATE, now.privateAddresses(), next.privateAddresses());
        return new SettingPlan(null, changes, null, next.privateAddresses() && next.hosts().isEmpty()
                ? Words.say("card.warning.personal-mcp-servers.anyInternal") : null);
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        try {
            setting.change(person, wanted(setting.limits(), edit));
        } catch (SystemAdmins.Refused e) {
            throw SettingRefusal.forbidden(e.getMessage());
        }
        return read(person);
    }

    private static Limits wanted(Limits now, SettingEdit edit) {
        if (List.of(ENABLED, HOSTS, PRIVATE).stream().noneMatch(edit.values()::containsKey)) {
            throw SettingRefusal.missing("name what to change: " + ENABLED + ", " + HOSTS + " or " + PRIVATE);
        }
        Boolean enabled = flag(ENABLED, edit.value(ENABLED));
        Boolean privateAddresses = flag(PRIVATE, edit.value(PRIVATE));
        try {
            return new Limits(enabled == null ? now.enabled() : enabled,
                    edit.values().containsKey(HOSTS) ? PersonalMcpServerSetting.hosts(edit.text(HOSTS)) : now.hosts(),
                    privateAddresses == null ? now.privateAddresses() : privateAddresses);
        } catch (IllegalArgumentException e) {
            throw SettingRefusal.invalid(e.getMessage());
        }
    }

    private static CardValue hosts(Limits limits) {
        return limits.hosts().isEmpty() ? CardValue.word("anyHost") : CardValue.of(String.join(", ", limits.hosts()));
    }
}
