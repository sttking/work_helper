package com.daquv.quviagent.areas.market;

import static com.daquv.quviagent.areas.AreaSupport.changeNamed;
import static com.daquv.quviagent.areas.AreaSupport.flag;
import static com.daquv.quviagent.areas.AreaSupport.has;
import static com.daquv.quviagent.areas.AreaSupport.list;
import static com.daquv.quviagent.areas.AreaSupport.requireId;
import static com.daquv.quviagent.areas.AreaSupport.text;

import java.util.List;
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

/** 마켓에서 내가 고른 것 — 고르기, 놓기, 다른 revision 으로 옮기기, 업데이트를 따라가기. */
@Component
class MarketPicksArea extends MarketArea {

    MarketPicksArea(Market market, MarketAccess access) {
        super(market, access);
    }

    @Override
    public String name() {
        return "market-picks";
    }

    @Override
    public String summary() {
        return "Your picks from the market: pick an item at its latest revision (add), put one down (delete), move a pick on "
                + "to the latest revision or switch following updates on or off (update). The id is the item's id from market-items";
    }

    @Override
    public String screen() {
        return "Market, picks";
    }

    @Override
    public Set<String> ops() {
        return Set.of("add", "update", "delete");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("alias", "string", "add only: the name it shows under when you already see another with its name"),
                SettingField.of("revision", "number", "add, and update that moves on: the item's latest revision number as the read shows it (`latest.number`); refused when a newer one has come since, so look again"),
                SettingField.of("follows", "boolean", "update only: true follows updates (the pick moves with each revision), "
                        + "false holds the revision it is on"));
    }

    @Override
    public Object read(String person) {
        return guarded(() -> market.overview(person).items().stream().filter(i -> i.mine() != null).toList());
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        MarketApi.Item now = guarded(() -> market.item(person, MarketAccess.itemId(requireId(edit))));
        List<ConfirmCard.Change> changes = list();
        switch (edit.op()) {
            case "add" -> {
                changes.add(changeNamed(now.kind() + " " + now.name(), named(now), CardValue.word("market.notPicked"),
                        CardValue.word("market.pickedAt", "number", shown(edit))));
                if (has(edit, "alias")) {
                    changes.add(changeNamed("picked as", Words.say("card.item.alias"), null, text(edit, "alias")));
                }
            }
            case "delete" -> changes.add(changeNamed(now.kind() + " " + now.name(), named(now),
                    CardValue.word("market.picked"),
                    CardValue.word("market.notPicked")));
            case "update" -> {
                if (has(edit, "follows") && has(edit, "revision")) {
                    throw SettingRefusal.invalid("follows and revision are separate changes; make them in two calls");
                }
                if (has(edit, "follows")) {
                    changes.add(changeNamed("follows updates", Words.say("card.item.follows"),
                            now.mine() == null ? null : now.mine().follows(), flag(edit, "follows")));
                } else {
                    changes.add(changeNamed("held revision", Words.say("card.item.market.carried"),
                            now.mine() == null || now.mine().carried() == null ? null : "r" + now.mine().carried(), "r"
                                    + shown(edit)));
                }
            }
            default -> throw SettingRefusal.invalid("not a write of this area");
        }
        return SettingPlan.of(now.name(), changes);
    }

    private static Integer shown(SettingEdit edit) {
        Integer shown = integer(edit, "revision");
        if (shown == null) {
            throw SettingRefusal.missing("'revision' is required: the item's latest revision number as the read shows it");
        }
        return shown;
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        String target = MarketAccess.target(requireId(edit));
        return guarded(() -> access.as(person, target, me -> {
            long id = MarketAccess.itemId(requireId(edit));
            return switch (edit.op()) {
                case "add" -> market.pick(me, id, text(edit, "alias"), shown(edit));
                case "delete" -> market.unpick(me, id);
                case "update" -> has(edit, "follows") ? market.follow(me, id, flag(edit, "follows"))
                        : market.moveOn(me, id, shown(edit));
                default -> throw SettingRefusal.invalid("not a write of this area");
            };
        }));
    }
}
