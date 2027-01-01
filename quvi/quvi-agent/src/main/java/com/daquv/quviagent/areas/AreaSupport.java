package com.daquv.quviagent.areas;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.words.Words;
import com.fasterxml.jackson.databind.JsonNode;

/** 영역들이 같이 쓰는 값 읽기와 변경 목록 만들기 — 카드에 보일 글을 한 모양으로 만든다. */
public final class AreaSupport {

    // 카드는 확인하는 자리다 — 이보다 긴 명령은 앞부분과 길이를 보인다.
    private static final int COMMAND_SHOWN = 1000;

    private AreaSupport() {
    }

    /**
     * 바뀌는 칸 한 줄 — 사람이 읽는 이름은 {@code card.item.<field>} 다. 값은 {@link CardValue#of} 로 읽는다: 코드로 저장된 값은
     * {@link CardValue#code} 로 싸서 넘긴다.
     */
    public static ConfirmCard.Change change(String field, Object from, Object to) {
        return changeNamed(field, Words.say("card.item." + field), from, to);
    }

    /** @param name 사람이 읽는 항목 이름 — 사람이 지은 것이 항목이거나, 같은 칸 이름이 다른 뜻인 영역에서 쓴다 */
    public static ConfirmCard.Change changeNamed(String field, String name, Object from, Object to) {
        return ConfirmCard.Change.of(field, name, CardValue.of(from), CardValue.of(to));
    }

    /** 값이 다를 때만 변경 목록에 올린다. */
    public static void changed(List<ConfirmCard.Change> out, String field, Object from, Object to) {
        if (!CardValue.of(from).raw().equals(CardValue.of(to).raw())) {
            out.add(change(field, from, to));
        }
    }

    /** {@link #changeNamed} 를 값이 다를 때만. */
    public static void changedNamed(List<ConfirmCard.Change> out, String field, String name, Object from, Object to) {
        if (!CardValue.of(from).raw().equals(CardValue.of(to).raw())) {
            out.add(changeNamed(field, name, from, to));
        }
    }

    /** 카드에 설, 원격 서버에서 돈 명령. */
    public static String command(String command) {
        return command.length() <= COMMAND_SHOWN ? command
                : Words.say("card.value.cut", "text", command.substring(0, COMMAND_SHOWN), "count", command.length());
    }

    public static List<ConfirmCard.Change> list() {
        return new ArrayList<>();
    }

    public static String text(SettingEdit edit, String field) {
        Object v = edit.value(field);
        return v == null ? null : String.valueOf(v).strip();
    }

    /**
     * 암호문은 칸만 적고 주소는 적지 않는다 — 그 값이 갈 주소를 같은 쓰기가 새로 정하면 거절한다. 주소는 먼저 따로 승인받는다.
     *
     * @param now 지금 저장된 주소. 없으면 null
     */
    public static void sealedGoesToStoredAddress(SettingEdit edit, String secret, String address, String now) {
        if (edit.readOn().containsKey(secret) && has(edit, address) && !CardValue.of(now).raw().equals(CardValue.of(text(edit, address)).raw())) {
            throw SettingRefusal.invalid("The encrypted text for '" + secret + "' names no address, and this write would send its "
                    + "value to the address it sets in '" + address + "'. Nothing was written. Write '" + address + "' first, "
                    + "without '" + secret + "'; once the person has approved it, pass the same id for '" + secret
                    + "' in a write that leaves '" + address + "' as it is");
        }
    }

    public static boolean has(SettingEdit edit, String field) {
        return edit.values().containsKey(field);
    }

    public static String require(SettingEdit edit, String field) {
        String v = text(edit, field);
        if (v == null || v.isEmpty()) {
            throw SettingRefusal.missing("'" + field + "' is required");
        }
        return v;
    }

    public static String requireId(SettingEdit edit) {
        if (edit.id() == null) {
            throw SettingRefusal.missing("'id' is required");
        }
        return edit.id();
    }

    public static Long longOf(SettingEdit edit, String field) {
        String v = text(edit, field);
        if (v == null || v.isEmpty()) {
            return null;
        }
        try {
            return Long.valueOf(v);
        } catch (NumberFormatException e) {
            throw SettingRefusal.invalid("'" + field + "' must be a whole number");
        }
    }

    public static boolean flag(SettingEdit edit, String field) {
        return Boolean.parseBoolean(String.valueOf(edit.value(field)));
    }

    /** 대화에 올라온 JSON 파일 — 화면이 폴더로 올리는 것과 같은 모양이다. */
    public static JsonNode jsonFile(SettingEdit edit, String name, long maxBytes) {
        AreaFiles files = edit.files();
        if (files == null) {
            throw SettingRefusal.precondition("This turn has no conversation files; attach the app's JSON bundle in a "
                    + "conversation that has a workspace.");
        }
        try {
            return JsonMappers.DEFAULT.readTree(files.read(name, maxBytes));
        } catch (IOException e) {
            throw SettingRefusal.invalid("'" + name + "' is not valid JSON");
        }
    }
}
