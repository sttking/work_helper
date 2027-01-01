package com.daquv.quviagent.areas.market;

import static com.daquv.quviagent.areas.AreaSupport.changeNamed;
import static com.daquv.quviagent.areas.AreaSupport.changed;
import static com.daquv.quviagent.areas.AreaSupport.has;
import static com.daquv.quviagent.areas.AreaSupport.list;
import static com.daquv.quviagent.areas.AreaSupport.require;
import static com.daquv.quviagent.areas.AreaSupport.requireId;
import static com.daquv.quviagent.areas.AreaSupport.text;

import java.util.ArrayList;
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
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.words.Words;

/** 마켓 항목에 한 수정 제안 — 누구나 내고, 유지 담당이 받거나 물리고, 낸 사람이 거둔다. */
@Component
class MarketProposalsArea extends MarketArea {

    MarketProposalsArea(Market market, MarketAccess access) {
        super(market, access);
    }

    @Override
    public String name() {
        return "market-proposals";
    }

    @Override
    public String summary() {
        return "Proposed changes to market items: propose one to an item you do not maintain (add, id = the item's id), take a "
                + "proposal into a new revision (approve, as the maintainer) or decline it (reject), or withdraw your own "
                + "(cancel). A proposal's id is `<item id>/<proposal number>`, as the read lists them";
    }

    @Override
    public String screen() {
        return "Market, proposals";
    }

    @Override
    public Set<String> ops() {
        return Set.of("add", "approve", "reject", "cancel");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("base", "number", "add only: the revision number the proposal starts from — the latest one"),
                SettingField.of("note", "string", "add only: why"),
                SettingField.of("file", "string", "add to an app: the JSON bundle's file name as ls shows it, attached to this conversation"),
                SettingField.of("description", "string", "add to a Skill: the proposed application condition"),
                SettingField.of("body", "string", "add to a Skill: the proposed body"));
    }

    @Override
    public Object read(String person) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (MarketApi.Item item : guarded(() -> market.overview(person)).items()) {
            if (item.openProposals() == null || item.openProposals() == 0) {
                continue;
            }
            for (MarketApi.Proposal p : guarded(() -> market.proposals(MarketAccess.itemId(item.id()))).items()) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", item.id() + "/" + p.number());
                row.put("item", item.name());
                row.put("proposal", p);
                out.add(row);
            }
        }
        return out;
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        List<ConfirmCard.Change> changes = list();
        if ("add".equals(edit.op())) {
            MarketApi.Item item = guarded(() -> market.item(person, MarketAccess.itemId(requireId(edit))));
            boolean app = item.kind().equalsIgnoreCase("app");
            changes.add(changeNamed("proposal to " + item.kind() + " " + item.name(),
                    Words.say("card.item.market.proposalTo",
                    "item", named(item)), null, app ? CardValue.word("market.fromFile", "file", require(edit, "file"))
                    : CardValue.word("market.newProposal")));
            if (app) {
                changedFiles(changes, item, edit);
            } else {
                changedSkill(changes, item.latest(), require(edit, "description"), require(edit, "body"));
            }
            changed(changes, "note", null, text(edit, "note"));
            return new SettingPlan(item.name(), changes, Words.say("card.market.maintainerDecides"), null);
        }
        String[] ref = reference(edit);
        MarketApi.Proposal p = guarded(() -> market.proposals(MarketAccess.itemId(ref[0]))).items().stream()
                .filter(x -> String.valueOf(x.number()).equals(ref[1])).findFirst()
                .orElseThrow(() -> SettingRefusal.invalid("no such proposal"));
        CardValue after = switch (edit.op()) {
            case "approve" -> CardValue.word("market.proposalTaken");
            case "reject" -> CardValue.word("market.proposalDeclined");
            default -> CardValue.word("market.proposalWithdrawn");
        };
        String proposal = p.author() == null ? Words.say("card.item.market.proposal", "number", p.number())
                : Words.say("card.item.market.proposalBy", "number", p.number(), "author", p.author().name());
        changes.add(changeNamed("proposal " + p.number(), proposal, CardValue.code("proposalState", p.state()), after));
        MarketApi.Item item = guarded(() -> market.item(person, MarketAccess.itemId(ref[0])));
        if ("approve".equals(edit.op())) {
            changed(changes, "note", null, p.note());
            taken(changes, item, p);
        }
        return SettingPlan.of(item.name(), changes);
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        if ("add".equals(edit.op())) {
            String target = MarketAccess.target(requireId(edit));
            return guarded(() -> access.as(person, target, me -> market.propose(me, MarketAccess.itemId(requireId(edit)),
                    integerOf(edit), text(edit, "note"), has(edit, "file") ? appFile(edit, text(edit, "file")) : null,
                    text(edit, "description"), text(edit, "body"))));
        }
        String[] ref = reference(edit);
        return guarded(() -> access.as(person, MarketAccess.target(ref[0]), me -> {
            long id = MarketAccess.itemId(ref[0]);
            int number = MarketAccess.number(ref[1]);
            return switch (edit.op()) {
                case "approve" -> market.take(me, id, number);
                case "reject" -> market.decline(me, id, number);
                case "cancel" -> market.withdraw(me, id, number);
                default -> throw SettingRefusal.invalid("not a write of this area");
            };
        }));
    }

    /** 받으면 새 revision 이 될 내용 — 최신 revision 과 다른 값마다 한 줄이고, 앱은 달라지는 파일마다 한 줄이다. */
    private void taken(List<ConfirmCard.Change> changes, MarketApi.Item item, MarketApi.Proposal p) {
        MarketApi.Revision now = item.latest();
        if (!item.kind().equalsIgnoreCase("app")) {
            changedSkill(changes, now, p.description(), p.body());
            return;
        }
        Map<String, String> from = guarded(() -> market.appFiles(now.bundleHash()));
        Map<String, String> to = guarded(() -> market.appFiles(p.bundleHash()));
        changedFiles(changes, from, to);
    }

    private static Integer integerOf(SettingEdit edit) {
        return integer(edit, "base");
    }

    private static String[] reference(SettingEdit edit) {
        String[] parts = requireId(edit).split("/");
        if (parts.length != 2) {
            throw SettingRefusal.invalid("'id' of a proposal is `<item id>/<proposal number>`, as the read lists it");
        }
        return parts;
    }
}
