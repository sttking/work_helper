package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;

import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.i18n.UiLanguage;

/**
 * Purpose: invariant — a client that cannot draw a card's table shows its message instead, and that text leaves out nothing
 * the table says: the lead, the warning, every item with its value now and after and the stored value behind it, and what is
 * read beside them. In either form the person approves the same thing.
 *
 * Rule: MSF-C8
 */
class McpCardSaysEverythingTest {

    @Test
    void theTextCarriesEveryValueOfTheCard() {
        for (UiLanguage language : UiLanguage.values()) {
            McpCard card = McpCard.of(new McpPersonDecision.Words(language), "Changes the Trigger 'Sales'.")
                    .say("It runs as you.").warn("Rows are deleted first.")
                    .row(ConfirmRequiredData.Change.named("schedule", Said.data("Schedule"),
                            CardValue.cron("0 0 3 * * *"), CardValue.cron("0 17 2 * * WED,FRI"), language))
                    .row(ConfirmRequiredData.Change.named("owner", Said.data("Owner"), "user1", "user1", language).unchanged())
                    .line("Runs on", "main").list("Goes with it", List.of("an index", "a view"))
                    .text("SQL", "SELECT 1\nFROM t");

            String message = card.message();

            assertThat(leaves(card.json(), "")).isNotEmpty().allSatisfy(said -> assertThat(message).contains(said));
            assertThat(message).startsWith("Changes the Trigger 'Sales'.");
        }
    }

    // `target` 은 저장된 칸 이름이다 — 사람이 읽는 이름이 같은 줄에 서 있다.
    private static List<String> leaves(JsonNode node, String name) {
        List<String> out = new ArrayList<>();
        if (node.isTextual() && !"target".equals(name)) {
            out.add(node.asText());
        }
        node.fields().forEachRemaining(e -> out.addAll(leaves(e.getValue(), e.getKey())));
        if (node.isArray()) {
            node.forEach(one -> out.addAll(leaves(one, name)));
        }
        return out;
    }
}
