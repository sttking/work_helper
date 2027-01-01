package com.daquv.quviagent.trigger;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;

/**
 * invariant — "after the cursor" is decided by what the values are, for all values of one read at once: numbers as
 * numbers (also when a server sends them as text), date-times as instants whatever their offset, anything else as text.
 *
 * Rule: PTG-I15
 */
class CursorOrderTest {

    @Test
    void numbersInstantsAndTextEachHaveTheirOwnOrder() {
        assertThat(sorted("10", "9", "100")).containsExactly("9", "10", "100");
        assertThat(sorted("2026-01-01T09:00:00+09:00", "2026-01-01T00:30:00Z", "2025-12-31T23:59:59Z"))
                .containsExactly("2025-12-31T23:59:59Z", "2026-01-01T09:00:00+09:00", "2026-01-01T00:30:00Z");
        assertThat(sorted("b", "10", "9")).as("one that is not a number makes them all text")
                .containsExactly("10", "9", "b");
    }

    private static List<String> sorted(String... values) {
        List<JsonNode> nodes = Stream.of(values).<JsonNode>map(JsonNodeFactory.instance::textNode).toList();
        return nodes.stream().sorted(CursorOrder.of(nodes)).map(JsonNode::asText).toList();
    }
}
