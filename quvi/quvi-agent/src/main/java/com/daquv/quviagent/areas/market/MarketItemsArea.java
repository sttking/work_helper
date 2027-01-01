package com.daquv.quviagent.areas.market;

import static com.daquv.quviagent.areas.AreaSupport.change;
import static com.daquv.quviagent.areas.AreaSupport.changeNamed;
import static com.daquv.quviagent.areas.AreaSupport.changed;
import static com.daquv.quviagent.areas.AreaSupport.has;
import static com.daquv.quviagent.areas.AreaSupport.list;
import static com.daquv.quviagent.areas.AreaSupport.require;
import static com.daquv.quviagent.areas.AreaSupport.requireId;
import static com.daquv.quviagent.areas.AreaSupport.text;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.contract.MarketApi;
import com.daquv.quviagent.market.Market;
import com.daquv.quviagent.market.MarketAccess;
import com.daquv.quviagent.market.MarketKind;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.words.Words;

/** 마켓의 항목 — 올리기, 유지 담당이 새 revision 을 저장하고 되돌리고 필요한 것을 고치는 일, 내리기. */
@Component
class MarketItemsArea extends MarketArea {

    MarketItemsArea(Market market, MarketAccess access) {
        super(market, access);
    }

    @Override
    public String name() {
        return "market-items";
    }

    @Override
    public String summary() {
        return "The apps and Skills people put up in the market: put one up (add — one of your own apps by its id, an app "
                + "from a JSON bundle attached to the conversation, or one of your own Skills, which moves to the market), save a revision of one you "
                + "maintain (update), edit what it needs (update with requirements only), go back to an older revision "
                + "(restore), take it down (delete). The id is the item's id; reading it by id lists its revisions";
    }

    @Override
    public String screen() {
        return "Market";
    }

