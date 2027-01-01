package com.daquv.quviagent.account;

import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.stereotype.Component;

/**
 * The password hasher of the test contexts: the product's own code and stored form, with few rounds. Tests that sign in seed
 * their accounts before every method, and at the product's rounds those hashes were a third of the whole unit test time.
 * A stored hash names its own rounds, so one made at the product's rounds is still checked at them. The product's number is
 * held by {@link PasswordHasherRoundsTest}, which starts no context.
 */
@Component
class CheapPasswordHashes implements BeanPostProcessor {

    private static final int ROUNDS = 1_000;

    @Override
    public Object postProcessBeforeInitialization(Object bean, String name) {
        // The exact class: a test's own mock or subclass stays.
        return bean.getClass() == PasswordHasher.class ? new PasswordHasher(ROUNDS) : bean;
    }
}
