package com.daquv.quvi.config.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * Purpose: invariant — quvi-data starts without a hop key (a deployment with no web_quvi), and then its log push door
 * accepts no key at all; with a key it accepts exactly that one.
 *
 * Rule: CB-I7
 */
class ConsoleHopKeyTest {

    @Test
    void anEmptyKeyStartsAndTheDoorAcceptsNothing() {
        for (String empty : new String[] {null, "", "   "}) {
            ConsoleHopKey hop = new ConsoleHopKey(empty);

            assertThat(hop.accepts("anything")).isFalse();
            assertThat(hop.accepts("")).isFalse();
            assertThat(hop.accepts(null)).isFalse();
        }
    }

    @Test
    void aSetKeyAcceptsOnlyThatKey() {
        ConsoleHopKey hop = new ConsoleHopKey("key-1");

        assertThat(hop.accepts("key-1")).isTrue();
        assertThat(hop.accepts("key-2")).isFalse();
        assertThat(hop.accepts("")).isFalse();
        assertThat(hop.accepts(null)).isFalse();
    }
}
