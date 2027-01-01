package com.daquv.quviagent.areas.market;

import static com.daquv.quviagent.areas.AreaSupport.changeNamed;
import static com.daquv.quviagent.areas.AreaSupport.list;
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
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.words.Words;

/** 마켓 항목의 유지 담당 — 넘기자고 하기, 제안받은 사람의 답, 담당이 떠난 항목을 관리자가 정하기. */
@Component
class MarketMaintainersArea extends MarketArea {

    MarketMaintainersArea(Market market, MarketAccess access) {
        super(market, access);
    }

    @Override
    public String name() {
        return "market-maintainers";
    }

    @Override
    public String summary() {
        return "Who maintains a market item: offer an item you maintain to someone (update, `to` = their account id; blank "
                + "withdraws the offer), answer an offer made to you (approve accepts, reject declines), or, as the admin of "
                + "its tab, name a maintainer for an item whose maintainer left (set). The id is the item's id";
    }

    @Override
    public String screen() {
        return "Market, maintainer";
    }

    @Override
    public Set<String> ops() {
        return Set.of("update", "approve", "reject", "set");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(SettingField.of("to", "string", "update and set: the account id of the person"));
    }

    @Override
    public Object read(String person) {
        return guarded(() -> market.overview(person).items().stream().map(i -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", i.id());
            row.put("name", i.name());
            row.put("kind", i.kind());
            row.put("maintainer", i.maintainer() == null ? null : i.maintainer().name());
            row.put("offeredTo", i.offeredTo() == null ? null : i.offeredTo().name());
            return row;
        }).toList());
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        MarketApi.Item now = guarded(() -> market.item(person, MarketAccess.itemId(requireId(edit))));
        List<ConfirmCard.Change> changes = list();
        Object keeps = now.maintainer() == null ? null : Boolean.TRUE.equals(now.maintainer().left())
                ? CardValue.word("market.left", "name", now.maintainer().name()) : now.maintainer().name();
        String maintainer = Words.say("card.item.market.maintainer");
        String offer = Words.say("card.item.market.offer");
        switch (edit.op()) {
            case "update" -> {
                String to = text(edit, "to");
                boolean withdraws = to == null || to.isEmpty();
                changes.add(changeNamed("offer of " + now.name(), offer, now.offeredTo() == null ? null
                        : now.offeredTo().name(),
                        withdraws ? CardValue.word("market.offerWithdrawn") : to));
                if (withdraws) {
                    return SettingPlan.of(now.name(),
                            changes).leading(Words.say("card.market.withdrawOffer", "target", now.name()));
                }
            }
            case "approve" -> changes.add(changeNamed("maintainer of " + now.name(), maintainer, keeps,
                    CardValue.word("market.you")));
            case "reject" -> changes.add(changeNamed("offer to you of " + now.name(),
                    Words.say("card.item.market.offerToYou"),
                    CardValue.word("market.offerOpen"), CardValue.word("market.offerDeclined")));
            case "set" -> changes.add(changeNamed("maintainer of " + now.name(), maintainer, keeps, text(edit, "to")));
            default -> throw SettingRefusal.invalid("not a write of this area");
        }
        return SettingPlan.of(now.name(), changes);
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        return guarded(() -> access.as(person, MarketAccess.target(requireId(edit)), me -> {
            long id = MarketAccess.itemId(requireId(edit));
            return switch (edit.op()) {
                case "update" -> market.handOver(me, id, text(edit, "to"));
                case "approve" -> market.answer(me, id, true);
                case "reject" -> market.answer(me, id, false);
                case "set" -> market.setMaintainer(me, id, text(edit, "to"));
                default -> throw SettingRefusal.invalid("not a write of this area");
            };
        }));
    }
}
