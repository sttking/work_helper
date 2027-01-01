package com.daquv.quviagent.account;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * invariant — a deployment stores passwords at 600,000 PBKDF2 rounds, and a hash of fewer rounds is written again at the next
 * sign-in. The Spring contexts of the tests hash with fewer ({@link CheapPasswordHashes}), so nothing else would see it drop.
 */
class PasswordHasherRoundsTest {

    @Test
    void aDeploymentHashesAtSixHundredThousandRoundsAndRewritesWeakerOnes() {
        PasswordHasher product = new PasswordHasher();
        String stored = product.hash("pw");

        assertThat(stored).startsWith("p2$600000$");
        assertThat(product.matches("pw", stored)).isTrue();
        assertThat(product.needsRehash(stored)).isFalse();
        assertThat(product.needsRehash(new PasswordHasher(1_000).hash("pw"))).isTrue();
    }
}
