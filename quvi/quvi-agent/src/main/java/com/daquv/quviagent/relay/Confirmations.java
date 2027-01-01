package com.daquv.quviagent.relay;

import java.util.List;
import java.util.Set;

import com.daquv.quviagent.adapter.event.Entry;

/** 확인 카드를 스트림의 항목으로 옮기는 자리 — 대기소마다 같은 모양을 낸다. */
public final class Confirmations {

    /** 승인의 감사 코드 — 사람이 카드에서 값을 바꿔 승인했다. 무슨 값인지는 쓰기 자신의 줄이 든다. */
    static final String EDITED = "EDITED";

    private Confirmations() {
    }

    public static Entry.Confirmation entry(String id, String tool, ConfirmCard card, long expiresAt, String state,
                                    List<String> modelNote) {
        return new Entry.Confirmation(id, tool, card.summary(), null, expiresAt, state, modelNote, changes(card.changes()),
                card.warning(), card.secretFields(), card.form(), card.message(), card.page(),
                card.preview(), card.arguments(), null, card.sections(), card.source(), card.secretNames());
    }

    static List<Entry.Confirmation.Change> changes(List<ConfirmCard.Change> changes) {
        return changes.stream().map(c -> new Entry.Confirmation.Change(c.target(), c.from(), c.to(), c.picture(),
                c.edit(), c.shown(), c.kept())).toList();
    }

    /** 메시지 카드의 확인 id 의 머리 — 고친 본문을 받을 수 있는 카드를 id 만으로 안다. */
    static final String MESSAGE_PREFIX = "conf-msg-";

    static String idPrefix(ConfirmCard card) {
        return !card.issues().isEmpty() ? IssuedHandoff.PREFIX : !card.form().isEmpty() ? ConfirmForm.PREFIX
                : card.edits() != null && card.edits().mustFill() ? CardEdits.PREFIX
                : card.message() != null ? MESSAGE_PREFIX : "conf-";
    }

    /** 사람이 고친 본문이 이 확인에 맞는가 — 메시지 카드만 받고, 빈 본문은 보낼 수 없다. */
    static boolean textFits(String confirmationId, String text) {
        return text == null || confirmationId.startsWith(MESSAGE_PREFIX) && !text.isBlank();
    }

    /** 카드가 요구하는 비밀 칸이 모두 채워졌는가. */
    static boolean filled(Set<String> required, CardSecrets given) {
        for (String name : required) {
            if (given == null || !given.has(name)) {
                return false;
            }
        }
        return true;
    }
}
