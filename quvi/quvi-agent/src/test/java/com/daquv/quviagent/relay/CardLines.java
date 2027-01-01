package com.daquv.quviagent.relay;

import java.util.ArrayList;
import java.util.List;

import com.daquv.quviagent.adapter.event.Entry;

/** What a person reads on a confirmation card, one line each: the sentences, the warning, "item: now → after" and the sections. */
public final class CardLines {

    private CardLines() {
    }

    public static List<String> of(ConfirmCard card) {
        List<String> lines = new ArrayList<>(card.summary());
        if (card.warning() != null) {
            lines.add(card.warning());
        }
        lines.addAll(of(card.changes()));
        for (Entry.Confirmation.Section section : card.sections()) {
            section.items().forEach(item -> lines.add(section.name() + ": " + item));
            if (section.text() != null) {
                lines.add(section.name() + ": " + section.text());
            }
        }
        return lines;
    }

    public static List<String> of(List<ConfirmCard.Change> changes) {
        return changes.stream().map(c -> c.shown().name() + ": " + c.shown().from() + " → " + c.shown().to()).toList();
    }
}
