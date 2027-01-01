package com.daquv.quviagent.commandrule;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * invariant — a server's always-ask pattern is plain text of at most 200 characters, kept once per server as typed but for the
 * spaces around it, and read in the order it was added; an empty one, a longer one and one the server has already are refused
 * in the screen's words, and one server's patterns are never another's.
 *
 * Rule: RD-I4
 */
class AlwaysAskPatternsTest {

    private final AlwaysAskPatterns patterns = InMemoryAlwaysAsk.patterns();

    @Test
    void aPatternOfAtMost200CharactersIsKeptOncePerServerInTheOrderAdded() {
        String longest = "x".repeat(AlwaysAskPatterns.MAX);
        assertThat(patterns.add(RuleKind.CUSTOMER, "acme", "  conf/secret  ", "dm")).isNull();
        assertThat(patterns.add(RuleKind.CUSTOMER, "acme", longest, "dm")).isNull();
        assertThat(patterns.of(RuleKind.CUSTOMER, "acme")).containsExactly("conf/secret", longest);

        assertThat(patterns.add(RuleKind.CUSTOMER, "acme", longest + "x", "dm")).isEqualTo("too-long");
        assertThat(patterns.add(RuleKind.CUSTOMER, "acme", "   ", "dm")).isEqualTo("empty");
        assertThat(patterns.add(RuleKind.CUSTOMER, "acme", null, "dm")).isEqualTo("empty");
        assertThat(patterns.add(RuleKind.CUSTOMER, "acme", "conf/secret", "dm")).isEqualTo("duplicate");
        assertThat(patterns.of(RuleKind.CUSTOMER, "acme")).hasSize(2);
    }

    @Test
    void oneServersPatternsAreNeverAnothers_andRemovingOneThatIsNotThereIsRefused() {
        patterns.add(RuleKind.CUSTOMER, "acme", "/data", "dm");
        patterns.add(RuleKind.FLEET, "acme", "/etc", "bm");
        assertThat(patterns.of(RuleKind.CUSTOMER, "acme")).containsExactly("/data");
        assertThat(patterns.of(RuleKind.FLEET, "acme")).containsExactly("/etc");
        assertThat(patterns.of(RuleKind.CUSTOMER, "beta")).isEmpty();

        assertThat(patterns.remove(RuleKind.CUSTOMER, "acme", "/etc", "dm")).isEqualTo("not-found");
        assertThat(patterns.remove(RuleKind.CUSTOMER, "acme", "x".repeat(201), "dm")).isEqualTo("not-found");
        assertThat(patterns.remove(RuleKind.CUSTOMER, "acme", " /data ", "dm")).isNull();
        assertThat(patterns.of(RuleKind.CUSTOMER, "acme")).isEmpty();
        assertThat(patterns.of(RuleKind.FLEET, "acme")).containsExactly("/etc");
    }
}
