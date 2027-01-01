package com.daquv.quviagent.issuer;

import static org.assertj.core.api.Assertions.assertThat;

import java.security.interfaces.RSAPublicKey;

import org.junit.jupiter.api.Test;

/** The product's own key maker: the test contexts share their first key ({@link SigningKeyMadeOnce}), so it is held here. */
class SigningKeyPairsTest {

    @Test
    void everyPairIsANewRsa2048Key() {
        SigningKeyPairs pairs = new SigningKeyPairs();
        RSAPublicKey one = (RSAPublicKey) pairs.create().getPublic();
        RSAPublicKey two = (RSAPublicKey) pairs.create().getPublic();

        assertThat(one.getModulus().bitLength()).isEqualTo(2048);
        assertThat(two.getModulus()).isNotEqualTo(one.getModulus());
    }
}
