package com.daquv.quviagent.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * invariant — an allowed email lets in one whole address, letter case aside: no wildcard, no other spelling a mail provider
 * might deliver to the same box, and nothing that only looks like it.
 *
 * Rule: PID-I42
 */
class AllowedEmailsTest {

    private static final AllowedEmails EMAILS = AllowedEmails.of(List.of("Some.One@Personal.example, two@partner.example"));

    @Test
    void onlyTheWholeAddressPasses() {
        assertThat(EMAILS.emails()).containsExactly("some.one@personal.example", "two@partner.example");
        assertThat(EMAILS.contains("SOME.ONE@personal.EXAMPLE")).isTrue();
        for (String out : List.of("someone@personal.example", "some.one+x@personal.example", "some.one@sub.personal.example",
                "x@some.one@personal.example", "some.one@personal.example ", "some.one@personal.example.", "",
                "two@personal.example", "s\u043Eme.one@personal.example")) {
            assertThat(EMAILS.contains(out)).as(out).isFalse();
        }
        assertThat(EMAILS.contains(null)).isFalse();
        // U+212A 는 소문자가 ASCII 'k' 다.
        assertThat(AllowedEmails.of(List.of("kim@personal.example")).contains("\u212Aim@personal.example")).isFalse();
    }

    @Test
    void whatIsNotOneAddressIsRefused() {
        for (String wrong : List.of("*@personal.example", "@personal.example", "personal.example", "a@b", "a@b@personal.example",
                "a".repeat(100) + "@personal.example")) {
            assertThatThrownBy(() -> AllowedEmails.of(List.of(wrong))).as(wrong).isInstanceOf(IllegalArgumentException.class)
                    .hasMessageNotContaining(wrong);
        }
    }
}
