package com.daquv.quviagent.areas.settings;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.areas.AreaSupport;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.contract.DeploymentSettingsApi;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.settings.DeploymentSettingsOperations;
import com.daquv.quviagent.settings.SettingRejectedException;
import com.daquv.quviagent.settings.SettingPermissions;
import com.daquv.quviagent.settings.SystemAdmins;
import com.daquv.quviagent.words.Words;

/** 설정 화면의 대화 보관 탭 — 대화를 며칠 보관하는가. */
@Component
class ConversationRetentionArea extends SystemAdminArea {

    private final DeploymentSettingsOperations settings;

    ConversationRetentionArea(SystemAdmins admins, DeploymentSettingsOperations settings) {
        super(admins);
        this.settings = settings;
    }

    @Override
    public String name() {
        return "conversation-retention";
    }

    @Override
    Optional<String> delegatedTo() {
        return Optional.of(SettingPermissions.CONVERSATION_RETENTION_CONFIGURE);
    }

    @Override
    public String summary() {
        return "How many days conversations are kept before they are deleted whole, with their turns and records";
    }

    @Override
    public String screen() {
        return "Deployment settings, Conversation retention";
    }

    @Override
    public Set<String> ops() {
        return Set.of("set");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(SettingField.required("days", "number", "Days to keep a conversation after anything in it "
                + "last happened; 0 keeps every conversation forever. null clears the saved value so the "
                + "deployment's own value applies"));
    }

    @Override
    public Object read(String person) {
        return settings.conversationRetention(person);
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        Integer days = days(edit);
        DeploymentSettingsApi.ConversationRetention now = settings.conversationRetention(person);
        int next = days != null ? days : now.deploymentDefault();
        List<ConfirmCard.Change> changes = list();
        AreaSupport.changedNamed(changes, "days", Words.say("card.item.conversation-retention.days"),
                kept(now.days()), kept(next));
        String warning = next > 0 && next != now.days()
                ? Words.say("card.warn.conversation-retention.set", "days", next) : null;
        return new SettingPlan(null, changes, days == null
                ? Words.say("card.effect.conversation-retention.deployment", "days", kept(now.deploymentDefault()).said())
                : Words.say("card.effect.conversation-retention.set"), warning);
    }

    private static CardValue kept(Integer days) {
        return days == null ? CardValue.none() : days == 0 ? CardValue.coded(0, Words.say("card.value.keptForever"))
                : said(days, Words.say("card.value.days", "count", days));
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        try {
            return settings.changeConversationRetention(person, days(edit));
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
