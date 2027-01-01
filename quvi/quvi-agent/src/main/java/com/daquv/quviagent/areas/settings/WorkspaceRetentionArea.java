package com.daquv.quviagent.areas.settings;

import java.util.List;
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
import com.daquv.quviagent.settings.SettingRejectedException;
import com.daquv.quviagent.settings.SystemAdmins;
import com.daquv.quviagent.settings.WorkspaceRetentionSettings;
import com.daquv.quviagent.words.Words;

/** 대화의 파일(첨부와 결과)을 며칠 보관하는가. */
@Component
class WorkspaceRetentionArea extends SystemAdminArea {

    private final DeploymentSettingsOperations settings;

    WorkspaceRetentionArea(SystemAdmins admins, DeploymentSettingsOperations settings) {
        super(admins);
        this.settings = settings;
    }

    @Override
    public String name() {
        return "workspace-retention";
    }

    @Override
    Optional<String> delegatedTo() {
        return Optional.empty();
    }

    @Override
    public String summary() {
        return "How many days a conversation's files, its result files and attachments, are kept after they were last used";
    }

    @Override
    public String screen() {
        return "Deployment settings, Conversation file retention";
    }

    @Override
    public Set<String> ops() {
        return Set.of("set");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(SettingField.required("days", "number", "Days to keep a conversation's files after any of them "
                + "was last added, read or changed; 0 keeps them forever. The conversation's text is not deleted. null "
                + "clears the saved value so the deployment's own value applies"));
    }

    @Override
    public Object read(String person) {
        return settings.workspaceRetention(person);
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        Integer days = days(edit);
        WorkspaceRetentionSettings.Current now = settings.workspaceRetention(person);
        int next = days != null ? days : now.deploymentDefault();
        List<ConfirmCard.Change> changes = list();
        changed(changes, "days", RoomsArea.kept(now.days()), RoomsArea.kept(next));
        // 더 오래 두거나 지우지 않게 바꾸는 것은 새로 지우는 것이 없다.
        boolean deletesMore = next > 0 && (now.days() == 0 || next < now.days());
        return new SettingPlan(null, changes, days == null
                ? Words.say("card.effect.workspace-retention.default", "days",
                        RoomsArea.kept(now.deploymentDefault()).said())
                : Words.say("card.effect.workspace-retention"),
                deletesMore ? Words.say("card.warning.workspace-retention", "days", next) : null);
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        try {
            return settings.changeWorkspaceRetention(person, days(edit));
        } catch (SettingRejectedException e) {
            throw SettingRefusal.invalid(e.getMessage());
        } catch (SystemAdmins.Refused e) {
            throw SettingRefusal.forbidden(e.getMessage());
        }
    }

    private static Integer days(SettingEdit edit) {
        if (!edit.values().containsKey("days")) {
            throw SettingRefusal.missing("'days' is required — a number, or null to use the deployment's value");
        }
        return integer("days", edit.value("days"));
    }
}
