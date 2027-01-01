package com.daquv.quviagent.areas.settings;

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
import com.daquv.quviagent.settings.SettingRejectedException;
import com.daquv.quviagent.settings.SystemAdmins;
import com.daquv.quviagent.words.Words;

/** 사용량 이력을 며칠 보관하는가 — 화면은 없고 대화에서만 바꾼다. */
@Component
class UsageRetentionArea extends SystemAdminArea {

    private final DeploymentSettingsOperations settings;

    UsageRetentionArea(SystemAdmins admins, DeploymentSettingsOperations settings) {
        super(admins);
        this.settings = settings;
    }

    @Override
    public String name() {
        return "usage-retention";
    }

    @Override
    Optional<String> delegatedTo() {
        return Optional.empty();
    }

    @Override
    public String summary() {
        return "How many days the usage history is kept: how much of its windows each Claude and Codex account had used, and the tokens each model used";
    }

    @Override
    public String screen() {
        return "Deployment settings, Usage history retention";
    }

    @Override
    public Set<String> ops() {
        return Set.of("set");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(SettingField.required("days", "number", "Days to keep the usage history; 0 keeps it forever"));
    }

    @Override
    public Object read(String person) {
        return Map.of("days", settings.usageRetentionDays(person));
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        int next = days(edit);
        int now = settings.usageRetentionDays(person);
        List<ConfirmCard.Change> changes = list();
        changed(changes, "days", RoomsArea.kept(now), RoomsArea.kept(next));
        return new SettingPlan(null, changes, Words.say("card.effect.usage-retention"),
                next > 0 && next != now ? Words.say("card.warning.usage-retention", "days", next) : null);
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        try {
            return Map.of("days", settings.changeUsageRetention(person, days(edit)));
        } catch (SettingRejectedException e) {
            throw SettingRefusal.invalid(e.getMessage());
        } catch (SystemAdmins.Refused e) {
            throw SettingRefusal.forbidden(e.getMessage());
        }
    }

    private static int days(SettingEdit edit) {
        Integer days = integer("days", edit.value("days"));
        if (days == null) {
            throw SettingRefusal.missing("'days' is required");
        }
        return days;
    }
}
