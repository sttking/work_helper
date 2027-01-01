package com.daquv.quviagent.issuer;

import java.security.KeyPair;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.stereotype.Component;

/**
 * The first signing key of the test contexts, made once per test JVM. Every context starts with an empty database and so makes
 * its first key, one to six seconds each in a test JVM. A context gets the shared pair for its first key only: a key it makes
 * later (a rotation) is a new one, made by the product's own code, which {@link SigningKeyPairsTest} holds.
 */
@Component
class SigningKeyMadeOnce implements BeanPostProcessor {

    // Started when the first context loads this class, so that it is made while that context waits for its schema.
    private static final CompletableFuture<KeyPair> FIRST = CompletableFuture.supplyAsync(() -> new SigningKeyPairs().create());

    @Override
    public Object postProcessBeforeInitialization(Object bean, String name) {
        return bean.getClass() == SigningKeyPairs.class ? new FirstShared() : bean;
    }

    private static final class FirstShared extends SigningKeyPairs {

        private final AtomicBoolean given = new AtomicBoolean();

        @Override
        KeyPair create() {
            return given.compareAndSet(false, true) ? FIRST.join() : super.create();
        }
    }
}
