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
import com.daquv.quviagent.settings.DeploymentSettingsOperations;
import com.daquv.quviagent.settings.SystemAdmins;
import com.daquv.quviagent.words.Words;

/** 이 배포의 사람들이 자기 memory·skill 을 쓰는가 — 화면은 없고 대화에서만 바꾼다. */
@Component
class PersonalContextSettingArea extends SystemAdminArea {

    private final DeploymentSettingsOperations settings;

    PersonalContextSettingArea(SystemAdmins admins, DeploymentSettingsOperations settings) {
        super(admins);
        this.settings = settings;
    }

    @Override
    public String name() {
        return "personal-context-setting";
    }

    @Override
    Optional<String> delegatedTo() {
        return Optional.empty();
    }

    @Override
    public String summary() {
        return "Whether the people of this deployment use their own Memory and Skills, and Skills picked from the market: "
                + "on unless turned off here, for everyone whatever their roles or Universe. The items themselves are "
                + "ListContexts' area personal-context";
    }

    @Override
    public String screen() {
        return "Deployment settings, Personal Memory and Skills";
    }

    @Override
    public Set<String> ops() {
        return Set.of("set");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(SettingField.required("enabled", "boolean", "false: nobody registers a Memory or Skill of their "
                + "own or picks a market Skill, and those that exist stay but load into no turn"));
    }

    @Override
    public Object read(String person) {
        return Map.of("enabled", settings.personalContext(person));
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        boolean next = enabled(edit);
        List<ConfirmCard.Change> changes = list();
        changedNamed(changes, "enabled", Words.say("card.item.personal-context-setting.enabled"),
                settings.personalContext(person), next);
        return new SettingPlan(null, changes, Words.say("card.effect.personal-context-setting"),
                next ? null : Words.say("card.warning.personal-context-setting.off"));
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        try {
            return Map.of("enabled", settings.changePersonalContext(person, enabled(edit)));
        } catch (SystemAdmins.Refused e) {
            throw SettingRefusal.forbidden(e.getMessage());
        }
    }

    private static boolean enabled(SettingEdit edit) {
        Boolean enabled = flag("enabled", edit.value("enabled"));
        if (enabled == null) {
            throw SettingRefusal.missing("'enabled' is required");
        }
        return enabled;
    }
}
