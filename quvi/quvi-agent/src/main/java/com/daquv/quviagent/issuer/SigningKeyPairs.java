package com.daquv.quviagent.issuer;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;

/** 발급자의 새 서명 키 쌍을 만든다 — RSA 2048. 부를 때마다 새 쌍이다. */
class SigningKeyPairs {

    static final int BITS = 2048;

    KeyPair create() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(BITS);
            return generator.generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
