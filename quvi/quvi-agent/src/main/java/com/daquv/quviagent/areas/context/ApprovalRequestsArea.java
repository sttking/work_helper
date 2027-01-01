package com.daquv.quviagent.areas.context;

import static com.daquv.quviagent.areas.AreaSupport.change;
import static com.daquv.quviagent.areas.AreaSupport.changed;
import static com.daquv.quviagent.areas.AreaSupport.changedNamed;
import static com.daquv.quviagent.areas.AreaSupport.list;
import static com.daquv.quviagent.areas.AreaSupport.requireId;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.areas.SettingArea;
import com.daquv.quviagent.areas.SettingBundle;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.contract.CustomContextApi;
import com.daquv.quviagent.customcontext.CustomContextAdmin;
import com.daquv.quviagent.customcontext.CustomContextChanges;
import com.daquv.quviagent.group.Groups;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.words.Words;

/**
 * 조직·Group 의 Memory·Skill 에 낸 Approval Request — 결정하는 사람은 승인하거나 거절하고, 낸 사람은 거둔다. 자기가 낸 것을 스스로
 * 승인하는 길은 서비스가 막는다.
 */
@Component
class ApprovalRequestsArea implements SettingArea {

    private final CustomContextAdmin admin;
    private final CustomContextChanges changes;
    private final Groups groups;

    ApprovalRequestsArea(CustomContextAdmin admin, CustomContextChanges changes, Groups groups) {
        this.admin = admin;
        this.changes = changes;
        this.groups = groups;
    }

    @Override
    public String name() {
        return "approval-requests";
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.CONTEXT;
    }

    @Override
    public String summary() {
        return "Approval Requests to change the organization's or a Group's Memory and Skills: approve or reject one "
                + "(a person who may decide), or cancel one's own (cancel). The id is the request's id";
    }

    @Override
    public String screen() {
        return "Memory and Skills, Requests";
    }

    @Override
    public boolean mayRead(String person) {
        return admin.usable(person);
    }

    @Override
    public boolean mayEdit(String person) {
        return admin.usable(person);
    }

    @Override
    public Set<String> ops() {
        return Set.of("approve", "reject", "cancel");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(SettingField.of("state", "string", "read only: waiting, approved, declined or canceled"));
    }

    @Override
    public Object read(String person) {
        return PersonalContextArea.guard(() -> admin.as(person, "custom-context-change", me -> changes.visible(person, null)));
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        CustomContextApi.Change now = find(person, edit);
        List<ConfirmCard.Change> list = list();
        list.add(change("approvalRequest", state(now.state()), state(switch (edit.op()) {
            case "approve" -> "APPROVED";
            case "reject" -> "DECLINED";
            default -> "CANCELED";
        })));
        if (now.after() != null) {
            CustomContextApi.ItemValues before = now.before() == null
                    ? new CustomContextApi.ItemValues(null, null, null, null, null) : now.before();
            changed(list, "name", before.name(), now.after().name());
            changedNamed(list, "description", Words.say(PersonalContextArea.CONDITION), before.description(),
                    now.after().description());
            changed(list, "on", before.on(), now.after().on());
            // 본문은 그대로여도 세운다 — 켜기를 승인하는 사람은 무엇이 실리기 시작하는지 읽는다. 그때는 접지도 않는다.
            ConfirmCard.Change body = change("body", before.body(), now.after().body());
            list.add(body.from().equals(body.to()) && !"ON".equals(now.action()) ? body.unchanged() : body);
        }
        String effect = "card.effect.approval-requests." + edit.op();
        return new SettingPlan(asked(now), list, Words.say(effect, "by", now.requestedBy(), "id", now.id()), null);
    }

    private static CardValue state(String state) {
        return CardValue.code("approvalState", state);
    }

    /** 신청이 하려는 일 — 누구의 어느 항목을 어떻게 하는가. */
    private String asked(CustomContextApi.Change change) {
        String item = PersonalContextArea.item(change.kind(), change.name());
        String owned = change.groupId() == null ? Words.say("card.target.organizationItem", "item", item)
                : Words.say("card.target.groupItem", "item", item, "group", groupName(change.groupId()));
        String key = "card.asked." + change.action();
        return Words.has(key) ? Words.say(key, "item", owned) : change.action() + " " + owned;
    }

    private String groupName(String id) {
        return groups.liveNames().entrySet().stream().filter(e -> id.equals(String.valueOf(e.getKey())))
                .map(Map.Entry::getValue).findFirst().orElse(id);
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        Long id = parse(requireId(edit));
        return PersonalContextArea.guard(() -> admin.as(person, "custom-context-change:" + id, me -> switch (edit.op()) {
            case "approve" -> changes.approve(person, id);
            case "reject" -> changes.decline(person, id);
            case "cancel" -> changes.cancel(person, id);
            default -> throw SettingRefusal.invalid("not a write of this area");
        }));
    }

    private CustomContextApi.Change find(String person, SettingEdit edit) {
        String id = requireId(edit);
        return PersonalContextArea.guard(() -> admin.as(person, "custom-context-change", me -> changes.visible(person, null)))
                .stream().filter(c -> c.id().equals(id)).findFirst()
                .orElseThrow(() -> SettingRefusal.invalid("no such request, or it is not one this person sees"));
    }

    private static Long parse(String id) {
        try {
            return Long.valueOf(id);
        } catch (NumberFormatException e) {
            throw SettingRefusal.invalid("'id' is a request id (a number)");
        }
    }
}
