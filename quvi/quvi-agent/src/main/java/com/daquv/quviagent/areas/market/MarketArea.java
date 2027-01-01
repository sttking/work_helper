package com.daquv.quviagent.areas.market;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;

import com.daquv.quviagent.areas.AreaSupport;
import com.daquv.quviagent.areas.SettingArea;
import com.daquv.quviagent.areas.SettingBundle;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.contract.MarketApi;
import com.daquv.quviagent.market.Market;
import com.daquv.quviagent.market.MarketAccess;
import com.daquv.quviagent.market.MarketRefused;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.words.Words;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * 마켓 화면의 영역 — 누구나 쓰는 화면이라 첫 문은 쓸 수 있는 계정이고, 누가 유지 담당인지·관리자인지는 화면이 부르는 {@link Market} 이 부를 때마다
 * 잰다. 거절은 마켓의 감사에 한 줄 남는다.
 */
abstract class MarketArea implements SettingArea {

    static final long MAX_APP_BYTES = 20L * 1024 * 1024;

    // 카드가 통째로 들 수 없는 것은 묻지 않는다 — 서버의 물음과 같은 한도다.
    private static final int MAX_SHOWN_CHARS = 100_000;

    final Market market;
    final MarketAccess access;

    MarketArea(Market market, MarketAccess access) {
        this.market = market;
        this.access = access;
    }

    @Override
    public final SettingBundle bundle() {
        return SettingBundle.MARKET;
    }

    @Override
    public boolean mayRead(String person) {
        return access.usable(person);
    }

    @Override
    public boolean mayEdit(String person) {
        return access.usable(person);
    }

    /** 마켓의 거절을 도구의 거절로 — 권한이면 forbidden, 나머지는 값이 틀렸거나 지금은 안 되는 일이다. */
    static <T> T guarded(Supplier<T> call) {
        try {
            return call.get();
        } catch (MarketRefused e) {
            throw e.status() == 403 ? SettingRefusal.forbidden(e.getMessage())
                    : SettingRefusal.invalid(e.code() + ": " + e.getMessage());
        }
    }

    static JsonNode appFile(SettingEdit edit, String name) {
        return AreaSupport.jsonFile(edit, name, MAX_APP_BYTES);
    }

    /** 대화에 올라온 번들이 최신 revision 과 달라지는 파일마다 한 줄. */
    final void changedFiles(List<ConfirmCard.Change> changes, MarketApi.Item item, SettingEdit edit) {
        JsonNode app = appFile(edit, AreaSupport.require(edit, "file"));
        Map<String, String> to = guarded(() -> market.appFiles(item.name(), app));
        changedFiles(changes, guarded(() -> market.appFiles(item.latest().bundleHash())), to);
    }

    /** 달라지는 파일마다 한 줄 — 카드가 통째로 들 수 없으면 거절한다. */
    final void changedFiles(List<ConfirmCard.Change> changes, Map<String, String> from, Map<String, String> to) {
        Set<String> paths = new TreeSet<>(from.keySet());
        paths.addAll(to.keySet());
        long shown = 0;
        for (String path : paths) {
            String before = from.get(path);
            String after = to.get(path);
            if (!Objects.equals(before, after)) {
                ConfirmCard.Change file = AreaSupport.changeNamed("file " + path,
                        Words.say("card.item.market.file", "path", path),
                        fileText(before), fileText(after));
                shown += file.from().length() + file.to().length();
                changes.add(file);
            }
        }
        if (shown > MAX_SHOWN_CHARS) {
            throw SettingRefusal.precondition("The files this changes are over " + MAX_SHOWN_CHARS + " characters, "
                    + "before and after together, more than a confirmation card can show whole, so the person was not asked. "
                    + "Nothing was written. They can do it on the " + screen() + " screen.");
        }
    }

    // 빈 파일이 생기거나 사라지는 것도 바뀌는 것이다 — 없는 파일과 달리 적는다.
    private static Object fileText(String text) {
        return text == null ? CardValue.word("market.noFile") : text.isEmpty() ? CardValue.word("market.emptyFile") : text;
    }

    /** 카드의 항목 이름 — 무엇인지와 그 이름. */
    static String named(MarketApi.Item item) {
        return item.kind().equalsIgnoreCase("app") ? Words.say("card.item.market.app", "name", item.name())
                : Words.say("card.item.market.skill", "name", item.name());
    }

    /** Skill 의 두 칸 — {@code description} 은 마켓 화면에서 적용 조건이다. */
    static void changedSkill(List<ConfirmCard.Change> changes, MarketApi.Revision now, String description, String body) {
        AreaSupport.changedNamed(changes, "description", Words.say("card.item.market.description"),
                now == null ? null : now.description(), description);
        AreaSupport.changed(changes, "body", now == null ? null : now.body(), body);
    }

    static Integer integer(SettingEdit edit, String field) {
        Object v = edit.value(field);
        if (v == null) {
            return null;
        }
        try {
            return v instanceof Number n ? n.intValue() : Integer.valueOf(String.valueOf(v).strip());
        } catch (NumberFormatException e) {
            throw SettingRefusal.invalid("'" + field + "' must be a whole number");
        }
    }
}
