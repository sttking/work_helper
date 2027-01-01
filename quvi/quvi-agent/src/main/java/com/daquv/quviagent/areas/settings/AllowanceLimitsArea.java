package com.daquv.quviagent.areas.settings;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.allowance.Allowances;
import com.daquv.quviagent.areas.AreaSupport;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.settings.AllowanceSettings;
import com.daquv.quviagent.settings.SettingRejectedException;
import com.daquv.quviagent.settings.SystemAdmins;
import com.daquv.quviagent.words.Words;

/** 배포가 Allowance 에 두는 한도(BND-C4). 화면이 없다 — 대화에서만 읽고 바꾼다. */
@Component
class AllowanceLimitsArea extends SystemAdminArea {

    private final SystemAdmins admins;
    private final AllowanceSettings settings;
    private final Allowances allowances;
    private final AuditLog audit;

    AllowanceLimitsArea(SystemAdmins admins, AllowanceSettings settings, Allowances allowances, AuditLog audit) {
        super(admins);
        this.admins = admins;
        this.settings = settings;
        this.allowances = allowances;
        this.audit = audit;
    }

    @Override
    public String name() {
        return "allowance-limits";
    }

    @Override
    Optional<String> delegatedTo() {
        return Optional.empty();
    }

    @Override
    public String summary() {
        return "Whether people may choose 'do not ask again' for a command on a remote server (they may until set), and after how "
                + "many days such a choice ends (until withdrawn, until set). A choice the new setting does not let stand "
                + "ends at once and does not come back when the setting is changed again. Connections to MCP Servers are not covered";
    }

    @Override
    public String screen() {
        return "Allowance limits";
    }

    @Override
    public Set<String> ops() {
        return Set.of("set");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("kept", "boolean", "false: 'do not ask again' is not offered and those that stand end"),
                SettingField.of("days", "integer", "The days after which one ends; 0 is until withdrawn"));
    }

    @Override
    public Object read(String person) {
        return view(settings.get());
    }

    private static Map<String, Object> view(AllowanceSettings.Rule r) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("kept", r.kept());
        out.put("days", r.days() == null ? 0 : r.days());
        return out;
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        AllowanceSettings.Rule now = settings.get();
        AllowanceSettings.Patch patch = patch(edit);
        List<ConfirmCard.Change> changes = list();
        if (patch.kept() != null) {
            changed(changes, "kept", now.kept(), patch.kept());
        }
        if (patch.days() != null) {
            AreaSupport.changedNamed(changes, "days", Words.say("card.item.allowance-limits.days"),
                    days(now.days() == null ? 0 : now.days()), days(patch.days()));
        }
        return new SettingPlan(null, changes, null, Boolean.FALSE.equals(patch.kept()) && now.kept()
                ? Words.say("card.warn.allowance-limits.ended") : null);
    }

    private static CardValue days(int days) {
        return days == 0 ? CardValue.coded(0, Words.say("card.value.untilWithdrawn"))
                : said(days, Words.say("card.value.days", "count", days));
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        try {
            admins.require(person, "this person may not change the limits of allowances");
            AllowanceSettings.Rule now = allowances.limit(person, patch(edit));
            audit.record(new AuditEntry(Instant.now(), null, null, person, AuditEntry.Action.SETTING_CHANGED, "setting:allowance", null,
                    "kept:" + now.kept() + ".days:" + (now.days() == null ? 0 : now.days()), null, null));
            return view(now);
        } catch (SettingRejectedException e) {
            throw SettingRefusal.invalid(e.getMessage());
        } catch (SystemAdmins.Refused e) {
            throw SettingRefusal.forbidden(e.getMessage());
        }
    }

    private static AllowanceSettings.Patch patch(SettingEdit edit) {
        return new AllowanceSettings.Patch(flag("kept", edit.value("kept")), integer("days", edit.value("days")));
    }
}