    @Override
    public Set<String> ops() {
        return Set.of("add", "update", "restore", "delete");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("kind", "string", "add only: what is put up").oneOf(List.of("app", "skill")),
                SettingField.of("file", "string", "add or update of an app: the JSON bundle's file name as ls shows it, "
                        + "attached to this conversation"),
                SettingField.of("appId", "string", "add of an app, in place of file: the `id` of one of your own apps (ReadApps); "
                        + "it goes up as it is now and stays yours. Its Data Endpoints are not shared with it"),
                SettingField.of("skillId", "string", "add of a Skill: the `id` of one of your own Skills (ListContexts "
                        + "with area personal-context); it is removed from your own list when it goes up"),
                SettingField.of("requirements", "string", "What the item needs; alone in an update it only edits this"),
                SettingField.of("base", "number", "update and restore: the revision number you started from — the latest "
                        + "one in the item's revisions; refused when someone saved since"),
                SettingField.of("note", "string", "update: a note on the revision"),
                SettingField.of("description", "string", "update of a Skill: its application condition"),
                SettingField.of("body", "string", "update of a Skill: its body"),
                SettingField.of("revision", "number", "restore only: the older revision number to bring back"));
    }

    @Override
    public Object read(String person) {
        MarketApi.Overview o = guarded(() -> market.overview(person));
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("items", o.items());
        value.put("adminOf", o.adminOf());
        value.put("skillsOpen", o.skillsOpen());
        value.put("ownSkills", o.ownSkills());
        return value;
    }

    @Override
    public Object detail(String person, String id) {
        return guarded(() -> Map.of("item", market.item(person, MarketAccess.itemId(id)),
                "revisions", market.revisions(MarketAccess.itemId(id)).items()));
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        List<ConfirmCard.Change> changes = list();
        switch (edit.op()) {
            case "add" -> {
                String kind = require(edit, "kind");
                changes.add(change("kind", null, CardValue.code("kind", kind)));
                String target;
                if ("app".equals(kind)) {
                    if (has(edit, "appId")) {
                        if (has(edit, "file")) {
                            throw SettingRefusal.invalid("appId or file, not both");
                        }
                        target = require(edit, "appId");
                        changes.add(changeNamed("app", Words.say("card.item.market.content"), null,
                                CardValue.word("market.copyOfYours", "id", target)));
                    } else {
                        String file = require(edit, "file");
                        appFile(edit, file);
                        target = file;
                        changes.add(changeNamed("app bundle", Words.say("card.item.market.content"), null,
                                CardValue.word("market.fromFile", "file", file)));
                    }
                } else if ("skill".equals(kind)) {
                    target = ownSkill(person, require(edit, "skillId"));
                    changes.add(changeNamed("Skill", Words.say("card.item.market.place"),
                            CardValue.word("market.yourSkills"),
                            CardValue.word("market.movedSkill")));
                } else {
                    throw SettingRefusal.invalid("kind is app or skill");
                }
                changed(changes, "requirements", null, text(edit, "requirements"));
                String effect = Words.say("card.market.putUp");
                return new SettingPlan(target, changes, has(edit, "appId")
                        ? effect + " " + Words.say("card.market.dataNotShared") : effect, null);
            }
            case "update" -> {
                MarketApi.Item now = item(person, edit);
                if (has(edit, "requirements") && !has(edit, "description") && !has(edit, "body") && !has(edit, "file")
                        && !has(edit, "note")) {
                    changed(changes, "requirements", now.requirements(), text(edit, "requirements"));
                    return SettingPlan.of(now.name(), changes);
                }
                if (has(edit, "requirements")) {
                    throw SettingRefusal.invalid("requirements are edited alone; save the revision in another call");
                }
                changes.add(change("revision", latest(now), CardValue.word("market.newRevision")));
                if (now.kind().equalsIgnoreCase("skill")) {
                    changedSkill(changes, now.latest(),
                            has(edit, "description") ? text(edit, "description") : now.latest().description(),
                            has(edit, "body") ? text(edit, "body") : now.latest().body());
                } else {
                    changes.add(changeNamed("app bundle", Words.say("card.item.market.content"), now.latest() == null ? null
                            : CardValue.coded(now.latest().bundleHash(), Words.say("card.value.market.bundleOf", "number",
                                    now.latest().number())),
                                            CardValue.word("market.fromFile", "file", require(edit, "file"))));
                    changedFiles(changes, now, edit);
                }
                changed(changes, "note", null, text(edit, "note"));
                return new SettingPlan(now.name(), changes, Words.say("card.market.revisionReaches"), null);
            }
            case "restore" -> {
                MarketApi.Item now = item(person, edit);
                changes.add(change("revision", latest(now),
                        CardValue.word("market.contentOf", "number", integer(edit, "revision"))));
                return SettingPlan.of(now.name(), changes);
            }
            case "delete" -> {
                MarketApi.Item now = item(person, edit);
                changes.add(changeNamed(now.kind() + " " + now.name(), named(now),
                        CardValue.word("market.upWithPicks", "count", now.picks()), CardValue.word("market.takenDown")));
                return new SettingPlan(now.name(), changes, Words.say("card.market.picksGo"), null);
            }
            default -> throw SettingRefusal.invalid("not a write of this area");
        }
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        return guarded(() -> switch (edit.op()) {
            case "add" -> access.as(person, MarketAccess.putUpTarget(
                    "skill".equals(text(edit, "kind")) ? MarketKind.SKILL : MarketKind.APP), me -> "skill".equals(
                            text(edit, "kind")) ? market.putUpSkill(me, text(edit, "skillId"), text(edit, "requirements"))
                            : has(edit, "appId") ? market.putUpOwnApp(me, text(edit, "appId"), text(edit, "requirements"))
                            : market.putUpApp(me, appFile(edit, require(edit, "file")), text(edit, "requirements")));
            case "update" -> access.as(person, MarketAccess.target(requireId(edit)), me -> {
                long id = MarketAccess.itemId(requireId(edit));
                if (has(edit, "requirements") && !has(edit, "description") && !has(edit, "body") && !has(edit, "file")
                        && !has(edit, "note")) {
                    return market.editRequirements(me, id, text(edit, "requirements"));
                }
                return market.save(me, id, integer(edit, "base"), text(edit, "note"),
                        has(edit, "file") ? appFile(edit, text(edit, "file")) : null, text(edit, "description"),
                        text(edit, "body"));
            });
            case "restore" -> access.as(person, MarketAccess.target(requireId(edit)),
                    me -> market.revert(me, MarketAccess.itemId(requireId(edit)), integer(edit, "base"), integer(edit, "revision")));
            case "delete" -> access.as(person, MarketAccess.target(requireId(edit)), me -> {
                market.takeDown(me, MarketAccess.itemId(requireId(edit)));
                return "taken down";
            });
            default -> throw SettingRefusal.invalid("not a write of this area");
        });
    }

    private static String latest(MarketApi.Item item) {
        return item.latest() == null ? null : "r" + item.latest().number();
    }

    private String ownSkill(String person, String id) {
        List<MarketApi.OwnSkill> own = guarded(() -> market.overview(person)).ownSkills();
        return own == null ? id
                : own.stream().filter(s -> id.equals(s.id())).map(MarketApi.OwnSkill::name).findFirst().orElse(id);
    }

    private MarketApi.Item item(String person, SettingEdit edit) {
        return guarded(() -> market.item(person, MarketAccess.itemId(requireId(edit))));
    }
}
